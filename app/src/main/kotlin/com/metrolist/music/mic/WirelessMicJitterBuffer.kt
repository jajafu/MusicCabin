/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 *
 * Full-featured adaptive jitter buffer for wireless microphone audio streams,
 * ported from KeyUp's `crates/kara-audio/src/external.rs` (MIT OR Apache-2.0,
 * owenliu0924/KeyUp):
 * - 8-second sliding lateness window with Top-2 outlier rejection
 * - Minimal target floor (margin + lateness + frame period)
 * - 2nd-order PLL continuous micro-speed trim (±0.3%) + 16-tap windowed-sinc resampler
 * - Silence & pitch-synchronous WSOLA splice (> 4 ms error) with 128-sample crossfade
 * - Periodic pitch-matched waveform packet loss concealment (PLC)
 */

package com.metrolist.music.mic

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

internal data class JitterBufferStats(
    val latencyMs: Float,
    val jitterMs: Float,
    val concealedMs: Double,
    val latePackets: Long,
    val driftPpm: Float = 0f,
    val targetDelayMs: Float = 0f,
)

/**
 * Thread-safe adaptive jitter buffer for a single wireless microphone stream.
 *
 * The network thread calls [push] as UDP packets arrive (potentially out of order or delayed).
 * The mixer thread calls [read] at a steady frame cadence (typically 5 ms) to pull mono float
 * samples resampled to [outputSampleRate].
 */
internal class WirelessMicJitterBuffer(
    private val outputSampleRate: Int = WirelessMicConstants.TARGET_SAMPLE_RATE,
    private val minDelayMs: Double = DEFAULT_MIN_DELAY_MS,
    private val maxDelayMs: Double = WirelessMicConstants.MAX_JITTER_MS,
) {
    private data class Slot(val slotId: Long, var earliestMs: Double, var latestMs: Double)

    private val lock = Any()

    // Source-rate ring buffer (32,768 samples ≈ 682 ms at 48 kHz) with exact sample-index tags.
    private val raw = FloatArray(RAW)
    private val tag = LongArray(RAW) { TAG_EMPTY }

    // Recent played-out history at sender rate for pitch-matched PLC.
    private val hist = FloatArray(HIST)
    private var histAt: Int = 0

    // Pitch-matched PLC waveform buffer.
    private val coverPeriod = FloatArray(MAX_COVER_PERIOD)
    private var coverLen: Int = 0
    private var coverAt: Int = 0
    private var coverAge: Int = 0
    private var coverFadeFrom: Int = 0
    private var coverFadeTo: Int = 1
    private var coverStep: Float = 0f
    private var covering: Boolean = false
    private var held: Int = 0

    // Crossfade tail for smooth jump / splice / PLC recovery.
    private val tail = FloatArray(FADE)
    private var tailAt: Int = FADE

    // Windowed-sinc polyphase resampler delay line (doubled for branchless inner loop).
    private val line = FloatArray(TAPS * 2)
    private var lineAt: Int = 0
    private var frac: Double = 0.0

    // Stream & timing state.
    private var streamId: Int = 0
    private var sourceSampleRate: Int = outputSampleRate
    private var highestWritten: Long = 0L
    private var running: Boolean = false
    private var readPos: Long = 0L
    private var lastOutSample: Float = 0f
    private var speed: Double = 1.0
    private var trim: Double = 0.0
    private var errMs: Double = 0.0
    private var sinceSpliceSec: Double = 0.0

    // Synthetic clock fallback when callers do not pass a host wall-clock timestamp (e.g. unit tests).
    private var syntheticNowMs: Double = Double.NaN

    // Sliding 8 s lateness tracker (80 slots of 100 ms each), matching KeyUp external.rs.
    private val slots = ArrayDeque<Slot>()
    private var fastestRelMs: Double = Double.NaN
    private var currentLatenessMs: Double = 0.0
    private var captureOriginMs: Double = Double.NaN
    private var lastArrivalMs: Double = Double.NaN

    private var concealedSamples: Long = 0L
    private var latePacketCount: Long = 0L
    private var estimatedLatencyMs: Float = minDelayMs.toFloat()
    private var lastTargetDelayMs: Float = minDelayMs.toFloat()

    // Smooth noise gate envelope for the mixer thread.
    private val gateAttackCoeff = exp(-1.0 / (outputSampleRate * 0.005)).toFloat()
    private val gateReleaseCoeff = exp(-1.0 / (outputSampleRate * 0.140)).toFloat()
    private val gateGainAttack = exp(-1.0 / (outputSampleRate * 0.006)).toFloat()
    private val gateGainRelease = exp(-1.0 / (outputSampleRate * 0.160)).toFloat()
    private var gateEnvelope: Float = 0f
    private var gateGain: Float = 1f

    fun push(
        samples: ShortArray,
        sampleCount: Int,
        sampleRate: Int,
        sampleIndex: Long,
        captureAtHostMs: Double,
        arrivalHostMs: Double,
    ) {
        if (sampleCount <= 0 || sampleRate !in WirelessMicConstants.MIN_SAMPLE_RATE..WirelessMicConstants.MAX_SAMPLE_RATE) {
            return
        }
        synchronized(lock) {
            val rateL = sampleRate.toLong()
            val farJump = streamId != 0 &&
                (sampleIndex > highestWritten + rateL || sampleIndex + rateL / 2 < highestWritten)
            val isAncientOutOfOrder = running &&
                sampleRate == sourceSampleRate &&
                sampleIndex + sampleCount <= readPos &&
                sampleIndex + rateL / 2 < highestWritten

            if (isAncientOutOfOrder) {
                latePacketCount++
                return
            }

            if (streamId == 0 || sampleRate != sourceSampleRate || farJump) {
                resetStreamLocked(sampleRate, sampleIndex, arrivalHostMs)
            }

            lastArrivalMs = arrivalHostMs
            if (!syntheticNowMs.isFinite()) {
                syntheticNowMs = arrivalHostMs
            }

            val originMs = sampleIndex.toDouble() * 1000.0 / sampleRate.toDouble()
            val relMs = arrivalHostMs - originMs
            updateJitterWindowLocked(arrivalHostMs, relMs)

            if (captureAtHostMs.isFinite()) {
                // Clamp against bogus/drifted clocks so latency estimates stay realistic.
                val clampedOrigin = captureAtHostMs.coerceIn(arrivalHostMs - 1000.0, arrivalHostMs) - originMs
                captureOriginMs = if (!captureOriginMs.isFinite()) {
                    clampedOrigin
                } else {
                    captureOriginMs + (clampedOrigin - captureOriginMs) * 0.03
                }
            }

            val endIndex = sampleIndex + sampleCount
            val isNewLivePacket = endIndex > highestWritten
            if (running) {
                if (endIndex <= readPos && !isNewLivePacket) {
                    latePacketCount++
                    return
                }
                if (endIndex > readPos + RAW / 2) {
                    return
                }
            }

            for (k in 0 until sampleCount) {
                val idx = sampleIndex + k
                if (!running || idx >= readPos || isNewLivePacket) {
                    val slotIdx = (idx and RAW_MASK_LONG).toInt()
                    val v = samples[k] / 32768f
                    raw[slotIdx] = v.coerceIn(-4f, 4f)
                    tag[slotIdx] = idx
                }
            }
            if (endIndex > highestWritten) {
                highestWritten = endIndex
            }

            if (!running) {
                val packetDurationMs = sampleCount * 1000.0 / sampleRate.toDouble()
                val captureDelay = if (captureOriginMs.isFinite()) {
                    (arrivalHostMs - (captureOriginMs + originMs) - packetDurationMs).coerceIn(0.0, 400.0)
                } else {
                    0.0
                }
                val baseWant = if (minDelayMs > 0.0) {
                    minDelayMs
                } else {
                    MARGIN_MS + packetDurationMs + (TAPS / 2 + 1) * 1000.0 / sampleRate.toDouble()
                }
                val initialWant = (baseWant + currentLatenessMs).coerceAtMost(maxDelayMs + packetDurationMs)
                lastTargetDelayMs = initialWant.toFloat()
                estimatedLatencyMs = (captureDelay + initialWant + packetDurationMs).toFloat().coerceIn(0f, 1000f)
            }
        }
    }

    /**
     * Pulls [count] mono float samples at [outputSampleRate] into [out].
     *
     * Pass [nowHostMs] from the host monotonic clock in production; leave as [Double.NaN]
     * in deterministic unit tests to advance an internal synthetic clock by `count / outputSampleRate`.
     *
     * Returns true if any non-concealed live audio sample was played.
     */
    fun read(
        out: FloatArray,
        count: Int,
        noiseGateEnabled: Boolean = false,
        gateThresholdDb: Float = -42f,
        nowHostMs: Double = Double.NaN,
    ): Boolean {
        var hadRealAudio = false
        synchronized(lock) {
            if (streamId == 0 || !fastestRelMs.isFinite()) {
                out.fill(0f, 0, count)
                return false
            }

            val dtSec = count.toDouble() / outputSampleRate.toDouble()
            val dtMs = dtSec * 1000.0
            val nowMs = if (nowHostMs.isFinite()) {
                nowHostMs
            } else {
                val cur = if (syntheticNowMs.isFinite()) syntheticNowMs else lastArrivalMs
                syntheticNowMs = cur + dtMs
                cur
            }

            if (!lastArrivalMs.isFinite() || nowMs - lastArrivalMs > STALL_MS) {
                stopPlayingLocked()
                glideToSilenceLocked(out, count)
                applyGateAfterRead(out, count, hadRealAudio = false, noiseGateEnabled, gateThresholdDb)
                return false
            }

            val samplePeriodMs = 1000.0 / sourceSampleRate.toDouble()
            val interpDelayMs = (TAPS / 2 + 1) * samplePeriodMs
            val baseWantMs = if (minDelayMs > 0.0) {
                minDelayMs + interpDelayMs
            } else {
                MARGIN_MS + dtMs + interpDelayMs
            }
            val wantMs = (baseWantMs + currentLatenessMs).coerceAtMost(maxDelayMs + dtMs + interpDelayMs)
            lastTargetDelayMs = wantMs.toFloat()

            if (!running) {
                val waitAtZero = nowMs - fastestRelMs
                val startFloat = (waitAtZero - (wantMs - interpDelayMs)) / samplePeriodMs
                val startIdx = startFloat.toLong()
                // Start as soon as the target read position (plus crossfade lookahead when available) is present.
                val canStart = startFloat >= 0.0 &&
                    has(startIdx) &&
                    (has(startIdx + FADE) || highestWritten - startIdx >= min(FADE, count))
                if (!canStart) {
                    glideToSilenceLocked(out, count)
                    applyGateAfterRead(out, count, hadRealAudio = false, noiseGateEnabled, gateThresholdDb)
                    return false
                }
                readPos = startIdx
                running = true
                covering = false
                held = 0
                frac = 0.0
                errMs = 0.0
                sinceSpliceSec = 0.0
                speed = 1.0
                line.fill(0f)
                lineAt = 0
                // Smooth 128-sample fade-in from silence.
                tail.fill(0f)
                tailAt = 0
            }

            // If readPos overtook live packets during a capture/network stall and new packets have resumed,
            // smoothly crossfade back to the adaptive target position instead of staying stuck ahead.
            if (covering && readPos >= highestWritten && nowMs - lastArrivalMs < 150.0) {
                val targetPos = max(0L, ((nowMs - fastestRelMs - wantMs) / samplePeriodMs).toLong())
                if (has(targetPos) && has(targetPos + FADE - 1)) {
                    covering = false
                    for (k in 0 until FADE) {
                        tail[k] = coveredSampleLocked()
                    }
                    readPos = targetPos
                    tailAt = 0
                    errMs = 0.0
                    sinceSpliceSec = 0.0
                }
            }

            val pos = positionLocked()
            val waitPosMs = nowMs - fastestRelMs - pos * samplePeriodMs
            val eMs = waitPosMs - wantMs
            sinceSpliceSec += dtSec
            errMs += (eMs - errMs) * min(dtSec / 0.25, 1.0)

            if (abs(eMs) > LARGE_ERROR_MS && !covering) {
                // Too far off for gentle trim or single-period splice: crossfade-jump directly.
                val target = max(0L, (readPos + (eMs / samplePeriodMs).toLong()))
                if (hasAll(readPos, FADE) && hasAll(target, FADE)) {
                    jumpLocked(target)
                } else if (eMs < -LARGE_ERROR_MS && has(highestWritten - 1)) {
                    // Severe stall/underrun where readPos fell far ahead of live stream: re-anchor cleanly.
                    val reanchor = max(0L, highestWritten - ((wantMs / samplePeriodMs).toLong()).coerceAtLeast(1L))
                    if (has(reanchor)) {
                        jumpLocked(reanchor)
                    }
                }
            } else if (sinceSpliceSec > 0.06 && abs(errMs) > SPLICE_ERROR_MS && eMs * errMs > 0.0 && !covering) {
                spliceLocked(eMs / samplePeriodMs)
            }

            if (abs(errMs) < PLL_WINDOW_MS) {
                // Smooth 2nd-order PLL matching KeyUp (BW = 0.15 rad/s, ±0.3% max trim).
                val s = errMs / 1000.0
                trim = (trim + PLL_BW * PLL_BW * s * dtSec).coerceIn(-MAX_TRIM, MAX_TRIM)
                speed = (1.0 + trim + 2.0 * PLL_BW * s).coerceIn(1.0 - MAX_TRIM, 1.0 + MAX_TRIM)
            }

            val captureRef = if (captureOriginMs.isFinite()) captureOriginMs else fastestRelMs
            val latency = (nowMs - captureRef - positionLocked() * samplePeriodMs).coerceIn(0.0, 1000.0)
            estimatedLatencyMs = latency.toFloat()

            // Pull resampled output samples through 16-tap windowed-sinc interpolator.
            val step = (sourceSampleRate.toDouble() / outputSampleRate.toDouble()) * speed
            val kernel = sincKernel
            for (o in 0 until count) {
                frac += step
                while (frac >= 1.0) {
                    frac -= 1.0
                    val sample = nextSourceSampleLocked()
                    if (!covering) hadRealAudio = true
                    line[lineAt] = sample
                    line[lineAt + TAPS] = sample
                    lineAt++
                    if (lineAt >= TAPS) lineAt = 0
                }
                val p = frac * PHASES
                val k = p.toInt().coerceIn(0, PHASES - 1)
                val f = (p - k).toFloat()
                val ka = kernel[k]
                val kb = kernel[k + 1]
                var u = 0f
                var v = 0f
                val base = lineAt
                for (t in 0 until TAPS) {
                    val x = line[base + t]
                    u += x * ka[t]
                    v += x * kb[t]
                }
                out[o] = u + (v - u) * f
            }
            if (count > 0) {
                lastOutSample = out[count - 1]
            }
        }

        applyGateAfterRead(out, count, hadRealAudio, noiseGateEnabled, gateThresholdDb)
        return hadRealAudio
    }

    fun stats(): JitterBufferStats = synchronized(lock) {
        JitterBufferStats(
            latencyMs = estimatedLatencyMs,
            jitterMs = currentLatenessMs.toFloat(),
            concealedMs = concealedSamples * 1000.0 / sourceSampleRate.toDouble(),
            latePackets = latePacketCount,
            driftPpm = (trim * 1_000_000.0).toFloat(),
            targetDelayMs = lastTargetDelayMs,
        )
    }

    fun lastArrivalMs(): Double = synchronized(lock) {
        if (lastArrivalMs.isFinite()) lastArrivalMs else 0.0
    }

    private fun has(index: Long): Boolean =
        index >= 0L && tag[(index and RAW_MASK_LONG).toInt()] == index

    private fun hasAll(from: Long, len: Int): Boolean {
        if (from < 0L) return false
        for (i in 0 until len) {
            if (tag[((from + i) and RAW_MASK_LONG).toInt()] != from + i) return false
        }
        return true
    }

    private fun at(index: Long): Float = raw[(index and RAW_MASK_LONG).toInt()]

    private fun positionLocked(): Double = readPos.toDouble() - (TAPS / 2 + 1) + frac

    private fun stopPlayingLocked() {
        running = false
        covering = false
        held = 0
    }

    private fun glideToSilenceLocked(out: FloatArray, count: Int) {
        if (lastOutSample == 0f) {
            out.fill(0f, 0, count)
            return
        }
        val inv = 1f / count.coerceAtLeast(1)
        for (i in 0 until count) {
            out[i] = lastOutSample * (1f - (i + 1) * inv)
        }
        lastOutSample = 0f
    }

    /** Crossfade-jumps [readPos] to [to] without clicking. */
    private fun jumpLocked(to: Long) {
        for (k in 0 until FADE) {
            tail[k] = if (has(readPos + k)) at(readPos + k) else 0f
        }
        readPos = to
        tailAt = 0
        sinceSpliceSec = 0.0
        errMs = 0.0
    }

    /**
     * Shortens or lengthens buffer delay by one voice pitch cycle (or immediately during silence)
     * without changing pitch or introducing clicks. Ported from KeyUp `NetRx::splice`.
     */
    private fun spliceLocked(deltaSamples: Double) {
        val rate = sourceSampleRate.toDouble()
        val window = (rate * 0.008).toInt().coerceAtLeast(16)
        val most = min(abs(deltaSamples).toInt(), (rate / 70.0).toInt())
        val least = (rate / 500.0).toInt().coerceAtLeast(16)
        val r = readPos
        val ready = if (deltaSamples > 0.0) {
            hasAll(r, most + window)
        } else {
            r > most.toLong() && hasAll(r - most.toLong(), most + window)
        }
        if (most < least || !ready) return

        val sign = if (deltaSamples > 0.0) 1L else -1L
        val targetMost = r + sign * most
        val from = min(r, targetMost)
        var loud = 0f
        var i = 0
        val span = most + window
        while (i < span) {
            val a = abs(at(from + i))
            if (a > loud) loud = a
            i += 4
        }
        if (loud < 0.004f) {
            jumpLocked(targetMost)
            return
        }
        val match = bestLagRing(window, least, most, r, sign)
        if (match.similarity > 0.92f) {
            jumpLocked(r + sign * match.lag)
        } else {
            // Retry shortly rather than on every callback.
            sinceSpliceSec = 0.03
        }
    }

    private fun pastSample(back: Int): Float = hist[(histAt + HIST - 1 - back) and HIST_MASK]

    private fun startCoverLocked() {
        val rate = sourceSampleRate.toDouble()
        val window = (rate * 0.009).toInt().coerceAtLeast(16)
        val minLag = (rate / 500.0).toInt().coerceAtLeast(16)
        val maxLag = (rate / 70.0).toInt().coerceAtMost(MAX_COVER_PERIOD - 1)
        val match = bestLagHistory(window, minLag, maxLag)
        val len = match.lag.coerceIn(minLag, MAX_COVER_PERIOD)
        val blend = len / 4
        for (i in 0 until len) {
            var v = pastSample(len - 1 - i)
            if (i >= len - blend) {
                val w = (i - (len - blend) + 1).toFloat() / (blend + 1).toFloat()
                v += (pastSample(2 * len - 1 - i) - v) * w
            }
            coverPeriod[i] = v
        }
        val ms = rate / 1000.0
        // Vowels (periodic) sustain longer; consonants fade quickly to avoid buzzing.
        val fadeFromMs = if (match.similarity > 0.6f) 12.0 else 4.0
        val fadeToMs = if (match.similarity > 0.6f) 55.0 else 22.0
        coverLen = len
        coverAt = 0
        coverAge = 0
        coverFadeFrom = (fadeFromMs * ms).toInt()
        coverFadeTo = max(coverFadeFrom + 1, (fadeToMs * ms).toInt())
        coverStep = 2f * pastSample(0) - pastSample(1) - coverPeriod[0]
        covering = true
        held = 0
    }

    private fun coveredSampleLocked(): Float {
        val fadeDen = (coverFadeTo - coverFadeFrom).coerceAtLeast(1).toFloat()
        val progress = ((coverAge - coverFadeFrom).coerceAtLeast(0) / fadeDen).coerceAtMost(1f)
        val g = 1f - progress
        val v = (coverPeriod[coverAt] + coverStep) * g
        coverStep *= 0.93f
        coverAge++
        coverAt++
        if (coverAt >= coverLen) coverAt = 0
        return v
    }

    private fun nextSourceSampleLocked(): Float {
        val here = has(readPos)
        if (covering && here && has(readPos + FADE - 1)) {
            covering = false
            for (k in 0 until FADE) {
                tail[k] = coveredSampleLocked()
            }
            tailAt = 0
        } else if (!covering && !here) {
            startCoverLocked()
        }

        val y = if (covering) {
            concealedSamples++
            val late = highestWritten <= readPos
            val maxHoldSamples = (HOLD_MS * sourceSampleRate / 1000.0).toInt()
            if (late && held < maxHoldSamples) {
                held++
            } else {
                readPos++
            }
            coveredSampleLocked()
        } else {
            var sample = at(readPos)
            readPos++
            if (tailAt < FADE) {
                val w = (tailAt + 1).toFloat() / (FADE + 1).toFloat()
                sample = tail[tailAt] * (1f - w) + sample * w
                tailAt++
            }
            sample
        }

        hist[histAt] = y
        histAt = (histAt + 1) and HIST_MASK
        return y
    }

    private data class LagMatch(val lag: Int, val similarity: Float)

    private fun bestLagRing(window: Int, minLag: Int, maxLag: Int, basePos: Long, sign: Long): LagMatch {
        fun score(lag: Int, stride: Int): Float {
            var ab = 0f
            var aa = 1e-9f
            var bb = 1e-9f
            var i = 0
            val shifted = basePos + sign * lag
            while (i < window) {
                val x = at(basePos + i)
                val y = at(shifted + i)
                ab += x * y
                aa += x * x
                bb += y * y
                i += stride
            }
            return ab / sqrt(aa * bb)
        }
        var coarseBestLag = minLag
        var coarseBestScore = -1f
        var lag = minLag
        while (lag <= maxLag) {
            val s = score(lag, 4)
            // On equally high correlations (e.g. multiple pitch periods or flat signal), prefer the larger lag to converge faster.
            if (s > coarseBestScore || (s >= 0.98f && coarseBestScore >= 0.98f && lag > coarseBestLag)) {
                coarseBestScore = max(coarseBestScore, s)
                coarseBestLag = lag
            }
            lag += 4
        }
        val fineStart = max(minLag, coarseBestLag - 3)
        val fineEnd = min(maxLag, coarseBestLag + 3)
        var bestLag = fineStart
        var bestScore = -1f
        for (l in fineStart..fineEnd) {
            val s = score(l, 1)
            if (s > bestScore) {
                bestScore = s
                bestLag = l
            }
        }
        return LagMatch(bestLag, bestScore)
    }

    private fun bestLagHistory(window: Int, minLag: Int, maxLag: Int): LagMatch {
        fun score(lag: Int, stride: Int): Float {
            var ab = 0f
            var aa = 1e-9f
            var bb = 1e-9f
            var i = 0
            while (i < window) {
                val x = pastSample(i)
                val y = pastSample(i + lag)
                ab += x * y
                aa += x * x
                bb += y * y
                i += stride
            }
            return ab / sqrt(aa * bb)
        }
        var coarseBestLag = minLag
        var coarseBestScore = -1f
        var lag = minLag
        while (lag <= maxLag) {
            val s = score(lag, 4)
            // On equally high correlations (e.g. multiple pitch periods or flat signal), prefer the larger lag to converge faster.
            if (s > coarseBestScore || (s >= 0.98f && coarseBestScore >= 0.98f && lag > coarseBestLag)) {
                coarseBestScore = max(coarseBestScore, s)
                coarseBestLag = lag
            }
            lag += 4
        }
        val fineStart = max(minLag, coarseBestLag - 3)
        val fineEnd = min(maxLag, coarseBestLag + 3)
        var bestLag = fineStart
        var bestScore = -1f
        for (l in fineStart..fineEnd) {
            val s = score(l, 1)
            if (s > bestScore) {
                bestScore = s
                bestLag = l
            }
        }
        return LagMatch(bestLag, bestScore)
    }

    private fun updateJitterWindowLocked(arrivalMs: Double, relMs: Double) {
        val slotId = (arrivalMs / SLOT_MS).toLong()
        val last = slots.lastOrNull()
        if (last != null && last.slotId == slotId) {
            if (relMs < last.earliestMs) last.earliestMs = relMs
            if (relMs > last.latestMs) last.latestMs = relMs
        } else {
            slots.addLast(Slot(slotId, relMs, relMs))
        }
        while (slots.size > SLOTS || (slots.isNotEmpty() && slotId - slots.first().slotId >= SLOTS)) {
            slots.removeFirst()
        }
        var earliest = Double.POSITIVE_INFINITY
        for (slot in slots) {
            if (slot.earliestMs < earliest) earliest = slot.earliestMs
        }
        fastestRelMs = earliest

        // KeyUp Top-2 outlier rejection: ignore up to 2 rare spikes in an 8 s window (covered by PLC)
        // instead of inflating playback latency for everyone for 8 seconds.
        var w0 = 0.0
        var w1 = 0.0
        var w2 = 0.0
        for (slot in slots) {
            var v = slot.latestMs - earliest
            if (v > w0) {
                val tmp = w0; w0 = v; v = tmp
            }
            if (v > w1) {
                val tmp = w1; w1 = v; v = tmp
            }
            if (v > w2) {
                w2 = v
            }
        }
        val pick = when (min(slots.size / 40, 2)) {
            0 -> w0
            1 -> w1
            else -> w2
        }
        currentLatenessMs = pick.coerceIn(0.0, maxDelayMs)
    }

    private fun applyGateAfterRead(
        samples: FloatArray,
        count: Int,
        hadRealAudio: Boolean,
        noiseGateEnabled: Boolean,
        gateThresholdDb: Float,
    ) {
        if (!noiseGateEnabled) {
            gateGain = 1f
            gateEnvelope = 0f
        } else if (hadRealAudio) {
            applyNoiseGate(samples, count, gateThresholdDb)
        } else {
            // Preserve gate attenuation across brief concealment so road noise does not burst through.
            for (i in 0 until count) {
                samples[i] *= gateGain
            }
        }
    }

    private fun applyNoiseGate(samples: FloatArray, count: Int, thresholdDb: Float) {
        val threshold = 10.0.pow(thresholdDb / 20.0).toFloat()
        var env = gateEnvelope
        var gain = gateGain
        for (i in 0 until count) {
            val level = abs(samples[i])
            env = if (level > env) {
                gateAttackCoeff * env + (1f - gateAttackCoeff) * level
            } else {
                gateReleaseCoeff * env + (1f - gateReleaseCoeff) * level
            }
            val targetGain = if (env >= threshold) 1f else 0.10f
            gain = if (targetGain > gain) {
                gateGainAttack * gain + (1f - gateGainAttack) * targetGain
            } else {
                gateGainRelease * gain + (1f - gateGainRelease) * targetGain
            }
            samples[i] *= gain
        }
        gateEnvelope = env
        gateGain = gain
    }

    private fun resetStreamLocked(newRate: Int, initialIndex: Long, arrivalMs: Double) {
        streamId++
        sourceSampleRate = newRate
        highestWritten = initialIndex
        running = false
        readPos = initialIndex
        covering = false
        held = 0
        tailAt = FADE
        line.fill(0f)
        lineAt = 0
        frac = 0.0
        speed = 1.0
        trim = 0.0
        errMs = 0.0
        sinceSpliceSec = 0.0
        tag.fill(TAG_EMPTY)
        hist.fill(0f)
        histAt = 0
        slots.clear()
        fastestRelMs = Double.NaN
        currentLatenessMs = 0.0
        captureOriginMs = Double.NaN
        lastArrivalMs = arrivalMs
        syntheticNowMs = arrivalMs
    }

    companion object {
        /** Auto KeyUp mode (`0.0` => `MARGIN_MS + frameDuration + interpDelay ≈ 6.7 ms` at 5 ms frames). */
        const val DEFAULT_MIN_DELAY_MS: Double = 0.0

        private const val MARGIN_MS = 1.5

        private const val RAW = 32_768
        private const val RAW_MASK_LONG = (RAW - 1).toLong()
        private const val TAG_EMPTY = Long.MIN_VALUE

        private const val HIST = 2048
        private const val HIST_MASK = HIST - 1
        private const val MAX_COVER_PERIOD = 768 // > 48000 / 70 ≈ 686 samples

        private const val FADE = 128
        private const val TAPS = 16
        private const val PHASES = 128

        private const val SLOT_MS = 100.0
        private const val SLOTS = 80
        private const val STALL_MS = 500.0
        private const val HOLD_MS = 20.0
        private const val LARGE_ERROR_MS = 80.0
        private const val SPLICE_ERROR_MS = 4.0
        private const val PLL_WINDOW_MS = 6.0
        private const val PLL_BW = 0.15
        private const val MAX_TRIM = 0.003

        /** Shared precomputed 16-tap Hann-windowed sinc polyphase table (zero per-singer cost). */
        private val sincKernel: Array<FloatArray> by lazy {
            Array(PHASES + 1) { p ->
                val frac = p.toDouble() / PHASES.toDouble()
                val rawH = DoubleArray(TAPS)
                var sum = 0.0
                val half = TAPS / 2.0
                for (k in 0 until TAPS) {
                    val x = k.toDouble() - (half - 1.0) - frac
                    val wAngle = (x / half).coerceIn(-1.0, 1.0) * PI
                    val w = 0.5 * (1.0 + cos(wAngle))
                    val scaled = x * 0.96
                    val sinc = if (abs(scaled) < 1e-9) 1.0 else sin(PI * scaled) / (PI * scaled)
                    val v = w * sinc
                    rawH[k] = v
                    sum += v
                }
                val inv = if (abs(sum) > 1e-9) 1.0 / sum else 1.0
                FloatArray(TAPS) { k -> (rawH[k] * inv).toFloat() }
            }
        }
    }
}
