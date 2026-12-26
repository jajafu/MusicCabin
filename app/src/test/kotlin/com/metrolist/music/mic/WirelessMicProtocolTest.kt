/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.mic

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

class WirelessMicProtocolTest {
    @Test
    fun audioPacketRoundTripsAndRejectsInvalidHeaders() {
        val pcm = shortArrayOf(0, 1200, -16384, 32767, -32768)
        val packet = WirelessMicPacket(
            type = WirelessMicConstants.TYPE_AUDIO,
            token = 0x12345678,
            sampleCount = pcm.size,
            flags = WirelessMicConstants.FLAG_MUTED,
            sampleRate = 48_000,
            sampleIndex = 960L,
            timestampMs = 1234.5,
            samples = pcm,
        )
        val buf = ByteArray(WirelessMicConstants.HEADER_BYTES + pcm.size * 2)
        val len = packet.encode(buf)
        assertEquals(WirelessMicConstants.HEADER_BYTES + pcm.size * 2, len)

        val decoded = WirelessMicPacket.decode(buf, len)
        assertNotNull(decoded)
        assertEquals(packet.type, decoded!!.type)
        assertEquals(packet.token, decoded.token)
        assertEquals(packet.sampleCount, decoded.sampleCount)
        assertEquals(packet.flags, decoded.flags)
        assertEquals(packet.sampleRate, decoded.sampleRate)
        assertEquals(packet.sampleIndex, decoded.sampleIndex)
        assertEquals(packet.timestampMs, decoded.timestampMs, 1e-6)
        assertArrayEquals(pcm, decoded.samples)

        // Corrupt magic
        val badMagic = buf.copyOf()
        badMagic[0] = 0
        assertNull(WirelessMicPacket.decode(badMagic, len))

        // Truncated payload
        assertNull(WirelessMicPacket.decode(buf, len - 2))

        // Bad sample count (0 on AUDIO)
        val zeroAudio = WirelessMicPacket(
            type = WirelessMicConstants.TYPE_AUDIO,
            token = 1,
            sampleCount = 0,
            flags = 0,
            sampleRate = 48_000,
            sampleIndex = 0L,
            timestampMs = Double.NaN,
        )
        val zBuf = ByteArray(WirelessMicConstants.HEADER_BYTES)
        zeroAudio.encode(zBuf)
        assertNull(WirelessMicPacket.decode(zBuf, zBuf.size))
    }

    @Test
    fun statusPacketEncodesMetricsAndFlags() {
        val buf = ByteArray(WirelessMicConstants.HEADER_BYTES)
        val len = WirelessMicPacket.encodeStatus(
            token = 42,
            latencyMs = 34.5f,
            jitterMs = 8.2f,
            lossPct = 3.7f,
            weak = true,
            mutedByHost = true,
            target = buf,
        )
        val decoded = WirelessMicPacket.decode(buf, len)!!
        val metrics = WirelessMicPacket.decodeStatusMetrics(decoded)
        assertEquals(34.5f, metrics.latencyMs, 0.11f)
        assertEquals(8.2f, metrics.jitterMs, 0.11f)
        assertEquals(3.7f, metrics.lossPct, 0.11f)
        assertTrue(metrics.weak)
        assertTrue(metrics.mutedByHost)
    }

    @Test
    fun hostClockPicksMinimumRttOffset() {
        val clock = HostClock()
        // True offset = +1000 ms
        clock.push(sentMs = 100.0, hostMs = 1120.0, receivedMs = 140.0) // rtt 40 -> offset 1000
        clock.push(sentMs = 200.0, hostMs = 1205.0, receivedMs = 210.0) // rtt 10 -> offset 1000 (best)
        clock.push(sentMs = 300.0, hostMs = 1350.0, receivedMs = 390.0) // rtt 90 (noisy)
        assertEquals(10.0, clock.bestRttMs!!, 1e-6)
        assertEquals(1000.0, clock.offsetMs!!, 1e-6)
    }

    @Test
    fun qualityTrackerUsesHysteresis() {
        val tracker = MicQualityTracker()
        var concealed = 0.0
        for (s in 0L..5L) {
            concealed += 5.0
            tracker.update(s * 1_000L, concealed, latencyMs = 30f)
            assertFalse(tracker.weak)
        }
        // Heavy loss triggers weak
        for (s in 6L..12L) {
            concealed += 120.0
            tracker.update(s * 1_000L, concealed, latencyMs = 40f)
        }
        assertTrue(tracker.weak)
        // Mild loss (2%) stays weak because recovery threshold is <= 1%
        concealed += 20.0
        tracker.update(13_000L, concealed, latencyMs = 40f)
        assertTrue(tracker.weak)
        // Sustained clean audio recovers
        for (s in 14L..21L) {
            concealed += 2.0
            tracker.update(s * 1_000L, concealed, latencyMs = 40f)
        }
        assertFalse(tracker.weak)
    }

    @Test
    fun normalizeHostPortHandlesCommonFormats() {
        assertEquals("192.168.1.5" to WirelessMicConstants.CONTROL_PORT, WirelessMicNetUtils.normalizeHostPort("192.168.1.5"))
        assertEquals("192.168.43.1" to 38749, WirelessMicNetUtils.normalizeHostPort("http://192.168.43.1:38749/?code=123456"))
        assertEquals("10.0.0.2" to 40000, WirelessMicNetUtils.normalizeHostPort(" 10.0.0.2:40000 "))
        assertNull(WirelessMicNetUtils.normalizeHostPort(""))
        assertNull(WirelessMicNetUtils.normalizeHostPort("192.168.1.5:99999"))
        assertNull(WirelessMicNetUtils.normalizeHostPort("bad host"))
    }

    @Test
    fun jitterBufferOrdersOutOfOrderPacketsAndConcealsGaps() {
        val jb = WirelessMicJitterBuffer(outputSampleRate = 48_000, minDelayMs = 20.0)
        val p0 = ShortArray(480) { 8000 }
        val p1 = ShortArray(480) { 16000 }
        val p2 = ShortArray(480) { 24000 }

        // Push packet 0, then packet 2 before packet 1
        jb.push(p0, 480, 48_000, 0L, 0.0, 10.0)
        jb.push(p2, 480, 48_000, 960L, 20.0, 22.0)
        jb.push(p1, 480, 48_000, 480L, 10.0, 25.0)

        val out = FloatArray(480)
        var nonZeroBlocks = 0
        // Drain initial 20 ms pre-buffer + 30 ms of audio
        repeat(8) {
            if (jb.read(out, 480, noiseGateEnabled = false)) {
                if (out.any { abs(it) > 0.1f }) nonZeroBlocks++
            }
        }
        assertTrue("Expected ordered audio blocks to be played out, got $nonZeroBlocks", nonZeroBlocks >= 3)
        assertTrue(jb.stats().concealedMs >= 0.0)
    }

    @Test
    fun hostAndClientExchangePairingAndAudioOverLoopback() {
        val mixedFrames = CopyOnWriteArrayList<ShortArray>()
        val audioReceivedLatch = CountDownLatch(3)

        val fakeOutput = object : MicAudioOutput {
            override fun write(samples: ShortArray, count: Int) {
                if (samples.take(count).any { abs(it.toInt()) > 500 }) {
                    mixedFrames.add(samples.copyOf(count))
                    audioReceivedLatch.countDown()
                }
            }

            override fun pause() = Unit
            override fun close() = Unit
        }

        val host = WirelessMicHostEngine(
            bindAddress = InetAddress.getByName("127.0.0.1"),
            advertisedIp = "127.0.0.1",
            hostName = "TestCarUnit",
            controlPort = 0,
            audioUdpPort = 0,
            discoveryUdpPort = -1,
            audioOutputFactory = { fakeOutput },
            onStateChanged = {},
        )

        val hostState = host.start()
        assertTrue(hostState.running)
        assertEquals(6, host.currentPairingCode.length)

        val fakeInput = object : MicAudioInput {
            override val sampleRate: Int = 48_000
            private var closed = false
            override fun read(buffer: ShortArray, count: Int): Int {
                if (closed) return -1
                for (i in 0 until count) {
                    buffer[i] = if ((i / 10) % 2 == 0) 12000 else -12000
                }
                Thread.sleep(10)
                return count
            }

            override fun close() {
                closed = true
            }
        }

        val liveLatch = CountDownLatch(1)
        val client = WirelessMicClientEngine(
            hostAddressRaw = "127.0.0.1:${host.actualControlPort}",
            pairingCode = host.currentPairingCode,
            singerName = "BackseatPhone",
            audioInputFactory = { fakeInput },
            onStateChanged = { st ->
                if (st.phase == WirelessMicClientPhase.LIVE) {
                    liveLatch.countDown()
                }
            },
        )

        try {
            client.start()
            assertTrue("Client did not reach LIVE", liveLatch.await(4, TimeUnit.SECONDS))
            assertTrue("Host mixer did not output client audio", audioReceivedLatch.await(4, TimeUnit.SECONDS))
            assertTrue(mixedFrames.isNotEmpty())
        } finally {
            client.stop()
            host.stop()
        }
    }

    @Test
    fun jitterBufferDoesNotCountPreRollAsLossAndResamples44100Contiguously() {
        val jb = WirelessMicJitterBuffer(outputSampleRate = 48_000, minDelayMs = 20.0)
        // Push 4 consecutive 44.1 kHz frames (441 samples each -> 480 output samples each).
        for (i in 0 until 4) {
            val frame = ShortArray(441) { 10_000 }
            jb.push(frame, 441, 44_100, i * 441L, i * 10.0, 10.0 + i * 10.0)
        }
        val out = FloatArray(480)
        // First 2 reads are pre-roll silence (before sample 0); should not add to concealedMs.
        repeat(2) {
            assertFalse(jb.read(out, 480, noiseGateEnabled = false))
        }
        assertEquals(0.0, jb.stats().concealedMs, 1e-6)
        // Next 4 reads should all be contiguous real resampled audio with 0 concealedMs.
        // The very first frame smoothly fades in over 128 samples to avoid startup clicks.
        repeat(4) { idx ->
            assertTrue(jb.read(out, 480, noiseGateEnabled = false))
            if (idx == 0) {
                assertTrue("Expected smooth fade-in to reach steady amplitude", out.last() > 0.25f)
            } else {
                assertTrue(out.all { it > 0.25f })
            }
        }
        assertEquals(0.0, jb.stats().concealedMs, 1e-6)
    }

    @Test
    fun jitterBufferKeepsNoiseGateClosedAcrossDroppedFrame() {
        val jb = WirelessMicJitterBuffer(outputSampleRate = 48_000, minDelayMs = 10.0)
        // Quiet noise floor (~ -60 dB -> amplitude ~30) fed at real-time 10 ms cadence so noise gate closes smoothly.
        val quiet = ShortArray(480) { 30 }
        val out = FloatArray(480)
        jb.push(quiet, 480, 48_000, 0L, 0.0, 10.0)
        assertFalse(jb.read(out, 480, noiseGateEnabled = true, gateThresholdDb = -46f)) // 10 ms pre-roll
        for (i in 1..40) {
            jb.push(quiet, 480, 48_000, i * 480L, i * 10.0, 10.0 + i * 10.0)
            assertTrue(jb.read(out, 480, noiseGateEnabled = true, gateThresholdDb = -46f))
        }
        // Drain frame 40, then drop frame 41 (read with no queued audio), then receive frame 42.
        assertTrue(jb.read(out, 480, noiseGateEnabled = true, gateThresholdDb = -46f))
        assertFalse(jb.read(out, 480, noiseGateEnabled = true, gateThresholdDb = -46f))
        jb.push(quiet, 480, 48_000, 42 * 480L, 420.0, 430.0)
        // Periodic PLC may hold readPos briefly waiting for late frame 41; advance until frame 42 plays.
        var playedResumedFrame = false
        repeat(2) {
            if (jb.read(out, 480, noiseGateEnabled = true, gateThresholdDb = -46f)) {
                playedResumedFrame = true
            }
        }
        assertTrue("Expected resumed frame 42 to play", playedResumedFrame)
        // Gate should still strongly attenuate the quiet frame (< 25% of raw 30/32768 ≈ 0.000915).
        val peak = out.maxOf { abs(it) }
        assertTrue("Expected noise gate to remain attenuated after dropped frame, got peak=$peak", peak < 0.00025f)
    }

    @Test
    fun nonLanInterfacesAreFilteredOut() {
        assertTrue(WirelessMicNetUtils.isNonLanInterfaceName("rmnet_data0"))
        assertTrue(WirelessMicNetUtils.isNonLanInterfaceName("v4-rmnet_data1"))
        assertTrue(WirelessMicNetUtils.isNonLanInterfaceName("ccmni0"))
        assertTrue(WirelessMicNetUtils.isNonLanInterfaceName("tun0"))
        assertTrue(WirelessMicNetUtils.isNonLanInterfaceName("utun0"))
        assertTrue(WirelessMicNetUtils.isNonLanInterfaceName("wg0"))
        assertFalse(WirelessMicNetUtils.isNonLanInterfaceName("wlan0"))
        assertFalse(WirelessMicNetUtils.isNonLanInterfaceName("ap0"))
        assertFalse(WirelessMicNetUtils.isNonLanInterfaceName("swlan0"))
        assertFalse(WirelessMicNetUtils.isNonLanInterfaceName("eth0"))
    }

    @Test
    fun hostRejectsWrongCodeLocksOutAndSupportsKickBye() {
        val noOpOutput = object : MicAudioOutput {
            override fun write(samples: ShortArray, count: Int) = Unit
            override fun pause() = Unit
            override fun close() = Unit
        }
        var latestHostState = WirelessMicHostState()
        val host = WirelessMicHostEngine(
            bindAddress = InetAddress.getByName("127.0.0.1"),
            advertisedIp = "127.0.0.1",
            hostName = "LockoutUnit",
            controlPort = 0,
            audioUdpPort = 0,
            discoveryUdpPort = -1,
            audioOutputFactory = { noOpOutput },
            onStateChanged = { latestHostState = it },
        )
        assertTrue(host.start().running)

        fun makeInput(): MicAudioInput = object : MicAudioInput {
            override val sampleRate: Int = 48_000
            @Volatile private var closed = false
            override fun read(buffer: ShortArray, count: Int): Int {
                if (closed) return -1
                buffer.fill(1000, 0, count)
                Thread.sleep(10)
                return count
            }

            override fun close() {
                closed = true
            }
        }

        try {
            val badCode = if (host.currentPairingCode == "000000") "999999" else "000000"
            // 10 wrong codes trigger 403, 11th triggers 429 TOO_MANY_ATTEMPTS
            for (attempt in 1..WirelessMicConstants.MAX_PAIR_ATTEMPTS) {
                val errLatch = CountDownLatch(1)
                var gotError: WirelessMicError? = null
                val c = WirelessMicClientEngine(
                    hostAddressRaw = "127.0.0.1:${host.actualControlPort}",
                    pairingCode = badCode,
                    singerName = "Bad",
                    audioInputFactory = ::makeInput,
                    onStateChanged = { st ->
                        if (st.phase == WirelessMicClientPhase.ERROR) {
                            gotError = st.errorCode
                            errLatch.countDown()
                        }
                    },
                )
                c.start()
                assertTrue("Attempt $attempt did not error", errLatch.await(3, TimeUnit.SECONDS))
                assertEquals(WirelessMicError.WRONG_PAIRING_CODE, gotError)
            }

            val lockLatch = CountDownLatch(1)
            var lockError: WirelessMicError? = null
            WirelessMicClientEngine(
                hostAddressRaw = "127.0.0.1:${host.actualControlPort}",
                pairingCode = host.currentPairingCode,
                singerName = "LockedOut",
                audioInputFactory = ::makeInput,
                onStateChanged = { st ->
                    if (st.phase == WirelessMicClientPhase.ERROR) {
                        lockError = st.errorCode
                        lockLatch.countDown()
                    }
                },
            ).start()
            assertTrue(lockLatch.await(3, TimeUnit.SECONDS))
            assertEquals(WirelessMicError.TOO_MANY_ATTEMPTS, lockError)

            // Rotating code clears lockout and lets singer connect, then host kicks singer with TYPE_BYE.
            host.rotatePairingCode()
            val liveLatch = CountDownLatch(1)
            val kickLatch = CountDownLatch(1)
            var kickError: WirelessMicError? = null
            val client = WirelessMicClientEngine(
                hostAddressRaw = "127.0.0.1:${host.actualControlPort}",
                pairingCode = host.currentPairingCode,
                singerName = "KickTarget",
                audioInputFactory = ::makeInput,
                onStateChanged = { st ->
                    if (st.phase == WirelessMicClientPhase.LIVE) liveLatch.countDown()
                    if (st.phase == WirelessMicClientPhase.ERROR) {
                        kickError = st.errorCode
                        kickLatch.countDown()
                    }
                },
            )
            client.start()
            assertTrue(liveLatch.await(4, TimeUnit.SECONDS))

            // Wait briefly for UDP packet to register remote address on host before kicking.
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            while (latestHostState.singers.isEmpty() && System.nanoTime() < deadline) {
                Thread.sleep(20)
            }
            val token = latestHostState.singers.first().token
            Thread.sleep(100)
            host.kickSinger(token)

            assertTrue("Kicked client did not receive TYPE_BYE", kickLatch.await(4, TimeUnit.SECONDS))
            assertEquals(WirelessMicError.DISCONNECTED_BY_HOST, kickError)
        } finally {
            host.stop()
        }
    }

    @Test
    fun hostEnforcesMaxFourSingersCap() {
        val noOpOutput = object : MicAudioOutput {
            override fun write(samples: ShortArray, count: Int) = Unit
            override fun pause() = Unit
            override fun close() = Unit
        }
        val host = WirelessMicHostEngine(
            bindAddress = InetAddress.getByName("127.0.0.1"),
            advertisedIp = "127.0.0.1",
            hostName = "CapUnit",
            controlPort = 0,
            audioUdpPort = 0,
            discoveryUdpPort = -1,
            audioOutputFactory = { noOpOutput },
            onStateChanged = {},
        )
        assertTrue(host.start().running)

        fun makeInput(): MicAudioInput = object : MicAudioInput {
            override val sampleRate: Int = 48_000
            @Volatile private var closed = false
            override fun read(buffer: ShortArray, count: Int): Int {
                if (closed) return -1
                buffer.fill(500, 0, count)
                Thread.sleep(10)
                return count
            }

            override fun close() {
                closed = true
            }
        }

        val clients = mutableListOf<WirelessMicClientEngine>()
        try {
            for (i in 1..WirelessMicConstants.MAX_SINGERS) {
                val liveLatch = CountDownLatch(1)
                val c = WirelessMicClientEngine(
                    hostAddressRaw = "127.0.0.1:${host.actualControlPort}",
                    pairingCode = host.currentPairingCode,
                    singerName = "Singer-$i",
                    audioInputFactory = ::makeInput,
                    onStateChanged = { st -> if (st.phase == WirelessMicClientPhase.LIVE) liveLatch.countDown() },
                )
                clients += c
                c.start()
                assertTrue("Singer $i did not reach LIVE", liveLatch.await(4, TimeUnit.SECONDS))
            }

            val fullLatch = CountDownLatch(1)
            var fullError: WirelessMicError? = null
            WirelessMicClientEngine(
                hostAddressRaw = "127.0.0.1:${host.actualControlPort}",
                pairingCode = host.currentPairingCode,
                singerName = "Singer-5",
                audioInputFactory = ::makeInput,
                onStateChanged = { st ->
                    if (st.phase == WirelessMicClientPhase.ERROR) {
                        fullError = st.errorCode
                        fullLatch.countDown()
                    }
                },
            ).start()
            assertTrue("5th singer did not fail with HOST_FULL", fullLatch.await(4, TimeUnit.SECONDS))
            assertEquals(WirelessMicError.HOST_FULL, fullError)
        } finally {
            clients.forEach { it.stop() }
            host.stop()
        }
    }

    @Test
    fun clientStopDoesNotReleaseAudioInputWhileReadIsBlocked() {
        val noOpOutput = object : MicAudioOutput {
            override fun write(samples: ShortArray, count: Int) = Unit
            override fun pause() = Unit
            override fun close() = Unit
        }
        val host = WirelessMicHostEngine(
            bindAddress = InetAddress.getByName("127.0.0.1"),
            advertisedIp = "127.0.0.1",
            hostName = "StopSafetyUnit",
            controlPort = 0,
            audioUdpPort = 0,
            discoveryUdpPort = -1,
            audioOutputFactory = { noOpOutput },
            onStateChanged = {},
        )
        assertTrue(host.start().running)

        val readEnteredLatch = CountDownLatch(1)
        val stopCaptureLatch = CountDownLatch(1)
        val stoppedLatch = CountDownLatch(1)
        val inRead = AtomicBoolean(false)
        val closeWhileReading = AtomicBoolean(false)
        val closeCount = AtomicInteger(0)
        val stopCaptureCount = AtomicInteger(0)

        val blockingInput = object : MicAudioInput {
            override val sampleRate: Int = 48_000
            override fun read(buffer: ShortArray, count: Int): Int {
                inRead.set(true)
                try {
                    readEnteredLatch.countDown()
                    // Block until stopCapture() wakes us up, mirroring AudioRecord.READ_BLOCKING.
                    stopCaptureLatch.await(3, TimeUnit.SECONDS)
                    return -1
                } finally {
                    inRead.set(false)
                }
            }

            override fun stopCapture() {
                stopCaptureCount.incrementAndGet()
                stopCaptureLatch.countDown()
            }

            override fun close() {
                if (inRead.get()) closeWhileReading.set(true)
                closeCount.incrementAndGet()
            }
        }

        val liveAfterStop = AtomicBoolean(false)
        val stoppedRequested = AtomicBoolean(false)
        val client = WirelessMicClientEngine(
            hostAddressRaw = "127.0.0.1:${host.actualControlPort}",
            pairingCode = host.currentPairingCode,
            singerName = "SafeStopPhone",
            audioInputFactory = { blockingInput },
            onStateChanged = { st ->
                if (stoppedRequested.get() && st.phase == WirelessMicClientPhase.LIVE) {
                    liveAfterStop.set(true)
                }
            },
            onStopped = { stoppedLatch.countDown() },
        )

        try {
            client.start()
            assertTrue("Client did not enter read()", readEnteredLatch.await(4, TimeUnit.SECONDS))
            stoppedRequested.set(true)
            client.stop()
            assertTrue("Client did not stop cleanly", stoppedLatch.await(4, TimeUnit.SECONDS))
            assertTrue("Expected stopCapture() to be invoked", stopCaptureCount.get() >= 1)
            assertFalse("AudioRecord.close() must not run while read() is active", closeWhileReading.get())
            assertEquals("AudioRecord.close() should run exactly once", 1, closeCount.get())
            assertFalse("Client must not emit LIVE after stop()", liveAfterStop.get())
        } finally {
            client.stop()
            host.stop()
        }
    }

    @Test
    fun hostMixerOutputsSmoothConcealmentWhenPacketDrops() {
        val writtenFrames = CopyOnWriteArrayList<ShortArray>()
        val sawRealAudio = AtomicBoolean(false)
        val sawMidDecay = AtomicBoolean(false)
        val concealmentObservedLatch = CountDownLatch(1)

        val captureOutput = object : MicAudioOutput {
            override fun write(samples: ShortArray, count: Int) {
                val copy = samples.copyOf(count)
                writtenFrames.add(copy)
                val framePeak = (0 until count step 2).maxOfOrNull { abs(copy[it].toInt()) } ?: 0
                if (framePeak > 10_000) {
                    sawRealAudio.set(true)
                } else if (sawRealAudio.get() && framePeak in 1_000..9_000) {
                    // Periodic waveform PLC smoothly fades over 12–55 ms rather than hard-cutting to zero.
                    sawMidDecay.set(true)
                } else if (sawMidDecay.get() && framePeak < 800) {
                    concealmentObservedLatch.countDown()
                }
            }

            override fun pause() = Unit
            override fun close() = Unit
        }

        val host = WirelessMicHostEngine(
            bindAddress = InetAddress.getByName("127.0.0.1"),
            advertisedIp = "127.0.0.1",
            hostName = "ConcealUnit",
            controlPort = 0,
            audioUdpPort = 0,
            discoveryUdpPort = -1,
            audioOutputFactory = { captureOutput },
            onStateChanged = {},
        )
        host.setMasterVolume(1.0f)
        host.setNoiseGateEnabled(false)
        host.setFrequencyShiftEnabled(false)
        host.setKtvEffect(WirelessMicKtvEffect.OFF)
        assertTrue(host.start().running)

        val framesSent = AtomicInteger(0)
        val burstThenDropInput = object : MicAudioInput {
            override val sampleRate: Int = 48_000
            @Volatile private var stopped = false
            override fun read(buffer: ShortArray, count: Int): Int {
                if (stopped) return -1
                val idx = framesSent.incrementAndGet()
                if (idx <= 8) {
                    // 1 kHz cosine completes exact cycles per 480-sample frame so every frame boundary is at peak.
                    for (i in 0 until count) {
                        buffer[i] = (16_000.0 * kotlin.math.cos(2.0 * Math.PI * 1000.0 * i / 48_000.0)).toInt().toShort()
                    }
                    Thread.sleep(10)
                    return count
                }
                // Pause sending so the host mixer hits packet loss concealment instead of hard silence.
                Thread.sleep(50)
                return 0
            }

            override fun stopCapture() {
                stopped = true
            }

            override fun close() {
                stopped = true
            }
        }

        val client = WirelessMicClientEngine(
            hostAddressRaw = "127.0.0.1:${host.actualControlPort}",
            pairingCode = host.currentPairingCode,
            singerName = "DropPhone",
            audioInputFactory = { burstThenDropInput },
            onStateChanged = {},
        )

        try {
            client.start()
            assertTrue(
                "Expected host mixer to output smooth fade-to-zero concealment frame on packet drop",
                concealmentObservedLatch.await(4, TimeUnit.SECONDS),
            )
        } finally {
            client.stop()
            host.stop()
        }
    }

    @Test
    fun jitterBufferRecoversAfterSenderStallAndDropsOldOutOfOrderPackets() {
        val jb = WirelessMicJitterBuffer(outputSampleRate = 48_000, minDelayMs = 20.0)
        val out = FloatArray(480)
        val frame = ShortArray(480) { 12_000 }

        // Establish steady stream: 2 frames pre-roll + 4 frames played.
        jb.push(frame, 480, 48_000, 0L, 0.0, 10.0)
        repeat(2) { assertFalse(jb.read(out, 480)) }
        for (i in 1..4) {
            jb.push(frame, 480, 48_000, i * 480L, i * 10.0, 10.0 + i * 10.0)
            assertTrue(jb.read(out, 480))
        }
        // Drain frame 4
        assertTrue(jb.read(out, 480))

        // Simulate a 50 ms sender capture stall (well within 450 ms capacity).
        repeat(5) {
            assertFalse(jb.read(out, 480))
        }

        // Sender resumes with frames 5..16 after the 50 ms stall; adaptive delay expands to ~70 ms
        // (20 ms min + 50 ms observed jitter), then plays subsequent frames continuously.
        var recoveredRealFrames = 0
        for (i in 5..16) {
            jb.push(frame, 480, 48_000, i * 480L, i * 10.0, 60.0 + i * 10.0)
            if (jb.read(out, 480)) {
                recoveredRealFrames++
            }
        }
        assertTrue("Expected jitter estimate to reflect 50 ms stall, got ${jb.stats().jitterMs}", jb.stats().jitterMs >= 45f)
        assertTrue("Expected jitter buffer to recover after sender stall, got $recoveredRealFrames", recoveredRealFrames >= 4)

        // An ancient out-of-order packet (frame 1, well below highestWritten) must still be dropped without re-anchoring.
        val lateBefore = jb.stats().latePackets
        jb.push(frame, 480, 48_000, 480L, 10.0, 200.0)
        assertEquals(lateBefore + 1, jb.stats().latePackets)
    }

    @Test
    fun jitterBufferLatencyDoesNotDoubleCountFrameDuration() {
        val jb = WirelessMicJitterBuffer(outputSampleRate = 48_000, minDelayMs = 20.0)
        val frame = ShortArray(480) { 8_000 }
        // 10 ms frame captured at t=100..110, arrives at t=115 (5 ms network one-way).
        // Buffer starts with 20 ms pre-roll + 10 ms frame = 30 ms queued -> total 35 ms.
        jb.push(frame, 480, 48_000, 0L, captureAtHostMs = 100.0, arrivalHostMs = 115.0)
        assertEquals(35.0f, jb.stats().latencyMs, 0.5f)
    }

    @Test
    fun clientFailsWithMicUnavailableWhenAudioReadReturnsError() {
        val noOpOutput = object : MicAudioOutput {
            override fun write(samples: ShortArray, count: Int) = Unit
            override fun pause() = Unit
            override fun close() = Unit
        }
        val host = WirelessMicHostEngine(
            bindAddress = InetAddress.getByName("127.0.0.1"),
            advertisedIp = "127.0.0.1",
            hostName = "MicErrorUnit",
            controlPort = 0,
            audioUdpPort = 0,
            discoveryUdpPort = -1,
            audioOutputFactory = { noOpOutput },
            onStateChanged = {},
        )
        assertTrue(host.start().running)

        val reads = AtomicInteger(0)
        val failingInput = object : MicAudioInput {
            override val sampleRate: Int = 48_000
            override fun read(buffer: ShortArray, count: Int): Int {
                return if (reads.incrementAndGet() <= 2) {
                    buffer.fill(1000, 0, count)
                    Thread.sleep(10)
                    count
                } else {
                    -6 // AudioRecord.ERROR_DEAD_OBJECT
                }
            }

            override fun close() = Unit
        }

        val errLatch = CountDownLatch(1)
        val stoppedLatch = CountDownLatch(1)
        var gotError: WirelessMicError? = null
        val client = WirelessMicClientEngine(
            hostAddressRaw = "127.0.0.1:${host.actualControlPort}",
            pairingCode = host.currentPairingCode,
            singerName = "DeadMicPhone",
            audioInputFactory = { failingInput },
            onStateChanged = { st ->
                if (st.phase == WirelessMicClientPhase.ERROR) {
                    gotError = st.errorCode
                    errLatch.countDown()
                }
            },
            onStopped = { stoppedLatch.countDown() },
        )

        try {
            client.start()
            assertTrue("Client did not fail promptly on negative read()", errLatch.await(3, TimeUnit.SECONDS))
            assertTrue("Client did not invoke onStopped()", stoppedLatch.await(3, TimeUnit.SECONDS))
            assertEquals(WirelessMicError.MIC_UNAVAILABLE, gotError)
        } finally {
            client.stop()
            host.stop()
        }
    }

    @Test
    fun jitterBufferDropsAncientOutOfOrderPacketBeyondCapacityWithoutWipingBuffer() {
        val jb = WirelessMicJitterBuffer(outputSampleRate = 48_000, minDelayMs = 20.0)
        val out = FloatArray(480)
        val frame = ShortArray(480) { 10_000 }

        // Establish a 650 ms stream (> 450 ms ring capacity) with 3 live frames queued ahead.
        jb.push(frame, 480, 48_000, 0L, 0.0, 10.0)
        repeat(2) { assertFalse(jb.read(out, 480)) } // 20 ms pre-roll
        for (i in 1..62) {
            jb.push(frame, 480, 48_000, i * 480L, i * 10.0, 10.0 + i * 10.0)
            assertTrue("Expected continuous audio at frame $i", jb.read(out, 480))
        }
        // Queue frames 63 and 64 without reading them yet (62, 63, 64 are buffered).
        jb.push(frame, 480, 48_000, 63 * 480L, 630.0, 640.0)
        jb.push(frame, 480, 48_000, 64 * 480L, 640.0, 650.0)

        val lateBefore = jb.stats().latePackets
        val concealedBefore = jb.stats().concealedMs

        // Push an ancient packet > 450 ms behind readCursor (frame 1 while cursor is at frame 62).
        jb.push(frame, 480, 48_000, 480L, 10.0, 655.0)
        assertEquals(lateBefore + 1, jb.stats().latePackets)

        // Buffered live frames 62..64 must still play out cleanly with no buffer wipe or concealment.
        repeat(3) { idx ->
            assertTrue("Buffered live frame $idx was wiped by ancient out-of-order packet", jb.read(out, 480))
            assertTrue(out.all { it > 0.25f })
        }
        assertEquals(concealedBefore, jb.stats().concealedMs, 1e-6)
    }

    @Test
    fun zeroAllocationAudioEncodeAndDecodeIntoRoundTrip() {
        val pcm = ShortArray(240) { i -> ((i * 137) % 20_000 - 10_000).toShort() }
        val wire = ByteArray(WirelessMicConstants.HEADER_BYTES + pcm.size * 2)
        val len = WirelessMicPacket.encodeAudioInto(
            target = wire,
            token = 0x55AA1234,
            sampleCount = pcm.size,
            flags = WirelessMicConstants.FLAG_MUTED,
            sampleRate = 48_000,
            sampleIndex = 48_000L,
            timestampMs = 987.654,
            samples = pcm,
        )
        assertEquals(WirelessMicConstants.HEADER_BYTES + pcm.size * 2, len)

        val header = MutablePacketHeader()
        val decodedSamples = ShortArray(WirelessMicConstants.MAX_PACKET_SAMPLES)
        assertTrue(WirelessMicPacket.decodeInto(wire, len, header, decodedSamples))
        assertEquals(WirelessMicConstants.TYPE_AUDIO, header.type)
        assertEquals(0x55AA1234, header.token)
        assertEquals(pcm.size, header.sampleCount)
        assertEquals(WirelessMicConstants.FLAG_MUTED, header.flags)
        assertEquals(48_000, header.sampleRate)
        assertEquals(48_000L, header.sampleIndex)
        assertEquals(987.654, header.timestampMs, 1e-6)
        assertArrayEquals(pcm, decodedSamples.copyOf(header.sampleCount))
    }

    @Test
    fun jitterBufferIgnoresTopTwoOutliersInEightSecondWindow() {
        val jb = WirelessMicJitterBuffer(outputSampleRate = 48_000)
        val frameSamples = 240 // 5 ms
        val frame = ShortArray(frameSamples) { 6_000 }
        val out = FloatArray(frameSamples)

        // Stream 10.5 seconds (2100 frames) with steady 2 ms network variation.
        // Once the 8 s window is established (> 1600 frames), inject two isolated 75 ms Wi-Fi spikes.
        for (i in 0 until 2100) {
            val captureMs = i * 5.0
            val extraDelay = when (i) {
                1700, 1900 -> 75.0
                else -> (i % 3).toDouble() // 0..2 ms normal jitter
            }
            val arrivalMs = captureMs + 5.0 + extraDelay
            jb.push(frame, frameSamples, 48_000, i.toLong() * frameSamples, captureMs, arrivalMs)
            jb.read(out, frameSamples, nowHostMs = captureMs + 5.0)
        }

        val stats = jb.stats()
        // Top-2 outlier rejection keeps lateness near ~2 ms instead of inflating to 75 ms.
        assertTrue("Expected Top-2 outlier filter to keep jitter < 10 ms, got ${stats.jitterMs} ms", stats.jitterMs < 10f)
        assertTrue("Expected ultra-low steady latency < 20 ms, got ${stats.latencyMs} ms", stats.latencyMs < 20f)
    }

    @Test
    fun jitterBufferWsolaSpliceActivelyShrinksExcessBufferDelay() {
        val jb = WirelessMicJitterBuffer(outputSampleRate = 48_000)
        val frameSamples = 240 // 5 ms
        val out = FloatArray(frameSamples)

        // Feed a clean 220 Hz sung tone (period ≈ 218 samples) with a brief 45 ms burst of jitter
        // across 3 consecutive slots so the buffer expands, then settle back to clean 1 ms Wi-Fi.
        var sampleIdx = 0L
        fun makeToneFrame(start: Long): ShortArray = ShortArray(frameSamples) { k ->
            (10_000.0 * kotlin.math.sin(2.0 * Math.PI * 220.0 * (start + k) / 48_000.0)).toInt().toShort()
        }

        // Warm up 500 ms cleanly, then inject a 40 ms jitter excursion for 400 ms, then 10 seconds clean.
        var peakLatencyMs = 0f
        for (i in 0 until 2180) {
            val captureMs = i * 5.0
            val jitter = if (i in 100..180) 40.0 else 1.0
            val arrivalMs = captureMs + 5.0 + jitter
            jb.push(makeToneFrame(sampleIdx), frameSamples, 48_000, sampleIdx, captureMs, arrivalMs)
            jb.read(out, frameSamples, nowHostMs = captureMs + 5.0)
            sampleIdx += frameSamples
            if (i in 120..220) {
                peakLatencyMs = maxOf(peakLatencyMs, jb.stats().latencyMs)
            }
        }

        val settledLatencyMs = jb.stats().latencyMs
        assertTrue("Expected latency to expand during sustained 40 ms jitter (peak=$peakLatencyMs)", peakLatencyMs >= 30f)
        assertTrue(
            "Expected WSOLA splice + PLL to shrink latency back down (< 20 ms) after network stabilizes, got $settledLatencyMs ms",
            settledLatencyMs < 20f,
        )
    }

    @Test
    fun jitterBufferPllTracksSenderClockDriftWithoutGrowingLatency() {
        val jb = WirelessMicJitterBuffer(outputSampleRate = 48_000)
        val frameSamples = 240 // 5 ms nominal
        val out = FloatArray(frameSamples)

        // Sender clock runs +500 ppm faster than host (every 5 ms of sender audio arrives every 4.9975 ms of host time),
        // while the host mixer reads steadily every 5.0000 ms on the host clock.
        var sampleIdx = 0L
        var nextPushHostMs = 5.0
        val senderStepHostMs = 5.0 / 1.0005
        for (tick in 0 until 4000) {
            val hostNowMs = tick * 5.0 + 5.0
            while (nextPushHostMs <= hostNowMs) {
                val frame = ShortArray(frameSamples) { k ->
                    (8_000.0 * kotlin.math.sin(2.0 * Math.PI * 330.0 * (sampleIdx + k) / 48_000.0)).toInt().toShort()
                }
                jb.push(frame, frameSamples, 48_000, sampleIdx, nextPushHostMs - senderStepHostMs, nextPushHostMs)
                sampleIdx += frameSamples
                nextPushHostMs += senderStepHostMs
            }
            jb.read(out, frameSamples, nowHostMs = hostNowMs)
        }

        val stats = jb.stats()
        assertTrue("Expected PLL/splice to keep latency < 20 ms under +500 ppm drift, got ${stats.latencyMs} ms", stats.latencyMs < 20f)
        assertTrue("Expected positive drift compensation tracking, got ${stats.driftPpm} ppm", stats.driftPpm > 100f)
    }

    @Test
    fun feedbackGuardAsyncAnalysisSuppressesHowlingOffMixerThread() {
        val sr = 48_000
        val guard = WirelessMicFeedbackGuard(sr.toFloat(), asyncAnalysis = true)
        try {
            val frameSamples = 240 // 5 ms
            val delaySamples = (sr * 0.040).toInt()
            val delayLine = FloatArray(delaySamples)
            var delayIdx = 0

            val w0 = 2.0 * Math.PI * 1800.0 / sr
            val alpha = kotlin.math.sin(w0) / (2.0 * 18.0)
            val a0 = 1.0 + alpha
            val b0 = (alpha * 1.45 / a0).toFloat()
            val b2 = (-alpha * 1.45 / a0).toFloat()
            val a1 = (-2.0 * kotlin.math.cos(w0) / a0).toFloat()
            val a2 = ((1.0 - alpha) / a0).toFloat()
            var rz1 = 0f
            var rz2 = 0f

            val buf = FloatArray(frameSamples)
            var peakAfterStabilize = 0f
            var rng = 7654321L

            // Simulate 2.5 seconds (500 x 5 ms frames), yielding briefly every hop so the async worker runs.
            for (frame in 0 until 500) {
                for (i in 0 until frameSamples) {
                    rng = rng * 6364136223846793005L + 1442695040888963407L
                    val noise = (((rng ushr 33).toInt() and 0x7FFF) / 32768f - 0.5f) * 0.002f
                    val delayed = delayLine[(delayIdx + i) % delaySamples]
                    val res = b0 * delayed + rz1
                    rz1 = -a1 * res + rz2
                    rz2 = b2 * delayed - a2 * res
                    buf[i] = (noise + res).coerceIn(-1f, 1f)
                }
                guard.process(buf, frameSamples)
                if (frame % 2 == 1) {
                    Thread.sleep(2)
                }
                for (i in 0 until frameSamples) {
                    delayLine[delayIdx] = buf[i]
                    if (++delayIdx >= delaySamples) delayIdx = 0
                    val a = abs(buf[i])
                    if (frame >= 380 && a > peakAfterStabilize) {
                        peakAfterStabilize = a
                    }
                }
            }

            val state = guard.state()
            assertTrue("Expected async FeedbackGuard to notch howling, state=$state", state.notches >= 1 && state.confirmed >= 1)
            assertTrue("Expected async FeedbackGuard to suppress howl below saturation, peak=$peakAfterStabilize", peakAfterStabilize < 0.25f)
        } finally {
            guard.close()
        }
    }

    @Test
    fun hostEngineTracksIsRunningAndNotifiesImmediatelyOnClientMicFailure() {
        val noOpOutput = object : MicAudioOutput {
            override fun write(samples: ShortArray, count: Int) = Unit
            override fun pause() = Unit
            override fun close() = Unit
        }
        val singerJoined = CountDownLatch(1)
        val singerRemoved = CountDownLatch(1)
        val sawSinger = AtomicBoolean(false)
        val host = WirelessMicHostEngine(
            bindAddress = InetAddress.getByName("127.0.0.1"),
            advertisedIp = "127.0.0.1",
            hostName = "RunningStateUnit",
            controlPort = 0,
            audioUdpPort = 0,
            discoveryUdpPort = -1,
            audioOutputFactory = { noOpOutput },
            onStateChanged = { st ->
                if (st.singers.isNotEmpty()) {
                    sawSinger.set(true)
                    singerJoined.countDown()
                } else if (sawSinger.get() && st.running) {
                    singerRemoved.countDown()
                }
            },
        )
        assertFalse(host.isRunning)
        assertTrue(host.start().running)
        assertTrue(host.isRunning)

        val reads = AtomicInteger(0)
        val shortLivedInput = object : MicAudioInput {
            override val sampleRate: Int = 48_000
            override fun read(buffer: ShortArray, count: Int): Int {
                return if (reads.incrementAndGet() <= 5) {
                    buffer.fill(1000, 0, count)
                    Thread.sleep(10)
                    count
                } else {
                    -6
                }
            }

            override fun close() = Unit
        }

        val client = WirelessMicClientEngine(
            hostAddressRaw = "127.0.0.1:${host.actualControlPort}",
            pairingCode = host.currentPairingCode,
            singerName = "ByePhone",
            audioInputFactory = { shortLivedInput },
            onStateChanged = {},
        )
        try {
            client.start()
            assertTrue("Singer did not join host", singerJoined.await(3, TimeUnit.SECONDS))
            // Should be removed promptly via TYPE_BYE (< 2 s), well before the 4 s idle timeout.
            assertTrue("Host did not remove singer promptly via TYPE_BYE", singerRemoved.await(2, TimeUnit.SECONDS))
        } finally {
            client.stop()
            host.stop()
            assertFalse(host.isRunning)
        }
    }

    @Test
    fun vocalProcessorBoostsQuietVoiceAndCompressesLoudVoiceCleanly() {
        val processor = WirelessMicVocalProcessor(48_000)
        processor.configure(WirelessMicKtvEffect.OFF, 0f)

        val frameSamples = 480
        val monoIn = FloatArray(frameSamples)
        val stereoOut = ShortArray(frameSamples * 2)

        // Quiet singing signal (~-28 dBFS, amplitude 0.04 at 440 Hz)
        var quietSumSq = 0.0
        repeat(20) { block ->
            for (i in 0 until frameSamples) {
                val sampleIdx = block * frameSamples + i
                monoIn[i] = 0.04f * kotlin.math.sin(2.0 * Math.PI * 440.0 * sampleIdx / 48_000.0).toFloat()
            }
            processor.processMonoToStereoPcm(monoIn, frameSamples, masterVolume = 1.0f, stereoOutShort = stereoOut)
            if (block >= 10) {
                for (i in 0 until frameSamples) {
                    val v = stereoOut[i * 2] / 32768.0
                    quietSumSq += v * v
                }
            }
        }
        val quietOutRms = kotlin.math.sqrt(quietSumSq / (10 * frameSamples))
        val quietInRms = 0.04 / kotlin.math.sqrt(2.0)
        val gainDb = 20.0 * kotlin.math.log10(quietOutRms / quietInRms)
        assertTrue("Expected quiet vocals to receive >= +8 dB clean boost, got $gainDb dB", gainDb >= 8.0)

        // Loud singing signal (~-4 dBFS, amplitude 0.63) should be compressed smoothly without hard saturation
        processor.reset()
        var loudPeak = 0
        var loudSumSq = 0.0
        repeat(20) { block ->
            for (i in 0 until frameSamples) {
                val sampleIdx = block * frameSamples + i
                monoIn[i] = 0.63f * kotlin.math.sin(2.0 * Math.PI * 440.0 * sampleIdx / 48_000.0).toFloat()
            }
            processor.processMonoToStereoPcm(monoIn, frameSamples, masterVolume = 1.0f, stereoOutShort = stereoOut)
            if (block >= 10) {
                for (i in 0 until frameSamples) {
                    val s = abs(stereoOut[i * 2].toInt())
                    if (s > loudPeak) loudPeak = s
                    val v = stereoOut[i * 2] / 32768.0
                    loudSumSq += v * v
                }
            }
        }
        val loudOutRms = kotlin.math.sqrt(loudSumSq / (10 * frameSamples))
        assertTrue("Expected loud signal to stay loud and clear", loudOutRms > quietOutRms * 2.0)
        assertTrue("Expected soft-clipped peak within 16-bit range", loudPeak <= 32767)
    }

    @Test
    fun vocalProcessorProducesStereoKtvReverbAndEchoTailAndDecaysStably() {
        val frameSamples = 480
        val monoIn = FloatArray(frameSamples)
        val stereoOut = ShortArray(frameSamples * 2)

        for (effect in listOf(
            WirelessMicKtvEffect.STUDIO,
            WirelessMicKtvEffect.WARM_PLATE,
            WirelessMicKtvEffect.KTV_ROOM,
            WirelessMicKtvEffect.CLASSIC_ECHO,
            WirelessMicKtvEffect.CONCERT_HALL,
        )) {
            val processor = WirelessMicVocalProcessor(48_000)
            processor.configure(effect, 0.8f)

            // Feed 40 ms vocal burst (4 frames at 800 Hz)
            repeat(4) { block ->
                for (i in 0 until frameSamples) {
                    val idx = block * frameSamples + i
                    monoIn[i] = 0.15f * kotlin.math.sin(2.0 * Math.PI * 800.0 * idx / 48_000.0).toFloat()
                }
                processor.processMonoToStereoPcm(monoIn, frameSamples, masterVolume = 1.0f, stereoOutShort = stereoOut)
            }

            // Feed silence and inspect 40 ms..350 ms window for echo/reverb tail and stereo spread
            monoIn.fill(0f)
            var tailEnergy = 0.0
            var stereoDiffEnergy = 0.0
            repeat(35) { block ->
                processor.processMonoToStereoPcm(monoIn, frameSamples, masterVolume = 1.0f, stereoOutShort = stereoOut)
                if (block in 4..30) {
                    for (i in 0 until frameSamples) {
                        val l = stereoOut[i * 2] / 32768.0
                        val r = stereoOut[i * 2 + 1] / 32768.0
                        tailEnergy += l * l + r * r
                        val diff = l - r
                        stereoDiffEnergy += diff * diff
                    }
                }
            }
            assertTrue("Expected noticeable KTV tail for $effect", tailEnergy > 0.05)
            assertTrue("Expected stereo spread in KTV tail for $effect", stereoDiffEnergy > 0.005)

            // Continue feeding silence (~3 seconds) and verify stable decay (no runaway feedback)
            var finalWindowPeak = 0
            repeat(300) { block ->
                processor.processMonoToStereoPcm(monoIn, frameSamples, masterVolume = 1.0f, stereoOutShort = stereoOut)
                if (block >= 290) {
                    for (s in stereoOut) {
                        val a = abs(s.toInt())
                        if (a > finalWindowPeak) finalWindowPeak = a
                    }
                }
            }
            assertTrue("Expected KTV tail for $effect to decay stably, final peak=$finalWindowPeak", finalWindowPeak < 2500)
        }

        // OFF preset should leave negligible tail after short filter settle
        val dryProcessor = WirelessMicVocalProcessor(48_000)
        dryProcessor.configure(WirelessMicKtvEffect.OFF, 0.8f)
        repeat(4) { block ->
            for (i in 0 until frameSamples) {
                val idx = block * frameSamples + i
                monoIn[i] = 0.15f * kotlin.math.sin(2.0 * Math.PI * 800.0 * idx / 48_000.0).toFloat()
            }
            dryProcessor.processMonoToStereoPcm(monoIn, frameSamples, masterVolume = 1.0f, stereoOutShort = stereoOut)
        }
        monoIn.fill(0f)
        repeat(6) {
            dryProcessor.processMonoToStereoPcm(monoIn, frameSamples, masterVolume = 1.0f, stereoOutShort = stereoOut)
        }
        var dryTailPeak = 0
        repeat(10) {
            dryProcessor.processMonoToStereoPcm(monoIn, frameSamples, masterVolume = 1.0f, stereoOutShort = stereoOut)
            for (s in stereoOut) {
                val a = abs(s.toInt())
                if (a > dryTailPeak) dryTailPeak = a
            }
        }
        assertTrue("Expected OFF preset to have no echo/reverb tail, peak=$dryTailPeak", dryTailPeak < 50)
    }

    @Test
    fun controllerMusicVolumeMultiplierAppliesOnlyWhenSingersAreConnected() {
        try {
            WirelessMicController.publishHostState {
                WirelessMicHostState(running = false, musicVolume = 0.65f, singers = emptyList())
            }
            assertEquals(1.0f, WirelessMicController.musicVolumeMultiplier.value, 1e-4f)

            // Running in standby (0 singers) keeps normal 100% music volume
            WirelessMicController.publishHostState {
                it.copy(running = true, singers = emptyList())
            }
            assertEquals(1.0f, WirelessMicController.musicVolumeMultiplier.value, 1e-4f)

            // Connecting a singer lowers backing music to configured musicVolume
            WirelessMicController.publishHostState {
                it.copy(
                    running = true,
                    singers = listOf(ConnectedSingerState(micId = "mic-1", token = 1, name = "Singer")),
                )
            }
            assertEquals(0.65f, WirelessMicController.musicVolumeMultiplier.value, 1e-4f)

            // Adjusting backing music slider updates multiplier immediately
            WirelessMicController.setHostMusicVolume(0.45f)
            assertEquals(0.45f, WirelessMicController.musicVolumeMultiplier.value, 1e-4f)

            // Disconnecting all singers restores 100% music volume
            WirelessMicController.publishHostState {
                it.copy(running = true, singers = emptyList())
            }
            assertEquals(1.0f, WirelessMicController.musicVolumeMultiplier.value, 1e-4f)
        } finally {
            WirelessMicController.publishHostState { WirelessMicHostState() }
        }
    }

    @Test
    fun feedbackGuardDetectsAndSuppressesSimulatedHowlingLoop() {
        val sr = 48_000
        val guard = WirelessMicFeedbackGuard(sr.toFloat())
        val frameSamples = 480

        // Simulate a 40 ms acoustic feedback loop with a 1800 Hz narrowband room resonance
        // whose open-loop gain is ~+3 dB (1.41x), seeded with tiny ambient noise.
        val delaySamples = (sr * 0.040).toInt()
        val delayLine = FloatArray(delaySamples)
        var delayIdx = 0

        // Narrow 2nd-order bandpass resonator centered at 1800 Hz (Q = 18, peak gain = 1.45)
        val w0 = 2.0 * Math.PI * 1800.0 / sr
        val alpha = kotlin.math.sin(w0) / (2.0 * 18.0)
        val a0 = 1.0 + alpha
        val b0 = (alpha * 1.45 / a0).toFloat()
        val b2 = (-alpha * 1.45 / a0).toFloat()
        val a1 = (-2.0 * kotlin.math.cos(w0) / a0).toFloat()
        val a2 = ((1.0 - alpha) / a0).toFloat()
        var rz1 = 0f
        var rz2 = 0f

        val buf = FloatArray(frameSamples)
        var peakAfterStabilize = 0f
        var maxOverallPeak = 0f
        var rng = 1234567L

        // Run 2.5 seconds (250 frames of 10 ms)
        for (frame in 0 until 250) {
            for (i in 0 until frameSamples) {
                rng = rng * 6364136223846793005L + 1442695040888963407L
                val noise = (((rng ushr 33).toInt() and 0x7FFF) / 32768f - 0.5f) * 0.002f
                val delayed = delayLine[(delayIdx + i) % delaySamples]
                val res = b0 * delayed + rz1
                rz1 = -a1 * res + rz2
                rz2 = b2 * delayed - a2 * res
                buf[i] = (noise + res).coerceIn(-1f, 1f)
            }
            guard.process(buf, frameSamples)
            for (i in 0 until frameSamples) {
                delayLine[delayIdx] = buf[i]
                if (++delayIdx >= delaySamples) delayIdx = 0
                val a = abs(buf[i])
                if (a > maxOverallPeak) maxOverallPeak = a
                if (frame >= 180 && a > peakAfterStabilize) {
                    peakAfterStabilize = a
                }
            }
        }

        val state = guard.state()
        assertTrue(
            "Expected FeedbackGuard to detect and notch 1800 Hz howl, state=$state, maxPeak=$maxOverallPeak, latePeak=$peakAfterStabilize",
            state.notches >= 1 && state.confirmed >= 1,
        )
        assertTrue("Expected howling frequency near 1800 Hz, got ${state.hz}", abs(state.hz - 1800f) < 80f)
        assertTrue("Expected howling loop to be suppressed well below saturation, peak=$peakAfterStabilize", peakAfterStabilize < 0.25f)
    }

    @Test
    fun frequencyShifterShiftsSineByFiveHzWithFlatGainAndImageRejection() {
        val sr = 48_000
        val shifter = WirelessMicFrequencyShifter(sr, 5.0f)
        // 1.5 seconds total: skip 0.5 s filter warm-up, analyze exact 1.0 s (integer cycles of 995/1000/1005 Hz).
        val totalSamples = sr + sr / 2
        val block = 480
        val buf = FloatArray(block)
        val captured = FloatArray(totalSamples)

        for (offset in 0 until totalSamples step block) {
            for (i in 0 until block) {
                val n = offset + i
                buf[i] = 0.5f * kotlin.math.sin(2.0 * Math.PI * 1000.0 * n / sr).toFloat()
            }
            shifter.processInPlace(buf, block)
            buf.copyInto(captured, offset, 0, block)
        }

        val start = sr / 2
        val len = sr
        fun magAt(freqHz: Double): Double {
            var re = 0.0
            var im = 0.0
            for (i in 0 until len) {
                val angle = 2.0 * Math.PI * freqHz * i / sr
                val s = captured[start + i].toDouble()
                re += s * kotlin.math.cos(angle)
                im -= s * kotlin.math.sin(angle)
            }
            return 2.0 * kotlin.math.sqrt(re * re + im * im) / len
        }

        val magPlus5 = magAt(1005.0)
        val magOrig = magAt(1000.0)
        val magMinus5 = magAt(995.0)

        // Flat unity gain (~0.5 amplitude) shifted upward to 1005 Hz with > 30 dB rejection of 1000 Hz & 995 Hz
        assertEquals(0.5, magPlus5, 0.02)
        assertTrue("Expected > 30 dB carrier suppression (plus5=$magPlus5, orig=$magOrig)", magPlus5 > magOrig * 30.0)
        assertTrue("Expected > 30 dB image sideband rejection (plus5=$magPlus5, minus5=$magMinus5)", magPlus5 > magMinus5 * 30.0)
    }

    @Test
    fun vocalProcessorExpanderSuppressesQuietLeakageBelowThreshold() {
        val processor = WirelessMicVocalProcessor(48_000)
        processor.configure(WirelessMicKtvEffect.OFF, 0f)
        processor.configureAntiHowling(feedbackGuardEnabled = false, frequencyShiftEnabled = false)

        val frameSamples = 480
        val monoIn = FloatArray(frameSamples)
        val stereoOut = ShortArray(frameSamples * 2)

        // Very quiet speaker bleed (-48 dBFS, amplitude 0.004) should NOT receive +10 dB boost
        var bleedSumSq = 0.0
        repeat(40) { block ->
            for (i in 0 until frameSamples) {
                val idx = block * frameSamples + i
                monoIn[i] = 0.004f * kotlin.math.sin(2.0 * Math.PI * 1000.0 * idx / 48_000.0).toFloat()
            }
            processor.processMonoToStereoPcm(monoIn, frameSamples, masterVolume = 1.0f, stereoOutShort = stereoOut)
            if (block >= 20) {
                for (i in 0 until frameSamples) {
                    val v = stereoOut[i * 2] / 32768.0
                    bleedSumSq += v * v
                }
            }
        }
        val outRms = kotlin.math.sqrt(bleedSumSq / (20 * frameSamples))
        val inRms = 0.004 / kotlin.math.sqrt(2.0)
        val gainDb = 20.0 * kotlin.math.log10(outRms / inRms)
        assertTrue("Expected quiet bleed below -34 dBFS to stay attenuated (< 0 dB gain), got $gainDb dB", gainDb < 0.0)
    }

    @Test
    fun vocalPresetsShapeFrequencyResponseDistinctly() {
        val sr = 48_000
        val frameSamples = 480
        val monoIn = FloatArray(frameSamples)
        val stereoOut = ShortArray(frameSamples * 2)

        fun measureGainDb(preset: WirelessMicVocalPreset, freqHz: Double, amp: Float = 0.035f): Double {
            val processor = WirelessMicVocalProcessor(sr)
            processor.configure(WirelessMicKtvEffect.OFF, 0f, preset)
            processor.configureAntiHowling(feedbackGuardEnabled = false, frequencyShiftEnabled = false)
            var sumSq = 0.0
            repeat(30) { block ->
                for (i in 0 until frameSamples) {
                    val idx = block * frameSamples + i
                    monoIn[i] = (amp * kotlin.math.sin(2.0 * Math.PI * freqHz * idx / sr)).toFloat()
                }
                processor.processMonoToStereoPcm(monoIn, frameSamples, masterVolume = 1.0f, stereoOutShort = stereoOut)
                if (block >= 15) {
                    for (i in 0 until frameSamples) {
                        val v = stereoOut[i * 2] / 32768.0
                        sumSq += v * v
                    }
                }
            }
            val outRms = kotlin.math.sqrt(sumSq / (15 * frameSamples))
            val inRms = amp / kotlin.math.sqrt(2.0)
            return 20.0 * kotlin.math.log10(outRms / inRms)
        }

        val warmLow = measureGainDb(WirelessMicVocalPreset.WARM_MAGNETIC, 160.0)
        val brightLow = measureGainDb(WirelessMicVocalPreset.BRIGHT_CLEAR, 160.0)
        assertTrue("Expected WARM_MAGNETIC to have richer 160 Hz body than BRIGHT_CLEAR ($warmLow vs $brightLow dB)", warmLow > brightLow + 2.5)

        val warmHigh = measureGainDb(WirelessMicVocalPreset.WARM_MAGNETIC, 7200.0)
        val brightHigh = measureGainDb(WirelessMicVocalPreset.BRIGHT_CLEAR, 7200.0)
        assertTrue("Expected BRIGHT_CLEAR to have brighter 7.2 kHz air than WARM_MAGNETIC ($brightHigh vs $warmHigh dB)", brightHigh > warmHigh + 3.0)

        val studioBody = measureGainDb(WirelessMicVocalPreset.STUDIO, 185.0)
        val studioMud = measureGainDb(WirelessMicVocalPreset.STUDIO, 420.0)
        val studioPresence = measureGainDb(WirelessMicVocalPreset.STUDIO, 2800.0)
        assertTrue("Expected STUDIO to boost 185 Hz body over 420 Hz mud ($studioBody vs $studioMud dB)", studioBody > studioMud + 3.0)
        assertTrue("Expected STUDIO to boost 2.8 kHz presence over 420 Hz mud ($studioPresence vs $studioMud dB)", studioPresence > studioMud + 3.0)

        val naturalMud = measureGainDb(WirelessMicVocalPreset.NATURAL, 380.0)
        val brightMud = measureGainDb(WirelessMicVocalPreset.BRIGHT_CLEAR, 380.0)
        assertTrue("Expected BRIGHT_CLEAR to cut 380 Hz cabin mud relative to NATURAL ($brightMud vs $naturalMud dB)", brightMud < naturalMud - 2.0)
    }

    @Test
    fun vocalProcessorDeEsserTamesLoudSibilanceAndWarmthAddsEvenHarmonicWithoutDc() {
        val sr = 48_000
        val frameSamples = 480
        val monoIn = FloatArray(frameSamples)
        val stereoOut = ShortArray(frameSamples * 2)

        // 1. De-esser compresses strong 6.5 kHz sibilance much harder than mid-band singing of equal amplitude.
        fun measureGainDb(freqHz: Double, amp: Float): Double {
            val processor = WirelessMicVocalProcessor(sr)
            processor.configure(WirelessMicKtvEffect.OFF, 0f, WirelessMicVocalPreset.BRIGHT_CLEAR)
            processor.configureAntiHowling(feedbackGuardEnabled = false, frequencyShiftEnabled = false)
            var sumSq = 0.0
            repeat(25) { block ->
                for (i in 0 until frameSamples) {
                    val idx = block * frameSamples + i
                    monoIn[i] = (amp * kotlin.math.sin(2.0 * Math.PI * freqHz * idx / sr)).toFloat()
                }
                processor.processMonoToStereoPcm(monoIn, frameSamples, masterVolume = 1.0f, stereoOutShort = stereoOut)
                if (block >= 12) {
                    for (i in 0 until frameSamples) {
                        val v = stereoOut[i * 2] / 32768.0
                        sumSq += v * v
                    }
                }
            }
            val outRms = kotlin.math.sqrt(sumSq / (13 * frameSamples))
            val inRms = amp / kotlin.math.sqrt(2.0)
            return 20.0 * kotlin.math.log10(outRms / inRms)
        }

        val softSibGain = measureGainDb(6500.0, 0.025f)
        val loudSibGain = measureGainDb(6500.0, 0.14f)
        assertTrue(
            "Expected BRIGHT_CLEAR de-esser + compressor to attenuate loud 6.5 kHz sibilance strongly ($loudSibGain vs $softSibGain dB)",
            loudSibGain < softSibGain - 4.0,
        )

        // 2. Warm harmonic exciter generates musical 2nd harmonic (600 Hz from 300 Hz) with negligible DC offset.
        fun analyze300Hz(preset: WirelessMicVocalPreset): Triple<Double, Double, Double> {
            val processor = WirelessMicVocalProcessor(sr)
            processor.configure(WirelessMicKtvEffect.OFF, 0f, preset)
            processor.configureAntiHowling(feedbackGuardEnabled = false, frequencyShiftEnabled = false)
            val totalBlocks = 40
            val captured = DoubleArray(20 * frameSamples)
            var writePos = 0
            for (block in 0 until totalBlocks) {
                for (i in 0 until frameSamples) {
                    val idx = block * frameSamples + i
                    monoIn[i] = (0.10f * kotlin.math.sin(2.0 * Math.PI * 300.0 * idx / sr)).toFloat()
                }
                processor.processMonoToStereoPcm(monoIn, frameSamples, masterVolume = 1.0f, stereoOutShort = stereoOut)
                if (block >= 20) {
                    for (i in 0 until frameSamples) {
                        captured[writePos++] = stereoOut[i * 2] / 32768.0
                    }
                }
            }
            val meanDc = captured.average()
            fun magAt(freqHz: Double): Double {
                var re = 0.0
                var im = 0.0
                for (i in captured.indices) {
                    val angle = 2.0 * Math.PI * freqHz * i / sr
                    re += captured[i] * kotlin.math.cos(angle)
                    im -= captured[i] * kotlin.math.sin(angle)
                }
                return 2.0 * kotlin.math.sqrt(re * re + im * im) / captured.size
            }
            return Triple(magAt(300.0), magAt(600.0), abs(meanDc))
        }

        val (natF1, natF2, _) = analyze300Hz(WirelessMicVocalPreset.NATURAL)
        val (warmF1, warmF2, warmDc) = analyze300Hz(WirelessMicVocalPreset.WARM_MAGNETIC)
        val natRatio = natF2 / natF1
        val warmRatio = warmF2 / warmF1
        assertTrue(
            "Expected WARM_MAGNETIC to add musical 2nd harmonic warmth (warmRatio=$warmRatio, natRatio=$natRatio)",
            warmRatio > natRatio * 4.0 && warmRatio > 0.005,
        )
        assertTrue("Expected DC blocker to eliminate warmth DC offset, got $warmDc", warmDc < 0.005)
    }

    @Test
    fun controllerUpdatesVocalPresetInHostState() {
        try {
            WirelessMicController.publishHostState { WirelessMicHostState() }
            assertEquals(WirelessMicVocalPreset.STUDIO, WirelessMicController.hostState.value.vocalPreset)
            WirelessMicController.setHostVocalPreset(WirelessMicVocalPreset.WARM_MAGNETIC)
            assertEquals(WirelessMicVocalPreset.WARM_MAGNETIC, WirelessMicController.hostState.value.vocalPreset)
            WirelessMicController.setHostVocalPreset(WirelessMicVocalPreset.BRIGHT_CLEAR)
            assertEquals(WirelessMicVocalPreset.BRIGHT_CLEAR, WirelessMicController.hostState.value.vocalPreset)
        } finally {
            WirelessMicController.publishHostState { WirelessMicHostState() }
        }
    }

    @Test
    fun vocalProcessorClearsStaleEchoAndReverbBuffersAcrossModeSwitches() {
        val sr = 48_000
        val frameSamples = 480
        val monoIn = FloatArray(frameSamples)
        val stereoOut = ShortArray(frameSamples * 2)
        val processor = WirelessMicVocalProcessor(sr)
        processor.configureAntiHowling(feedbackGuardEnabled = false, frequencyShiftEnabled = false)

        // 1. Charge CLASSIC_ECHO delay lines with a strong vocal burst.
        processor.configure(WirelessMicKtvEffect.CLASSIC_ECHO, 1.0f, WirelessMicVocalPreset.STUDIO)
        repeat(8) { block ->
            for (i in 0 until frameSamples) {
                val idx = block * frameSamples + i
                monoIn[i] = 0.25f * kotlin.math.sin(2.0 * Math.PI * 880.0 * idx / sr).toFloat()
            }
            processor.processMonoToStereoPcm(monoIn, frameSamples, masterVolume = 1.0f, stereoOutShort = stereoOut)
        }

        // 2. Switch to STUDIO (zero echo) and feed silence until echo wet ramps to zero and echo buffers clear.
        processor.configure(WirelessMicKtvEffect.STUDIO, 1.0f, WirelessMicVocalPreset.STUDIO)
        monoIn.fill(0f)
        repeat(40) {
            processor.processMonoToStereoPcm(monoIn, frameSamples, masterVolume = 1.0f, stereoOutShort = stereoOut)
        }

        // 3. Switch to OFF and let reverb wet ramp down so reverb buffers also clear.
        processor.configure(WirelessMicKtvEffect.OFF, 1.0f, WirelessMicVocalPreset.STUDIO)
        repeat(25) {
            processor.processMonoToStereoPcm(monoIn, frameSamples, masterVolume = 1.0f, stereoOutShort = stereoOut)
        }

        // 4. Re-enable CLASSIC_ECHO while feeding silence: there must be NO stale ghost echo or reverb burst!
        processor.configure(WirelessMicKtvEffect.CLASSIC_ECHO, 1.0f, WirelessMicVocalPreset.STUDIO)
        var ghostPeak = 0
        repeat(30) {
            processor.processMonoToStereoPcm(monoIn, frameSamples, masterVolume = 1.0f, stereoOutShort = stereoOut)
            for (s in stereoOut) {
                val a = abs(s.toInt())
                if (a > ghostPeak) ghostPeak = a
            }
        }
        assertTrue("Expected zero stale ghost echo/reverb after switching modes, got peak=$ghostPeak", ghostPeak < 10)
    }

    @Test
    fun vocalProcessorHandlesLowSampleRatesSafely() {
        for (sr in listOf(8_000, 16_000)) {
            val frameSamples = sr / 100 // 10 ms
            val monoIn = FloatArray(frameSamples)
            val stereoOut = ShortArray(frameSamples * 2)
            val processor = WirelessMicVocalProcessor(sr)
            processor.configureAntiHowling(feedbackGuardEnabled = false, frequencyShiftEnabled = false)
            for (preset in WirelessMicVocalPreset.entries) {
                processor.configure(WirelessMicKtvEffect.STUDIO, 0.5f, preset)
                var peak = 0
                repeat(15) { block ->
                    for (i in 0 until frameSamples) {
                        val idx = block * frameSamples + i
                        monoIn[i] = 0.08f * kotlin.math.sin(2.0 * Math.PI * 500.0 * idx / sr).toFloat()
                    }
                    processor.processMonoToStereoPcm(monoIn, frameSamples, masterVolume = 1.0f, stereoOutShort = stereoOut)
                    for (s in stereoOut) {
                        val a = abs(s.toInt())
                        if (a > peak) peak = a
                    }
                }
                assertTrue("Expected audible clean output at $sr Hz for $preset, peak=$peak", peak in 1000..32767)
            }
        }
    }
}
