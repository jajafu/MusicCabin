/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.mic

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.Looper
import android.os.Process
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Abstraction over [AudioTrack] so [WirelessMicHostEngine] can be unit-tested on JVM. */
internal interface MicAudioOutput : AutoCloseable {
    fun write(samples: ShortArray, count: Int)
    fun pause()
}

internal class AndroidMicAudioOutput(
    private val sampleRate: Int = WirelessMicConstants.TARGET_SAMPLE_RATE,
) : MicAudioOutput {
    private val minBufBytes = AudioTrack.getMinBufferSize(
        sampleRate,
        AudioFormat.CHANNEL_OUT_STEREO,
        AudioFormat.ENCODING_PCM_16BIT,
    ).coerceAtLeast(WirelessMicConstants.TARGET_FRAME_SAMPLES * 4)

    private val bufferBytes = maxOf(minBufBytes, WirelessMicConstants.TARGET_FRAME_SAMPLES * 4 * 4)
    private val trackLock = Any()
    private val primeSilence = ShortArray(WirelessMicConstants.TARGET_FRAME_SAMPLES * 2)

    private var track: AudioTrack? = createTrack(sampleRate, bufferBytes)
    private var playing = false
    private var closed = false
    private var lastRecreateMonoMs = 0L

    override fun write(samples: ShortArray, count: Int) {
        synchronized(trackLock) {
            if (closed) return
            var activeTrack = track ?: recreateTrackLocked() ?: return
            if (!playing) {
                // Prime 1 frame of silence before play() so AudioTrack starts with >= 20 ms cushion.
                runCatching { activeTrack.write(primeSilence, 0, primeSilence.size, AudioTrack.WRITE_NON_BLOCKING) }
                runCatching { activeTrack.play() }
                playing = true
            }
            val written = runCatching { activeTrack.write(samples, 0, count, AudioTrack.WRITE_BLOCKING) }
                .getOrDefault(AudioTrack.ERROR_DEAD_OBJECT)
            if (written == AudioTrack.ERROR_DEAD_OBJECT || written == AudioTrack.ERROR_INVALID_OPERATION) {
                Timber.tag(TAG).w("AudioTrack write failed (%d); recreating output", written)
                activeTrack = recreateTrackLocked() ?: return
                runCatching { activeTrack.write(primeSilence, 0, primeSilence.size, AudioTrack.WRITE_NON_BLOCKING) }
                runCatching { activeTrack.play() }
                playing = true
                runCatching { activeTrack.write(samples, 0, count, AudioTrack.WRITE_BLOCKING) }
            }
        }
    }

    override fun pause() {
        synchronized(trackLock) {
            if (!playing) return
            playing = false
            runCatching {
                track?.pause()
                track?.flush()
            }
        }
    }

    override fun close() {
        synchronized(trackLock) {
            if (closed) return
            closed = true
            playing = false
            runCatching {
                track?.pause()
                track?.flush()
                track?.release()
            }
            track = null
        }
    }

    private fun recreateTrackLocked(): AudioTrack? {
        if (closed) return null
        val now = monotonicMs()
        if (now - lastRecreateMonoMs < 500L) return null
        lastRecreateMonoMs = now
        playing = false
        runCatching {
            track?.pause()
            track?.flush()
            track?.release()
        }
        track = null
        val recreated = runCatching { createTrack(sampleRate, bufferBytes) }
            .onFailure { Timber.tag(TAG).w(it, "Unable to recreate AudioTrack after route change") }
            .getOrNull()
        track = recreated
        return recreated
    }

    companion object {
        private const val TAG = "AndroidMicAudioOutput"
        private fun createTrack(sampleRate: Int, bufferBytes: Int): AudioTrack {
            val modes = intArrayOf(
                AudioTrack.PERFORMANCE_MODE_LOW_LATENCY,
                AudioTrack.PERFORMANCE_MODE_NONE,
            )
            var lastError: Throwable? = null
            for (mode in modes) {
                val built = runCatching {
                    AudioTrack.Builder()
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build(),
                        )
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(sampleRate)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                                .build(),
                        )
                        .setBufferSizeInBytes(bufferBytes)
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .setPerformanceMode(mode)
                        .build()
                }.onFailure { lastError = it }.getOrNull()
                if (built != null) {
                    if (built.state == AudioTrack.STATE_INITIALIZED) {
                        return built
                    }
                    runCatching { built.release() }
                }
            }
            throw IOException("Unable to initialize AudioTrack", lastError)
        }
    }
}

/**
 * LAN wireless microphone receiver engine.
 *
 * Runs three lightweight listeners + a dedicated low-latency mixer thread:
 * 1. HTTP pairing & QR handoff server ([controlPort], default 38749)
 * 2. UDP audio packet receiver ([audioUdpPort], default 38750)
 * 3. UDP LAN discovery responder ([discoveryUdpPort], default 38751)
 */
internal class WirelessMicHostEngine(
    private val bindAddress: InetAddress,
    private val advertisedIp: String,
    private val hostName: String,
    private val controlPort: Int = WirelessMicConstants.CONTROL_PORT,
    private val audioUdpPort: Int = WirelessMicConstants.AUDIO_UDP_PORT,
    private val discoveryUdpPort: Int = WirelessMicConstants.DISCOVERY_UDP_PORT,
    private val audioOutputFactory: () -> MicAudioOutput = { AndroidMicAudioOutput() },
    private val onStateChanged: (WirelessMicHostState) -> Unit,
) {
    private class SingerSlot(
        val order: Int,
        val micId: String,
        val token: Int,
        val name: String,
        val buffer: WirelessMicJitterBuffer = WirelessMicJitterBuffer(),
        val quality: MicQualityTracker = MicQualityTracker(),
    ) {
        @Volatile var volume: Float = 1.0f
        @Volatile var mutedByHost: Boolean = false
        @Volatile var senderMuted: Boolean = false
        @Volatile var levelDb: Float = -96f
        @Volatile var lastSeenMonoMs: Long = monotonicMs()
        @Volatile var lastAudioMonoMs: Long = 0L
        @Volatile var remoteAddress: InetAddress? = null
        @Volatile var remotePort: Int = 0
        @Volatile var lastStatusSentMonoMs: Long = 0L
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val running = AtomicBoolean(false)
    private val joinLock = Any()
    private val stateLock = Any()
    private val pairingCode = AtomicReference(WirelessMicNetUtils.generatePairingCode())
    private val failedAttempts = AtomicInteger(0)
    private val micCounter = AtomicInteger(0)
    private val singers = ConcurrentHashMap<Int, SingerSlot>()

    @Volatile private var masterVolume: Float = DEFAULT_MASTER_VOLUME
    @Volatile private var noiseGateEnabled: Boolean = true
    @Volatile private var feedbackGuardEnabled: Boolean = true
    @Volatile private var frequencyShiftEnabled: Boolean = true
    @Volatile private var ktvEffect: WirelessMicKtvEffect = WirelessMicKtvEffect.KTV_ROOM
    @Volatile private var ktvIntensity: Float = WirelessMicVocalProcessor.DEFAULT_KTV_INTENSITY
    private val vocalProcessor = WirelessMicVocalProcessor(WirelessMicConstants.TARGET_SAMPLE_RATE)

    private var httpServer: ServerSocket? = null
    private var audioSocket: DatagramSocket? = null
    private var discoverySocket: DatagramSocket? = null
    private var audioOutput: MicAudioOutput? = null
    private var httpPool: ExecutorService? = null
    private var controlTxExecutor: ExecutorService? = null

    private var httpAcceptThread: Thread? = null
    private var udpAudioThread: Thread? = null
    private var discoveryThread: Thread? = null
    private var mixerThread: Thread? = null

    private val startNano = System.nanoTime()

    val isRunning: Boolean get() = running.get()
    val actualControlPort: Int get() = httpServer?.localPort ?: controlPort
    val actualAudioUdpPort: Int get() = audioSocket?.localPort ?: audioUdpPort
    val currentPairingCode: String get() = pairingCode.get()

    fun start(): WirelessMicHostState {
        if (!running.compareAndSet(false, true)) {
            return buildState()
        }
        try {
            val server = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(bindAddress, controlPort), 8)
            }
            httpServer = server

            val audioSock = DatagramSocket(null).apply {
                reuseAddress = true
                receiveBufferSize = 256 * 1024
                soTimeout = 250
                bind(InetSocketAddress(bindAddress, audioUdpPort))
            }
            audioSocket = audioSock

            // Discovery socket is best-effort (some OEMs restrict wildcard UDP binds).
            if (discoveryUdpPort >= 0) {
                discoverySocket = runCatching {
                    DatagramSocket(null).apply {
                        reuseAddress = true
                        broadcast = true
                        soTimeout = 500
                        bind(InetSocketAddress(discoveryUdpPort))
                    }
                }.onFailure {
                    Timber.tag(TAG).w(it, "Discovery UDP bind failed on port %d", discoveryUdpPort)
                }.getOrNull()
            }

            audioOutput = audioOutputFactory()
            httpPool = Executors.newFixedThreadPool(6) { r ->
                Thread(r, "WirelessMic-HttpWorker").apply { isDaemon = true }
            }
            controlTxExecutor = Executors.newSingleThreadExecutor { r ->
                Thread(r, "WirelessMic-CtrlTx").apply { isDaemon = true }
            }

            httpAcceptThread = Thread(::runHttpAcceptLoop, "WirelessMic-Http").apply {
                isDaemon = true
                start()
            }
            udpAudioThread = Thread(::runUdpAudioLoop, "WirelessMic-UdpRx").apply {
                isDaemon = true
                start()
            }
            if (discoverySocket != null) {
                discoveryThread = Thread(::runDiscoveryLoop, "WirelessMic-Discovery").apply {
                    isDaemon = true
                    start()
                }
            }
            mixerThread = Thread(::runMixerLoop, "WirelessMic-Mixer").apply {
                isDaemon = true
                start()
            }

            val state = synchronized(stateLock) {
                buildState().also { if (it.running) onStateChanged(it) }
            }
            return state
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to start WirelessMicHostEngine")
            stop()
            val errState = WirelessMicHostState(
                running = false,
                masterVolume = masterVolume,
                noiseGateEnabled = noiseGateEnabled,
                ktvEffect = ktvEffect,
                ktvIntensity = ktvIntensity,
                error = e.message ?: "Host start failed",
                errorCode = WirelessMicError.START_FAILED,
            )
            synchronized(stateLock) {
                onStateChanged(errState)
            }
            return errState
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        // Snapshot connected singers & resources, then send TYPE_BYE and close off the main thread
        // so UI/Service.onDestroy never trigger NetworkOnMainThreadException or block the UI thread.
        val byeSlots = synchronized(joinLock) {
            singers.values.toList().also { singers.clear() }
        }

        val server = httpServer
        val sock = audioSocket
        val disc = discoverySocket
        val pool = httpPool
        val ctrlTx = controlTxExecutor
        val mixer = mixerThread
        val out = audioOutput

        httpServer = null
        audioSocket = null
        discoverySocket = null
        httpPool = null
        controlTxExecutor = null
        mixerThread = null
        audioOutput = null

        runCatching { server?.close() }
        runCatching { disc?.close() }
        pool?.shutdownNow()

        val cleanupLatch = CountDownLatch(1)
        pendingCleanup.set(cleanupLatch)
        val cleanupTask = Runnable {
            try {
                if (sock != null && !sock.isClosed) {
                    val byeBuf = ByteArray(WirelessMicConstants.HEADER_BYTES)
                    byeSlots.forEach { slot ->
                        sendBye(sock, slot, byeBuf)
                    }
                }
                runCatching { sock?.close() }
                runCatching { mixer?.interrupt() }
                runCatching { mixer?.join(500) }
                runCatching { out?.close() }
                ctrlTx?.shutdownNow()
            } finally {
                cleanupLatch.countDown()
                pendingCleanup.compareAndSet(cleanupLatch, null)
            }
        }

        val isMainThread = runCatching {
            Looper.getMainLooper()?.thread === Thread.currentThread()
        }.getOrDefault(false)

        if (ctrlTx != null && !ctrlTx.isShutdown) {
            val future = runCatching { ctrlTx.submit(cleanupTask) }.getOrNull()
            if (future != null) {
                if (!isMainThread) {
                    runCatching { future.get(700, TimeUnit.MILLISECONDS) }
                }
            } else if (isMainThread) {
                Thread(cleanupTask, "WirelessMic-HostCleanup").apply { isDaemon = true }.start()
            } else {
                cleanupTask.run()
            }
        } else if (isMainThread) {
            Thread(cleanupTask, "WirelessMic-HostCleanup").apply { isDaemon = true }.start()
        } else {
            cleanupTask.run()
        }

        synchronized(stateLock) {
            onStateChanged(
                WirelessMicHostState(
                    running = false,
                    masterVolume = masterVolume,
                    noiseGateEnabled = noiseGateEnabled,
                    feedbackGuardEnabled = feedbackGuardEnabled,
                    frequencyShiftEnabled = frequencyShiftEnabled,
                    ktvEffect = ktvEffect,
                    ktvIntensity = ktvIntensity,
                ),
            )
        }
    }

    fun rotatePairingCode() {
        pairingCode.set(WirelessMicNetUtils.generatePairingCode())
        failedAttempts.set(0)
        publishState()
    }

    fun setMasterVolume(volume: Float) {
        masterVolume = volume.coerceIn(0f, MAX_MASTER_VOLUME)
        publishState()
    }

    fun setNoiseGateEnabled(enabled: Boolean) {
        noiseGateEnabled = enabled
        publishState()
    }

    fun setFeedbackGuardEnabled(enabled: Boolean) {
        feedbackGuardEnabled = enabled
        vocalProcessor.configureAntiHowling(feedbackGuardEnabled, frequencyShiftEnabled)
        publishState()
    }

    fun setFrequencyShiftEnabled(enabled: Boolean) {
        frequencyShiftEnabled = enabled
        vocalProcessor.configureAntiHowling(feedbackGuardEnabled, frequencyShiftEnabled)
        publishState()
    }

    fun setKtvEffect(effect: WirelessMicKtvEffect) {
        ktvEffect = effect
        vocalProcessor.configure(effect, ktvIntensity)
        publishState()
    }

    fun setKtvIntensity(intensity: Float) {
        val clamped = intensity.coerceIn(0f, 1f)
        ktvIntensity = clamped
        vocalProcessor.configure(ktvEffect, clamped)
        publishState()
    }

    fun setSingerVolume(token: Int, volume: Float) {
        singers[token]?.let {
            it.volume = volume.coerceIn(0f, MAX_SINGER_VOLUME)
            publishState()
        }
    }

    fun setSingerMuted(token: Int, muted: Boolean) {
        singers[token]?.let { slot ->
            slot.mutedByHost = muted
            submitControlTx { sendStatusNow(slot) }
            publishState()
        }
    }

    fun kickSinger(token: Int) {
        val removed = singers.remove(token) ?: return
        val sock = audioSocket
        if (sock != null && !sock.isClosed) {
            submitControlTx {
                sendBye(sock, removed, ByteArray(WirelessMicConstants.HEADER_BYTES))
            }
        }
        publishState()
    }

    private fun submitControlTx(block: () -> Unit) {
        val exec = controlTxExecutor
        if (exec != null && !exec.isShutdown) {
            runCatching { exec.execute(block) }
        }
    }

    private fun hostClockMs(): Double = (System.nanoTime() - startNano) / 1_000_000.0

    private fun runHttpAcceptLoop() {
        val server = httpServer ?: return
        while (running.get() && !server.isClosed) {
            val client = try {
                server.accept()
            } catch (_: IOException) {
                break
            }
            val pool = httpPool ?: break
            runCatching {
                pool.execute {
                    client.use { socket -> runCatching { handleHttpClient(socket) } }
                }
            }.onFailure { runCatching { client.close() } }
        }
    }

    private fun handleHttpClient(socket: Socket) {
        socket.soTimeout = 10_000
        val input = BufferedInputStream(socket.getInputStream())
        val output = BufferedOutputStream(socket.getOutputStream())
        val requestLine = readHttpLine(input, 4096)?.split(' ') ?: return
        if (requestLine.size != 3 || !requestLine[2].startsWith("HTTP/1.")) return
        val method = requestLine[0]
        val rawPath = requestLine[1]
        val path = rawPath.substringBefore('?')
        val query = rawPath.substringAfter('?', "")

        val headers = HashMap<String, String>()
        var headerCount = 0
        while (true) {
            val line = readHttpLine(input, 4096) ?: return
            if (line.isEmpty()) break
            if (++headerCount > 32) return
            val colon = line.indexOf(':')
            if (colon <= 0) return
            headers[line.substring(0, colon).lowercase()] = line.substring(colon + 1).trim()
        }

        if (method == "GET" && (path == "/" || path == "/mic")) {
            val queryCode = query.split('&')
                .firstOrNull { it.startsWith("code=") }
                ?.substringAfter('=')
                ?.filter(Char::isDigit)
                ?.take(6)
                .orEmpty()
            val html = buildHandoffPage("$advertisedIp:$actualControlPort", queryCode)
            respondHttp(output, 200, html.toByteArray(StandardCharsets.UTF_8), "text/html; charset=utf-8")
            return
        }

        if (method == "POST" && (path == "/mic/join" || path == "/mic/leave")) {
            val len = headers["content-length"]?.toIntOrNull()
            if (len == null || len !in 1..4096) {
                respondHttp(output, 400, "Invalid body".toByteArray(), "text/plain; charset=utf-8")
                return
            }
            val bodyBytes = ByteArray(len)
            var read = 0
            while (read < len) {
                val n = input.read(bodyBytes, read, len - read)
                if (n < 0) return
                read += n
            }
            val bodyStr = bodyBytes.decodeToString()
            if (path == "/mic/join") {
                handleJoin(output, bodyStr)
            } else {
                handleLeave(output, bodyStr)
            }
            return
        }

        respondHttp(output, 404, "Not found".toByteArray(), "text/plain; charset=utf-8")
    }

    private fun handleJoin(output: BufferedOutputStream, body: String) {
        val req = runCatching { json.decodeFromString<MicJoinRequest>(body) }.getOrNull()
        if (req == null) {
            respondHttp(output, 400, "Bad JSON".toByteArray(), "text/plain; charset=utf-8")
            return
        }
        val slot = synchronized(joinLock) {
            if (!running.get()) {
                respondHttp(output, 503, "Host stopping".toByteArray(), "text/plain; charset=utf-8")
                return
            }
            if (failedAttempts.get() >= WirelessMicConstants.MAX_PAIR_ATTEMPTS) {
                respondHttp(output, 429, "Too many failed attempts".toByteArray(), "text/plain; charset=utf-8")
                return
            }
            if (req.code.trim() != pairingCode.get()) {
                failedAttempts.incrementAndGet()
                respondHttp(output, 403, "Invalid pairing code".toByteArray(), "text/plain; charset=utf-8")
                return
            }
            failedAttempts.set(0)
            if (singers.size >= WirelessMicConstants.MAX_SINGERS) {
                respondHttp(output, 409, "Maximum microphones reached".toByteArray(), "text/plain; charset=utf-8")
                return
            }
            var token = WirelessMicNetUtils.generateSessionToken()
            while (singers.containsKey(token)) {
                token = WirelessMicNetUtils.generateSessionToken()
            }
            val num = micCounter.incrementAndGet()
            val id = "mic-$num"
            val cleanName = req.name.trim().take(24).ifBlank { "Singer $num" }
            val created = SingerSlot(order = num, micId = id, token = token, name = cleanName)
            singers[token] = created
            created
        }
        publishState()

        val response = MicJoinResponse(
            micId = slot.micId,
            token = slot.token,
            udpPort = actualAudioUdpPort,
            sampleRate = WirelessMicConstants.TARGET_SAMPLE_RATE,
            hostClockMs = hostClockMs(),
            hostName = hostName,
        )
        respondHttp(
            output,
            200,
            json.encodeToString(response).toByteArray(StandardCharsets.UTF_8),
            "application/json; charset=utf-8",
        )
    }

    private fun handleLeave(output: BufferedOutputStream, body: String) {
        val req = runCatching { json.decodeFromString<MicLeaveRequest>(body) }.getOrNull()
        if (req != null && singers.remove(req.token) != null) {
            publishState()
        }
        respondHttp(output, 200, "OK".toByteArray(), "text/plain; charset=utf-8")
    }

    private fun runUdpAudioLoop() {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
        val sock = audioSocket ?: return
        val rxBuf = ByteArray(WirelessMicConstants.MAX_UDP_PACKET_BYTES)
        val txBuf = ByteArray(WirelessMicConstants.HEADER_BYTES)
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
            val slot = singers[decoded.token] ?: continue
            val nowMonoMs = monotonicMs()
            val arrivalHostMs = hostClockMs()
            slot.lastSeenMonoMs = nowMonoMs
            slot.remoteAddress = rxPacket.address
            slot.remotePort = rxPacket.port

            when (decoded.type) {
                WirelessMicConstants.TYPE_AUDIO -> {
                    val senderMuted = (decoded.flags and WirelessMicConstants.FLAG_MUTED) != 0
                    slot.senderMuted = senderMuted
                    slot.lastAudioMonoMs = nowMonoMs
                    slot.levelDb = if (senderMuted) -96f else pcmLevelDb(decoded.samples, decoded.sampleCount)
                    slot.buffer.push(
                        samples = decoded.samples,
                        sampleCount = decoded.sampleCount,
                        sampleRate = decoded.sampleRate,
                        sampleIndex = decoded.sampleIndex,
                        captureAtHostMs = decoded.timestampMs,
                        arrivalHostMs = arrivalHostMs,
                    )
                }

                WirelessMicConstants.TYPE_PING -> {
                    val pong = WirelessMicPacket(
                        type = WirelessMicConstants.TYPE_PONG,
                        token = slot.token,
                        sampleCount = 0,
                        flags = 0,
                        sampleRate = 0,
                        sampleIndex = decoded.sampleIndex,
                        timestampMs = arrivalHostMs,
                    )
                    val len = pong.encode(txBuf)
                    runCatching {
                        sock.send(DatagramPacket(txBuf, len, rxPacket.address, rxPacket.port))
                    }
                }

                WirelessMicConstants.TYPE_BYE -> {
                    if (singers.remove(slot.token) != null) {
                        publishState()
                    }
                }
            }
        }
    }

    private fun runDiscoveryLoop() {
        val sock = discoverySocket ?: return
        val rxBuf = ByteArray(256)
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
            val msg = String(rxBuf, 0, rxPacket.length, StandardCharsets.UTF_8).trim()
            if (msg != WirelessMicConstants.DISCOVERY_PROBE_TEXT) continue

            val beacon = DiscoveredMicHost(
                name = hostName,
                host = "$advertisedIp:$actualControlPort",
                udpPort = actualAudioUdpPort,
                singers = singers.size,
                maxSingers = WirelessMicConstants.MAX_SINGERS,
                version = WirelessMicConstants.PROTOCOL_VERSION,
            )
            val reply = json.encodeToString(beacon).toByteArray(StandardCharsets.UTF_8)
            runCatching {
                sock.send(DatagramPacket(reply, reply.size, rxPacket.address, rxPacket.port))
            }
        }
    }

    private fun runMixerLoop() {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
        val frameSamples = WirelessMicConstants.TARGET_FRAME_SAMPLES
        val singerScratch = FloatArray(frameSamples)
        val mixFloat = FloatArray(frameSamples)
        val outStereoShort = ShortArray(frameSamples * 2)
        val statusBuf = ByteArray(WirelessMicConstants.HEADER_BYTES)

        val frameNs = WirelessMicConstants.FRAME_DURATION_MS * 1_000_000L
        var nextTickNs = System.nanoTime()
        var lastUiPublishMonoMs = 0L
        var lastMetricsMonoMs = 0L
        var hadActiveSlots = false

        vocalProcessor.configure(ktvEffect, ktvIntensity)

        while (running.get()) {
            val nowMonoMs = monotonicMs()
            var removedAny = false

            // Expire timed-out singers (4 s idle timeout, matching KeyUp).
            val iterator = singers.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (nowMonoMs - entry.value.lastSeenMonoMs > WirelessMicConstants.IDLE_TIMEOUT_MS) {
                    iterator.remove()
                    removedAny = true
                }
            }

            val activeSlots = singers.values.toList()
            val out = audioOutput

            if (activeSlots.isEmpty()) {
                if (hadActiveSlots) {
                    vocalProcessor.reset()
                    hadActiveSlots = false
                }
                out?.pause()
                if (removedAny) publishState()
                try {
                    Thread.sleep(25L)
                } catch (_: InterruptedException) {
                    break
                }
                nextTickNs = System.nanoTime()
                continue
            }
            hadActiveSlots = true

            mixFloat.fill(0f)
            val master = masterVolume
            val gateOn = noiseGateEnabled
            val refreshMetrics = nowMonoMs - lastMetricsMonoMs >= 200L
            if (refreshMetrics) {
                lastMetricsMonoMs = nowMonoMs
            }

            for (slot in activeSlots) {
                val needStatus = nowMonoMs - slot.lastStatusSentMonoMs >= WirelessMicConstants.STATUS_INTERVAL_MS
                if (refreshMetrics || needStatus) {
                    val stats = slot.buffer.stats()
                    slot.quality.update(nowMonoMs, stats.concealedMs, stats.latencyMs)
                    if (needStatus) {
                        slot.lastStatusSentMonoMs = nowMonoMs
                        sendStatusInternal(slot, stats, statusBuf)
                    }
                }

                if (slot.lastAudioMonoMs > 0L && nowMonoMs - slot.lastAudioMonoMs > 150L) {
                    slot.levelDb = -96f
                }

                // Always mix read() output so smooth fade-to-zero packet loss concealment reaches AudioTrack.
                slot.buffer.read(singerScratch, frameSamples, noiseGateEnabled = gateOn)
                if (slot.mutedByHost || slot.senderMuted || slot.volume <= 0.001f) {
                    continue
                }
                val gain = slot.volume
                for (i in 0 until frameSamples) {
                    mixFloat[i] += singerScratch[i] * gain
                }
            }

            vocalProcessor.processMonoToStereoPcm(
                monoInput = mixFloat,
                frameSamples = frameSamples,
                masterVolume = master,
                stereoOutShort = outStereoShort,
            )

            out?.write(outStereoShort, outStereoShort.size)

            if (removedAny || nowMonoMs - lastUiPublishMonoMs >= 200L) {
                lastUiPublishMonoMs = nowMonoMs
                publishState()
            }

            nextTickNs += frameNs
            val sleepNs = nextTickNs - System.nanoTime()
            if (sleepNs > 500_000L) {
                try {
                    Thread.sleep(sleepNs / 1_000_000L, (sleepNs % 1_000_000L).toInt())
                } catch (_: InterruptedException) {
                    break
                }
            } else if (sleepNs < -frameNs * 4) {
                // Re-anchor clock after a scheduling stall so we do not burst.
                nextTickNs = System.nanoTime()
            }
        }
    }

    private fun sendStatusNow(slot: SingerSlot) {
        val stats = slot.buffer.stats()
        sendStatusInternal(slot, stats, ByteArray(WirelessMicConstants.HEADER_BYTES))
    }

    private fun sendStatusInternal(slot: SingerSlot, stats: JitterBufferStats, buf: ByteArray) {
        val sock = audioSocket ?: return
        val addr = slot.remoteAddress ?: return
        val port = slot.remotePort
        if (sock.isClosed || port <= 0) return
        val len = WirelessMicPacket.encodeStatus(
            token = slot.token,
            latencyMs = stats.latencyMs,
            jitterMs = stats.jitterMs,
            lossPct = slot.quality.lossPct,
            weak = slot.quality.weak,
            mutedByHost = slot.mutedByHost,
            target = buf,
        )
        runCatching {
            sock.send(DatagramPacket(buf, len, addr, port))
        }
    }

    private fun sendBye(sock: DatagramSocket, slot: SingerSlot, buf: ByteArray) {
        val addr = slot.remoteAddress ?: return
        val port = slot.remotePort
        if (port <= 0) return
        val len = WirelessMicPacket(
            type = WirelessMicConstants.TYPE_BYE,
            token = slot.token,
            sampleCount = 0,
            flags = 0,
            sampleRate = 0,
            sampleIndex = 0L,
            timestampMs = Double.NaN,
        ).encode(buf)
        runCatching { sock.send(DatagramPacket(buf, len, addr, port)) }
    }

    private fun publishState() {
        synchronized(stateLock) {
            if (!running.get()) return
            onStateChanged(buildState())
        }
    }

    private fun buildState(): WirelessMicHostState {
        val code = pairingCode.get()
        val hostAddr = "$advertisedIp:$actualControlPort"
        val fbState = vocalProcessor.feedbackGuardState()
        return WirelessMicHostState(
            running = running.get(),
            hostAddress = hostAddr,
            qrUrl = "http://$hostAddr/?code=$code",
            pairingCode = code,
            masterVolume = masterVolume,
            noiseGateEnabled = noiseGateEnabled,
            feedbackGuardEnabled = feedbackGuardEnabled,
            frequencyShiftEnabled = frequencyShiftEnabled,
            feedbackActive = fbState.active,
            feedbackNotchCount = fbState.notches,
            feedbackGainDb = fbState.gainDb,
            ktvEffect = ktvEffect,
            ktvIntensity = ktvIntensity,
            singers = singers.values
                .sortedBy { it.order }
                .map { slot ->
                    val stats = slot.buffer.stats()
                    ConnectedSingerState(
                        micId = slot.micId,
                        token = slot.token,
                        name = slot.name,
                        volume = slot.volume,
                        muted = slot.mutedByHost,
                        senderMuted = slot.senderMuted,
                        levelDb = slot.levelDb,
                        latencyMs = stats.latencyMs,
                        jitterMs = stats.jitterMs,
                        lossPct = slot.quality.lossPct,
                        weak = slot.quality.weak,
                    )
                },
            error = null,
        )
    }

    private fun respondHttp(output: BufferedOutputStream, status: Int, body: ByteArray, contentType: String) {
        val reason = when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            403 -> "Forbidden"
            404 -> "Not Found"
            409 -> "Conflict"
            429 -> "Too Many Requests"
            503 -> "Service Unavailable"
            else -> "Internal Server Error"
        }
        output.write(
            (
                "HTTP/1.1 $status $reason\r\n" +
                    "Content-Type: $contentType\r\n" +
                    "Content-Length: ${body.size}\r\n" +
                    "Cache-Control: no-store\r\n" +
                    "X-Content-Type-Options: nosniff\r\n" +
                    "Connection: close\r\n\r\n"
                ).toByteArray(StandardCharsets.US_ASCII),
        )
        output.write(body)
        output.flush()
    }

    private fun readHttpLine(input: BufferedInputStream, maxLen: Int): String? {
        val bytes = ArrayList<Byte>(64)
        while (bytes.size < maxLen) {
            val next = input.read()
            if (next < 0) return null
            if (next == 10) {
                val count = bytes.size - if (bytes.lastOrNull() == 13.toByte()) 1 else 0
                return String(bytes.take(count).toByteArray(), StandardCharsets.US_ASCII)
            }
            bytes.add(next.toByte())
        }
        return null
    }

    companion object {
        private const val TAG = "WirelessMicHostEngine"
        const val DEFAULT_MASTER_VOLUME = 2.0f
        const val MAX_MASTER_VOLUME = 4.0f
        const val MAX_SINGER_VOLUME = 2.5f
        private val pendingCleanup = AtomicReference<CountDownLatch?>(null)

        fun awaitPendingCleanup(timeoutMs: Long = 800L) {
            val latch = pendingCleanup.get() ?: return
            runCatching { latch.await(timeoutMs, TimeUnit.MILLISECONDS) }
        }

        fun defaultHostName(): String = Build.MODEL.orEmpty().ifBlank { "MusicCabin" }

        private fun buildHandoffPage(host: String, code: String): String {
            val deepLink = if (code.length == 6) {
                "musiccabin://wireless_mic?host=$host&code=$code"
            } else {
                "musiccabin://wireless_mic?host=$host"
            }
            return """
            <!doctype html><html><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <style>body{font-family:sans-serif;max-width:36em;margin:2em auto;padding:0 1em;line-height:1.6;background:#121212;color:#f1f1f1}
            .btn{display:inline-block;margin:.8em 0;padding:.9em 1.6em;background:#1a73e8;color:#fff;border-radius:10px;text-decoration:none;font-size:1.1em;font-weight:bold}
            a{color:#8ab4f8}</style>
            </head><body>
            <h1>MusicCabin 無線麥克風</h1>
            <p>請使用已安裝 MusicCabin 的手機點擊下方按鈕，即可自動帶入主機位址並連線當麥克風唱歌。</p>
            <p><a class="btn" href="$deepLink">用 MusicCabin App 連線開唱</a></p>
            <p>還沒安裝 App？<a href="https://github.com/jajafu/MusicCabin/releases">下載 MusicCabin</a></p>
            <hr>
            <h1>MusicCabin Wireless Microphone</h1>
            <p>Tap the button below on a phone with the MusicCabin app installed to connect as a wireless microphone.</p>
            <p><a class="btn" href="$deepLink">Connect in MusicCabin App</a></p>
            <p>Need the app? <a href="https://github.com/jajafu/MusicCabin/releases">Get MusicCabin</a></p>
            </body></html>
            """.trimIndent()
        }
    }
}
