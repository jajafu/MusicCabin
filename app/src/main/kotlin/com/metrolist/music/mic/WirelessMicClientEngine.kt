/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.mic

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Process
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import timber.log.Timber
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

/** Abstraction over [AudioRecord] so [WirelessMicClientEngine] can be tested on JVM. */
internal interface MicAudioInput : AutoCloseable {
    val sampleRate: Int
    fun read(buffer: ShortArray, count: Int): Int
    fun stopCapture() = Unit
}

internal class AndroidMicAudioInput(
    preferredSampleRate: Int = WirelessMicConstants.TARGET_SAMPLE_RATE,
) : MicAudioInput {
    override val sampleRate: Int
    private val record: AudioRecord
    private val closed = AtomicBoolean(false)

    init {
        val candidateSources = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaRecorder.AudioSource.VOICE_PERFORMANCE)
            }
            add(MediaRecorder.AudioSource.MIC)
            add(MediaRecorder.AudioSource.UNPROCESSED)
        }
        val candidateRates = buildList {
            if (preferredSampleRate in WirelessMicConstants.MIN_SAMPLE_RATE..WirelessMicConstants.MAX_SAMPLE_RATE) {
                add(preferredSampleRate)
            }
            add(WirelessMicConstants.TARGET_SAMPLE_RATE)
            add(WirelessMicConstants.FALLBACK_SAMPLE_RATE)
        }.distinct()
        var createdRecord: AudioRecord? = null
        var createdRate = WirelessMicConstants.TARGET_SAMPLE_RATE
        outer@ for (rate in candidateRates) {
            val minBuf = AudioRecord.getMinBufferSize(
                rate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBuf <= 0) continue
            val frameBytes = (rate * WirelessMicConstants.FRAME_DURATION_MS / 1000) * 2
            val bufBytes = maxOf(minBuf, frameBytes * 2)
            for (source in candidateSources) {
                val candidate = tryCreateRecord(source, rate, bufBytes)
                if (candidate != null) {
                    createdRecord = candidate
                    createdRate = rate
                    break@outer
                }
            }
        }
        record = createdRecord ?: throw IOException("Unable to initialize microphone recorder")
        sampleRate = createdRate
        try {
            record.startRecording()
        } catch (e: RuntimeException) {
            runCatching { record.release() }
            throw e
        }
    }

    @SuppressLint("MissingPermission")
    private fun tryCreateRecord(source: Int, rate: Int, bufBytes: Int): AudioRecord? {
        return runCatching {
            val ar = AudioRecord.Builder()
                .setAudioSource(source)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(bufBytes)
                .build()
            if (ar.state == AudioRecord.STATE_INITIALIZED) {
                ar
            } else {
                ar.release()
                null
            }
        }.getOrNull()
    }

    override fun read(buffer: ShortArray, count: Int): Int =
        record.read(buffer, 0, count, AudioRecord.READ_BLOCKING)

    override fun stopCapture() {
        if (!closed.get()) {
            runCatching { record.stop() }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching {
            record.stop()
            record.release()
        }
    }
}

/**
 * Client-side wireless microphone engine: joins a MusicCabin Host over LAN HTTP,
 * captures 5 ms mono PCM frames, tracks host clock offset via PING/PONG, and streams
 * low-latency QoS-tagged UDP packets.
 */
internal class WirelessMicClientEngine(
    private val hostAddressRaw: String,
    private val pairingCode: String,
    private val singerName: String,
    initialGain: Float = DEFAULT_CLIENT_GAIN,
    private val audioInputFactory: (() -> MicAudioInput)? = null,
    private val onStateChanged: (WirelessMicClientState) -> Unit,
    private val onStopped: () -> Unit = {},
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val running = AtomicBoolean(false)
    private val byeLock = Any()
    private var byeSent = false
    private val stateLock = Any()
    @Volatile private var currentPhase: WirelessMicClientPhase = WirelessMicClientPhase.IDLE
    @Volatile private var muted: Boolean = false
    @Volatile private var gain: Float = initialGain.coerceIn(MIN_CLIENT_GAIN, MAX_CLIENT_GAIN)
    @Volatile private var mutedByHost: Boolean = false

    @Volatile private var udpSocket: DatagramSocket? = null
    @Volatile private var audioInput: MicAudioInput? = null
    @Volatile private var activeJoinCall: Call? = null
    @Volatile private var sessionToken: Int = 0
    @Volatile private var resolvedHost: String = ""
    @Volatile private var resolvedControlPort: Int = WirelessMicConstants.CONTROL_PORT
    @Volatile private var resolvedUdpPort: Int = WirelessMicConstants.AUDIO_UDP_PORT
    @Volatile private var hostName: String = ""

    private var workerThread: Thread? = null
    private var rxThread: Thread? = null

    private val hostClock = HostClock()
    private val startNano = System.nanoTime()

    @Volatile private var latestLatencyMs: Float = 0f
    @Volatile private var latestJitterMs: Float = 0f
    @Volatile private var latestLossPct: Float = 0f
    @Volatile private var latestWeak: Boolean = false
    @Volatile private var latestLevelDb: Float = -96f
    @Volatile private var kickedByHost: Boolean = false
    @Volatile private var hostTimedOut: Boolean = false
    @Volatile private var micUnavailable: Boolean = false
    @Volatile private var lastHostActivityMonoMs: Long = 0L
    private val lastPing = AtomicReference<Pair<Long, Double>?>(null)

    fun start() {
        if (!running.compareAndSet(false, true)) return
        workerThread = Thread(::runLifecycle, "WirelessMic-Client").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        runCatching { activeJoinCall?.cancel() }
        val token = sessionToken
        val sock = udpSocket
        val host = resolvedHost
        val controlPort = resolvedControlPort
        val udpPort = resolvedUdpPort
        // Only stop capture here to unblock READ_BLOCKING; workerThread releases AudioRecord in finally.
        runCatching { audioInput?.stopCapture() }
        // Send UDP BYE + HTTP leave off the main thread to avoid NetworkOnMainThreadException.
        Thread({
            if (token != 0 && host.isNotEmpty()) {
                if (sock != null && !sock.isClosed) {
                    runCatching { sendByePacketOnce(sock, InetAddress.getByName(host), udpPort, token) }
                }
                sendLeaveHttp(host, controlPort, token)
            }
            runCatching { sock?.close() }
        }, "WirelessMic-ClientStop").apply { isDaemon = true }.start()
    }

    fun setMuted(value: Boolean) {
        muted = value
        synchronized(stateLock) {
            if (running.get()) {
                publishState(currentPhase)
            }
        }
    }

    fun setGain(value: Float) {
        gain = value.coerceIn(MIN_CLIENT_GAIN, MAX_CLIENT_GAIN)
        synchronized(stateLock) {
            if (running.get()) {
                publishState(currentPhase)
            }
        }
    }

    private fun localClockMs(): Double = (System.nanoTime() - startNano) / 1_000_000.0

    private fun runLifecycle() {
        val parsed = WirelessMicNetUtils.normalizeHostPort(hostAddressRaw)
        if (parsed == null) {
            failAndStop(WirelessMicError.INVALID_HOST, "Invalid host address")
            return
        }
        resolvedHost = parsed.first
        resolvedControlPort = parsed.second
        publishState(WirelessMicClientPhase.CONNECTING)

        val joinSentMonoMs = localClockMs()
        val joinResponse = joinHost(resolvedHost, resolvedControlPort) ?: return
        val joinReceivedMonoMs = localClockMs()
        sessionToken = joinResponse.token
        resolvedUdpPort = joinResponse.udpPort
        hostName = joinResponse.hostName

        if (!running.get()) {
            sendLeaveHttp(resolvedHost, resolvedControlPort, joinResponse.token)
            publishState(WirelessMicClientPhase.IDLE)
            onStopped()
            return
        }

        hostClock.push(joinSentMonoMs, joinResponse.hostClockMs, joinReceivedMonoMs)

        val input = try {
            audioInputFactory?.invoke() ?: AndroidMicAudioInput(joinResponse.sampleRate)
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to open AudioRecord")
            sendLeaveHttp(resolvedHost, resolvedControlPort, joinResponse.token)
            failAndStop(WirelessMicError.MIC_UNAVAILABLE, e.message ?: "Microphone unavailable")
            return
        }
        audioInput = input

        val sock = try {
            DatagramSocket().apply {
                soTimeout = 300
                sendBufferSize = 128 * 1024
                runCatching { trafficClass = WirelessMicConstants.UDP_TRAFFIC_CLASS_VOICE }
            }
        } catch (e: Exception) {
            runCatching { input.close() }
            sendLeaveHttp(resolvedHost, resolvedControlPort, joinResponse.token)
            failAndStop(WirelessMicError.UDP_FAILED, e.message ?: "UDP socket failed")
            return
        }
        udpSocket = sock

        val targetInet = try {
            InetAddress.getByName(resolvedHost)
        } catch (e: Exception) {
            runCatching { sock.close() }
            runCatching { input.close() }
            sendLeaveHttp(resolvedHost, resolvedControlPort, joinResponse.token)
            failAndStop(WirelessMicError.CANNOT_RESOLVE_HOST, "Cannot resolve host")
            return
        }

        if (!running.get()) {
            runCatching { sock.close() }
            runCatching { input.close() }
            udpSocket = null
            audioInput = null
            sendLeaveHttp(resolvedHost, resolvedControlPort, joinResponse.token)
            publishState(WirelessMicClientPhase.IDLE)
            onStopped()
            return
        }

        lastHostActivityMonoMs = monotonicMs()
        publishState(WirelessMicClientPhase.LIVE)

        rxThread = Thread({ runUdpRxLoop(sock) }, "WirelessMic-ClientRx").apply {
            isDaemon = true
            start()
        }

        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
        val rate = input.sampleRate
        val frameSamples = (rate * WirelessMicConstants.FRAME_DURATION_MS / 1000)
            .coerceIn(120, WirelessMicConstants.MAX_PACKET_SAMPLES)
        val pcmBuf = ShortArray(frameSamples)
        val txBuf = ByteArray(WirelessMicConstants.HEADER_BYTES + frameSamples * 2)
        val txPacket = DatagramPacket(txBuf, txBuf.size, targetInet, resolvedUdpPort)
        val pingBuf = ByteArray(WirelessMicConstants.HEADER_BYTES)
        val pingPacket = DatagramPacket(pingBuf, pingBuf.size, targetInet, resolvedUdpPort)
        val frameClock = FrameClock(rate)

        var sampleIndex = 0L
        var pingSeq = 0L
        val liveStartMonoMs = monotonicMs()
        // Burst initial pings (0, 60, 120, 200, 300 ms, matching KeyUp) to lock clock offset quickly.
        var burstPingIdx = 0
        var lastPingMonoMs = liveStartMonoMs
        var lastUiMonoMs = 0L
        sendPing(sock, pingPacket, pingBuf, ++pingSeq, localClockMs())

        try {
            while (running.get() && !kickedByHost) {
                val readCount = input.read(pcmBuf, frameSamples)
                if (readCount < 0) {
                    if (!running.get() || kickedByHost) break
                    Timber.tag(TAG).w("Microphone read returned error code %d", readCount)
                    micUnavailable = true
                    break
                }
                if (readCount == 0) {
                    if (!running.get()) break
                    val nowMonoLong = monotonicMs()
                    if (nowMonoLong - lastPingMonoMs >= WirelessMicConstants.PING_INTERVAL_MS) {
                        lastPingMonoMs = nowMonoLong
                        sendPing(sock, pingPacket, pingBuf, ++pingSeq, localClockMs())
                    }
                    if (nowMonoLong - lastHostActivityMonoMs > WirelessMicConstants.HOST_TIMEOUT_MS) {
                        hostTimedOut = true
                        break
                    }
                    Thread.sleep(5)
                    continue
                }

                val nowMono = localClockMs()
                frameClock.push(sampleIndex + readCount, nowMono)

                val isMuted = muted
                val currentGain = gain
                if (isMuted) {
                    pcmBuf.fill(0, 0, readCount)
                    latestLevelDb = -96f
                } else {
                    if (currentGain != 1.0f) {
                        for (i in 0 until readCount) {
                            val scaled = softClip((pcmBuf[i] / 32768f) * currentGain)
                            pcmBuf[i] = (scaled * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
                        }
                    }
                    latestLevelDb = pcmLevelDb(pcmBuf, readCount)
                }

                val clockOffset = hostClock.offsetMs
                val captureAtHostMs = if (clockOffset != null) {
                    // frameClock.push(sampleIndex + readCount, nowMono) already shifts back by one frame duration.
                    frameClock.atMs(sampleIndex) + clockOffset
                } else {
                    Double.NaN
                }

                val len = WirelessMicPacket.encodeAudioInto(
                    target = txBuf,
                    token = sessionToken,
                    sampleCount = readCount,
                    flags = if (isMuted) WirelessMicConstants.FLAG_MUTED else 0,
                    sampleRate = rate,
                    sampleIndex = sampleIndex,
                    timestampMs = captureAtHostMs,
                    samples = pcmBuf,
                )
                txPacket.length = len
                try {
                    sock.send(txPacket)
                } catch (_: IOException) {
                    if (!running.get()) break
                }
                sampleIndex += readCount

                val nowMonoLong = monotonicMs()
                val elapsedSinceLive = nowMonoLong - liveStartMonoMs
                if (burstPingIdx < INITIAL_PING_OFFSETS_MS.size &&
                    elapsedSinceLive >= INITIAL_PING_OFFSETS_MS[burstPingIdx] &&
                    nowMonoLong - lastPingMonoMs >= 40L
                ) {
                    while (burstPingIdx < INITIAL_PING_OFFSETS_MS.size &&
                        elapsedSinceLive >= INITIAL_PING_OFFSETS_MS[burstPingIdx]
                    ) {
                        burstPingIdx++
                    }
                    lastPingMonoMs = nowMonoLong
                    sendPing(sock, pingPacket, pingBuf, ++pingSeq, nowMono)
                } else if (nowMonoLong - lastPingMonoMs >= WirelessMicConstants.PING_INTERVAL_MS) {
                    lastPingMonoMs = nowMonoLong
                    sendPing(sock, pingPacket, pingBuf, ++pingSeq, nowMono)
                }

                if (nowMonoLong - lastHostActivityMonoMs > WirelessMicConstants.HOST_TIMEOUT_MS) {
                    hostTimedOut = true
                    break
                }

                if (nowMonoLong - lastUiMonoMs >= 180L) {
                    lastUiMonoMs = nowMonoLong
                    publishState(WirelessMicClientPhase.LIVE)
                }
            }
        } catch (e: Exception) {
            if (running.get()) {
                Timber.tag(TAG).w(e, "WirelessMic capture loop ended")
            }
        } finally {
            running.set(false)
            if (!kickedByHost && !hostTimedOut && sessionToken != 0 && !sock.isClosed) {
                sendByePacketOnce(sock, targetInet, resolvedUdpPort, sessionToken)
            }
            runCatching { sock.close() }
            runCatching { input.close() }
            udpSocket = null
            audioInput = null
            when {
                kickedByHost -> publishState(
                    WirelessMicClientPhase.ERROR,
                    error = "Disconnected by host",
                    errorCode = WirelessMicError.DISCONNECTED_BY_HOST,
                )
                micUnavailable -> publishState(
                    WirelessMicClientPhase.ERROR,
                    error = "Microphone unavailable",
                    errorCode = WirelessMicError.MIC_UNAVAILABLE,
                )
                hostTimedOut -> publishState(
                    WirelessMicClientPhase.ERROR,
                    error = "Host connection timed out",
                    errorCode = WirelessMicError.HOST_TIMEOUT,
                )
                else -> publishState(WirelessMicClientPhase.IDLE)
            }
            onStopped()
        }
    }

    private fun sendPing(
        sock: DatagramSocket,
        pingPacket: DatagramPacket,
        pingBuf: ByteArray,
        seq: Long,
        sentMonoMs: Double,
    ) {
        lastPing.set(seq to sentMonoMs)
        val ping = WirelessMicPacket(
            type = WirelessMicConstants.TYPE_PING,
            token = sessionToken,
            sampleCount = 0,
            flags = 0,
            sampleRate = 0,
            sampleIndex = seq,
            timestampMs = sentMonoMs,
        )
        val pLen = ping.encode(pingBuf)
        pingPacket.length = pLen
        runCatching { sock.send(pingPacket) }
    }

    private fun sendByePacketOnce(
        sock: DatagramSocket,
        targetInet: InetAddress,
        udpPort: Int,
        token: Int,
    ) {
        synchronized(byeLock) {
            if (byeSent || sock.isClosed) return
            byeSent = true
            val bye = ByteArray(WirelessMicConstants.HEADER_BYTES)
            val len = WirelessMicPacket(
                type = WirelessMicConstants.TYPE_BYE,
                token = token,
                sampleCount = 0,
                flags = 0,
                sampleRate = 0,
                sampleIndex = 0L,
                timestampMs = Double.NaN,
            ).encode(bye)
            runCatching { sock.send(DatagramPacket(bye, len, targetInet, udpPort)) }
        }
    }

    private fun runUdpRxLoop(sock: DatagramSocket) {
        val rxBuf = ByteArray(WirelessMicConstants.HEADER_BYTES + 64)
        val rxPacket = DatagramPacket(rxBuf, rxBuf.size)
        while (running.get() && !sock.isClosed) {
            try {
                rxPacket.length = rxBuf.size
                sock.receive(rxPacket)
            } catch (_: SocketTimeoutException) {
                continue
            } catch (_: IOException) {
                break
            }
            val decoded = WirelessMicPacket.decode(rxBuf, rxPacket.length) ?: continue
            if (decoded.token != sessionToken) continue

            when (decoded.type) {
                WirelessMicConstants.TYPE_PONG -> {
                    lastHostActivityMonoMs = monotonicMs()
                    val nowMono = localClockMs()
                    val ping = lastPing.get()
                    if (decoded.timestampMs.isFinite() && ping != null && decoded.sampleIndex == ping.first && ping.second.isFinite()) {
                        hostClock.push(ping.second, decoded.timestampMs, nowMono)
                    }
                }

                WirelessMicConstants.TYPE_STATUS -> {
                    lastHostActivityMonoMs = monotonicMs()
                    val metrics = WirelessMicPacket.decodeStatusMetrics(decoded)
                    latestLatencyMs = metrics.latencyMs
                    latestJitterMs = metrics.jitterMs
                    latestLossPct = metrics.lossPct
                    latestWeak = metrics.weak
                    mutedByHost = metrics.mutedByHost
                    publishState(WirelessMicClientPhase.LIVE)
                }

                WirelessMicConstants.TYPE_BYE -> {
                    kickedByHost = true
                    running.set(false)
                    runCatching { audioInput?.stopCapture() }
                    break
                }
            }
        }
    }

    private fun joinHost(host: String, port: Int): MicJoinResponse? {
        val payload = json.encodeToString(
            MicJoinRequest(
                code = pairingCode.trim(),
                name = singerName.trim().ifBlank { "Phone" },
                sampleRate = WirelessMicConstants.TARGET_SAMPLE_RATE,
            ),
        )
        return try {
            val request = Request.Builder()
                .url("http://$host:$port/mic/join")
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            val call = sharedHttpClient.newCall(request)
            activeJoinCall = call
            try {
                call.execute().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    when (resp.code) {
                        200 -> json.decodeFromString<MicJoinResponse>(text)
                        403 -> {
                            failAndStop(WirelessMicError.WRONG_PAIRING_CODE, "Wrong pairing code")
                            null
                        }
                        409 -> {
                            failAndStop(WirelessMicError.HOST_FULL, "Host microphone slots are full")
                            null
                        }
                        429 -> {
                            failAndStop(WirelessMicError.TOO_MANY_ATTEMPTS, "Too many wrong codes; rotate code on host")
                            null
                        }
                        else -> {
                            failAndStop(WirelessMicError.CONNECTION_FAILED, "Connection failed (${resp.code})")
                            null
                        }
                    }
                }
            } finally {
                if (activeJoinCall === call) {
                    activeJoinCall = null
                }
            }
        } catch (e: Exception) {
            if (!running.get()) {
                publishState(WirelessMicClientPhase.IDLE)
                onStopped()
                return null
            }
            Timber.tag(TAG).w(e, "Failed to join host %s:%d", host, port)
            failAndStop(WirelessMicError.CANNOT_REACH_HOST, "Cannot reach host on LAN")
            null
        }
    }

    private fun sendLeaveHttp(host: String, controlPort: Int, token: Int) {
        runCatching {
            val body = json.encodeToString(MicLeaveRequest(token))
            val req = Request.Builder()
                .url("http://$host:$controlPort/mic/leave")
                .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            sharedHttpClient.newCall(req).execute().close()
        }
    }

    private fun failAndStop(errorCode: WirelessMicError, message: String) {
        running.set(false)
        publishState(WirelessMicClientPhase.ERROR, error = message, errorCode = errorCode)
        onStopped()
    }

    private fun publishState(
        phase: WirelessMicClientPhase,
        error: String? = null,
        errorCode: WirelessMicError? = null,
    ) {
        synchronized(stateLock) {
            if (phase != WirelessMicClientPhase.IDLE &&
                phase != WirelessMicClientPhase.ERROR &&
                !running.get()
            ) {
                return
            }
            currentPhase = phase
            onStateChanged(
                WirelessMicClientState(
                    phase = phase,
                    hostAddress = hostAddressRaw,
                    hostName = hostName,
                    singerName = singerName,
                    muted = muted,
                    mutedByHost = mutedByHost,
                    gain = gain,
                    levelDb = if (phase == WirelessMicClientPhase.LIVE) latestLevelDb else -96f,
                    latencyMs = if (phase == WirelessMicClientPhase.LIVE) latestLatencyMs else 0f,
                    jitterMs = if (phase == WirelessMicClientPhase.LIVE) latestJitterMs else 0f,
                    lossPct = if (phase == WirelessMicClientPhase.LIVE) latestLossPct else 0f,
                    weak = phase == WirelessMicClientPhase.LIVE && latestWeak,
                    error = error,
                    errorCode = errorCode,
                ),
            )
        }
    }

    companion object {
        private const val TAG = "WirelessMicClientEngine"
        private val INITIAL_PING_OFFSETS_MS = longArrayOf(60L, 120L, 200L, 300L)
        const val MIN_CLIENT_GAIN = 0.5f
        const val MAX_CLIENT_GAIN = 4.0f
        const val DEFAULT_CLIENT_GAIN = 1.5f

        private val sharedHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .writeTimeout(5, TimeUnit.SECONDS)
                .build()
        }
    }
}
