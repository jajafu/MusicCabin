/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 *
 * Wireless microphone LAN protocol, clock estimators, and quality tracker
 * adapted from KeyUp (MIT OR Apache-2.0, owenliu0924/KeyUp).
 */

package com.metrolist.music.mic

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.serialization.Serializable
import java.net.Inet4Address
import java.net.NetworkInterface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.tanh

internal object WirelessMicConstants {
    const val CONTROL_PORT = 38749
    const val AUDIO_UDP_PORT = 38750
    const val DISCOVERY_UDP_PORT = 38751

    const val PROTOCOL_VERSION = 1
    const val MAGIC: Int = 0x4D43 // "MC"
    const val HEADER_BYTES = 32

    const val TARGET_SAMPLE_RATE = 48_000
    const val FALLBACK_SAMPLE_RATE = 44_100
    const val MIN_SAMPLE_RATE = 8_000
    const val MAX_SAMPLE_RATE = 48_000

    /** 10 ms frame at 48 kHz (960 bytes PCM + 32 bytes header = 992 bytes, well under MTU). */
    const val FRAME_DURATION_MS = 10
    const val TARGET_FRAME_SAMPLES = TARGET_SAMPLE_RATE * FRAME_DURATION_MS / 1000
    const val MAX_PACKET_SAMPLES = 1920
    const val MAX_UDP_PACKET_BYTES = HEADER_BYTES + MAX_PACKET_SAMPLES * 2

    const val MAX_SINGERS = 4
    const val MAX_PAIR_ATTEMPTS = 10
    const val IDLE_TIMEOUT_MS = 4_000L
    const val HOST_TIMEOUT_MS = 5_000L
    const val PING_INTERVAL_MS = 1_000L
    const val STATUS_INTERVAL_MS = 500L
    const val MAX_JITTER_MS = 150.0
    const val DISCOVERY_PROBE_TEXT = "MC_MIC_DISCOVER_V1"

    const val TYPE_AUDIO: Int = 1
    const val TYPE_PING: Int = 2
    const val TYPE_PONG: Int = 3
    const val TYPE_STATUS: Int = 4
    const val TYPE_BYE: Int = 5

    const val FLAG_MUTED: Int = 1 shl 0
    const val FLAG_HOST_MUTED: Int = 1 shl 1
    const val FLAG_WEAK: Int = 1 shl 2
}

internal data class WirelessMicPacket(
    val type: Int,
    val token: Int,
    val sampleCount: Int,
    val flags: Int,
    val sampleRate: Int,
    val sampleIndex: Long,
    val timestampMs: Double,
    val samples: ShortArray = EMPTY_SHORTS,
) {
    fun encode(target: ByteArray = ByteArray(WirelessMicConstants.HEADER_BYTES + sampleCount * 2)): Int {
        val total = WirelessMicConstants.HEADER_BYTES + sampleCount * 2
        require(target.size >= total) { "Buffer too small: ${target.size} < $total" }
        val buf = ByteBuffer.wrap(target, 0, total).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(WirelessMicConstants.MAGIC.toShort())
        buf.put(type.toByte())
        buf.put(WirelessMicConstants.PROTOCOL_VERSION.toByte())
        buf.putInt(token)
        buf.putShort(sampleCount.toShort())
        buf.putShort(flags.toShort())
        buf.putInt(sampleRate)
        buf.putLong(sampleIndex)
        buf.putDouble(timestampMs)
        for (i in 0 until sampleCount) {
            buf.putShort(samples[i])
        }
        return total
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WirelessMicPacket) return false
        return type == other.type &&
            token == other.token &&
            sampleCount == other.sampleCount &&
            flags == other.flags &&
            sampleRate == other.sampleRate &&
            sampleIndex == other.sampleIndex &&
            timestampMs.toBits() == other.timestampMs.toBits() &&
            samples.contentEquals(other.samples)
    }

    override fun hashCode(): Int {
        var result = type
        result = 31 * result + token
        result = 31 * result + sampleCount
        result = 31 * result + flags
        result = 31 * result + sampleRate
        result = 31 * result + sampleIndex.hashCode()
        result = 31 * result + timestampMs.toBits().hashCode()
        result = 31 * result + samples.contentHashCode()
        return result
    }

    companion object {
        val EMPTY_SHORTS = ShortArray(0)

        fun decode(bytes: ByteArray, length: Int = bytes.size): WirelessMicPacket? {
            if (length < WirelessMicConstants.HEADER_BYTES || length > bytes.size) return null
            val buf = ByteBuffer.wrap(bytes, 0, length).order(ByteOrder.LITTLE_ENDIAN)
            val magic = buf.short.toInt() and 0xFFFF
            if (magic != WirelessMicConstants.MAGIC) return null
            val type = buf.get().toInt() and 0xFF
            val version = buf.get().toInt() and 0xFF
            if (version != WirelessMicConstants.PROTOCOL_VERSION) return null
            val token = buf.int
            val sampleCount = buf.short.toInt() and 0xFFFF
            val flags = buf.short.toInt() and 0xFFFF
            val sampleRate = buf.int
            val sampleIndex = buf.long
            val timestampMs = buf.double

            if (type == WirelessMicConstants.TYPE_AUDIO) {
                if (sampleCount !in 1..WirelessMicConstants.MAX_PACKET_SAMPLES) return null
                if (sampleRate !in WirelessMicConstants.MIN_SAMPLE_RATE..WirelessMicConstants.MAX_SAMPLE_RATE) return null
                if (sampleIndex < 0L) return null
                if (length != WirelessMicConstants.HEADER_BYTES + sampleCount * 2) return null
                val samples = ShortArray(sampleCount)
                for (i in 0 until sampleCount) {
                    samples[i] = buf.short
                }
                return WirelessMicPacket(type, token, sampleCount, flags, sampleRate, sampleIndex, timestampMs, samples)
            }

            if (sampleCount != 0 || length != WirelessMicConstants.HEADER_BYTES) return null
            return WirelessMicPacket(type, token, 0, flags, sampleRate, sampleIndex, timestampMs)
        }

        fun encodeStatus(
            token: Int,
            latencyMs: Float,
            jitterMs: Float,
            lossPct: Float,
            weak: Boolean,
            mutedByHost: Boolean,
            target: ByteArray = ByteArray(WirelessMicConstants.HEADER_BYTES),
        ): Int {
            var flags = 0
            if (weak) flags = flags or WirelessMicConstants.FLAG_WEAK
            if (mutedByHost) flags = flags or WirelessMicConstants.FLAG_HOST_MUTED
            val safeLatency = if (latencyMs.isFinite()) latencyMs.coerceIn(0f, 1000f) else 0f
            val safeJitter = if (jitterMs.isFinite()) jitterMs.coerceIn(0f, 1000f) else 0f
            val safeLoss = if (lossPct.isFinite()) lossPct.coerceIn(0f, 100f) else 0f
            val packedMetrics = ((safeLatency * 10f).roundToInt().toLong() shl 32) or
                (((safeJitter * 10f).roundToInt().toLong() and 0xFFFFL) shl 16) or
                ((safeLoss * 10f).roundToInt().toLong() and 0xFFFFL)
            return WirelessMicPacket(
                type = WirelessMicConstants.TYPE_STATUS,
                token = token,
                sampleCount = 0,
                flags = flags,
                sampleRate = 0,
                sampleIndex = packedMetrics,
                timestampMs = Double.NaN,
            ).encode(target)
        }

        fun decodeStatusMetrics(packet: WirelessMicPacket): StatusMetrics {
            val packed = packet.sampleIndex
            val latencyMs = ((packed ushr 32) and 0xFFFFL).toFloat() / 10f
            val jitterMs = ((packed ushr 16) and 0xFFFFL).toFloat() / 10f
            val lossPct = (packed and 0xFFFFL).toFloat() / 10f
            val weak = (packet.flags and WirelessMicConstants.FLAG_WEAK) != 0
            val mutedByHost = (packet.flags and WirelessMicConstants.FLAG_HOST_MUTED) != 0
            return StatusMetrics(latencyMs, jitterMs, lossPct, weak, mutedByHost)
        }
    }
}

internal data class StatusMetrics(
    val latencyMs: Float,
    val jitterMs: Float,
    val lossPct: Float,
    val weak: Boolean,
    val mutedByHost: Boolean,
)

/**
 * Estimates the capture wall-clock time of each audio sample over a 10 s sliding window,
 * taking the earliest arrival so UI/scheduling pauses do not inflate the estimate.
 * Adapted from KeyUp's `FrameClock`.
 */
internal class FrameClock(private val sampleRate: Int) {
    private data class Slot(val atMs: Double, var minOffsetMs: Double)

    private val slots = ArrayDeque<Slot>()

    fun push(endSampleIndex: Long, nowMs: Double) {
        val offset = nowMs - (endSampleIndex.toDouble() * 1000.0) / sampleRate
        val last = slots.lastOrNull()
        if (last != null && nowMs - last.atMs < 1000.0) {
            if (offset < last.minOffsetMs) last.minOffsetMs = offset
        } else {
            slots.addLast(Slot(nowMs, offset))
            while (slots.size > 10) slots.removeFirst()
        }
    }

    fun atMs(sampleIndex: Long): Double {
        if (slots.isEmpty()) return Double.NaN
        var minOffset = Double.POSITIVE_INFINITY
        for (slot in slots) {
            if (slot.minOffsetMs < minOffset) minOffset = slot.minOffsetMs
        }
        return minOffset + (sampleIndex.toDouble() * 1000.0) / sampleRate
    }
}

/**
 * Tracks host-minus-client clock offset using the minimum-RTT sample from the last 15 pings.
 * Adapted from KeyUp's `HostClock`.
 */
internal class HostClock {
    private data class Sample(val rttMs: Double, val offsetMs: Double)

    private val lock = Any()
    private val samples = ArrayDeque<Sample>()

    fun push(sentMs: Double, hostMs: Double, receivedMs: Double) {
        if (!sentMs.isFinite() || !hostMs.isFinite() || !receivedMs.isFinite()) return
        val rtt = (receivedMs - sentMs).coerceAtLeast(0.0)
        val offset = hostMs + rtt / 2.0 - receivedMs
        synchronized(lock) {
            samples.addLast(Sample(rtt, offset))
            while (samples.size > 15) samples.removeFirst()
        }
    }

    val offsetMs: Double?
        get() = synchronized(lock) { samples.minByOrNull { it.rttMs }?.offsetMs }

    val bestRttMs: Double?
        get() = synchronized(lock) { samples.minByOrNull { it.rttMs }?.rttMs }
}

/**
 * Rolling 5-second concealment loss percentage and hysteresis-protected weak-link indicator.
 * Adapted from KeyUp's `phone_mics.rs` Quality tracker.
 */
internal class MicQualityTracker {
    private val history = ArrayDeque<Pair<Long, Double>>()
    @Volatile
    var lossPct: Float = 0f
        private set
    @Volatile
    var weak: Boolean = false
        private set

    fun update(nowMs: Long, totalConcealedMs: Double, latencyMs: Float) {
        history.addLast(nowMs to totalConcealedMs)
        while (history.size > 2 && nowMs - history.first().first > 5_500L) {
            history.removeFirst()
        }
        val (firstTime, firstConcealed) = history.first()
        val spanMs = (nowMs - firstTime).toDouble()
        if (spanMs < 900.0) return
        val loss = (((totalConcealedMs - firstConcealed) / spanMs) * 100.0).coerceIn(0.0, 100.0).toFloat()
        lossPct = loss
        weak = if (weak) {
            loss > 1.0f || latencyMs > 130f
        } else {
            loss > 4.0f || latencyMs > 160f
        }
    }
}

@Serializable
internal data class MicJoinRequest(
    val code: String,
    val name: String = "",
    val sampleRate: Int = WirelessMicConstants.TARGET_SAMPLE_RATE,
)

@Serializable
internal data class MicJoinResponse(
    val micId: String,
    val token: Int,
    val udpPort: Int,
    val sampleRate: Int,
    val hostClockMs: Double,
    val hostName: String,
)

@Serializable
internal data class MicLeaveRequest(
    val token: Int,
)

@Serializable
internal data class DiscoveredMicHost(
    val name: String,
    val host: String,
    val udpPort: Int = WirelessMicConstants.AUDIO_UDP_PORT,
    val singers: Int = 0,
    val maxSingers: Int = WirelessMicConstants.MAX_SINGERS,
    val version: Int = WirelessMicConstants.PROTOCOL_VERSION,
)

internal object WirelessMicNetUtils {
    private val random = SecureRandom()

    fun generatePairingCode(): String = "%06d".format(random.nextInt(1_000_000))

    fun generateSessionToken(): Int {
        var token = 0
        while (token == 0) {
            token = random.nextInt()
        }
        return token
    }

    /**
     * Normalizes user-entered or scanned host input into `"ip:port"`.
     * Accepts `"192.168.1.10"`, `"192.168.1.10:38749"`, or `"http://192.168.1.10:38749/..."`.
     */
    fun normalizeHostPort(raw: String, defaultPort: Int = WirelessMicConstants.CONTROL_PORT): Pair<String, Int>? {
        val cleaned = raw.trim()
            .removePrefix("http://")
            .removePrefix("https://")
            .substringBefore("/")
            .substringBefore("?")
            .trim()
        if (cleaned.isEmpty() || cleaned.any(Char::isWhitespace)) return null
        val colon = cleaned.lastIndexOf(':')
        val host: String
        val port: Int
        if (colon > 0) {
            host = cleaned.substring(0, colon)
            port = cleaned.substring(colon + 1).toIntOrNull() ?: return null
            if (port !in 1..65535) return null
        } else {
            host = cleaned
            port = defaultPort
        }
        if (host.isEmpty() || host.contains(':')) return null
        return host to port
    }

    /**
     * Finds private IPv4 LAN addresses, prioritizing Wi-Fi/Ethernet and also supporting
     * hotspot/tethering interfaces (common in Android car head units).
     */
    fun findLanIpv4Address(context: Context): Inet4Address? {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val networkCandidates = manager?.allNetworks.orEmpty()
            .filter { network ->
                val caps = manager?.getNetworkCapabilities(network)
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ||
                    caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
            }
            .flatMap { network ->
                manager?.getLinkProperties(network)?.linkAddresses.orEmpty().map { it.address }
            }
        val interfaceCandidates = runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback && !isNonLanInterfaceName(it.name) }
                .sortedByDescending { iface ->
                    val n = iface.name.lowercase()
                    when {
                        n.startsWith("wlan") || n.startsWith("ap") || n.startsWith("swlan") || n.startsWith("softap") -> 3
                        n.startsWith("eth") -> 2
                        else -> 1
                    }
                }
                .flatMap { it.inetAddresses.toList() }
        }.getOrDefault(emptyList())

        val candidates = (networkCandidates + interfaceCandidates).filterIsInstance<Inet4Address>()
        return candidates.firstOrNull(::isPrivateIpv4)
    }

    fun isNonLanInterfaceName(name: String): Boolean {
        val n = name.lowercase()
        return n.startsWith("rmnet") ||
            n.startsWith("v4-rmnet") ||
            n.startsWith("ccmni") ||
            n.startsWith("pdp") ||
            n.startsWith("tun") ||
            n.startsWith("utun") ||
            n.startsWith("wg") ||
            n.startsWith("tap") ||
            n.startsWith("ppp") ||
            n.startsWith("dummy") ||
            n.startsWith("ipsec")
    }

    fun isPrivateIpv4(address: Inet4Address): Boolean {
        val bytes = address.address.map { it.toInt() and 0xFF }
        return bytes[0] == 10 ||
            (bytes[0] == 172 && bytes[1] in 16..31) ||
            (bytes[0] == 192 && bytes[1] == 168)
    }
}

internal fun monotonicMs(): Long = System.nanoTime() / 1_000_000L

internal fun Context.micContextString(english: Int, chinese: Int, vararg args: Any): String {
    val isChinese = resources.configuration.locales[0]?.language == "zh"
    val id = if (isChinese) chinese else english
    return if (args.isEmpty()) getString(id) else getString(id, *args)
}

internal fun pcmLevelDb(samples: ShortArray, count: Int = samples.size): Float {
    if (count <= 0) return -96f
    var sumSq = 0.0
    for (i in 0 until count) {
        val v = samples[i].toDouble() / 32768.0
        sumSq += v * v
    }
    val rms = sumSq / count
    return (10.0 * log10(rms + 1e-10)).toFloat().coerceIn(-96f, 0f)
}

internal fun softClip(sample: Float): Float {
    val absValue = abs(sample)
    if (absValue <= 0.95f) return sample
    val headroom = 0.05f
    val shaped = 0.95f + headroom * tanh(((absValue - 0.95f) / headroom).toDouble()).toFloat()
    return if (sample >= 0f) shaped else -shaped
}
