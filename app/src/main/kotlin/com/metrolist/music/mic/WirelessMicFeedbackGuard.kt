/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 *
 * Anti-howling feedback suppressor ported from KeyUp's `crates/kara-dsp/src/voice/feedback.rs`
 * (MIT OR Apache-2.0, owenliu0924/KeyUp).
 */

package com.metrolist.music.mic

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal data class FeedbackGuardState(
    val active: Boolean = false,
    val hz: Float = 0f,
    val notches: Int = 0,
    val gainDb: Float = 0f,
    val tried: Int = 0,
    val confirmed: Int = 0,
    val cuts: Int = 0,
)

/**
 * Zero-latency adaptive howling suppressor (pure Kotlin port of KeyUp's `FeedbackGuard`).
 *
 * Analyzes the pre-notch microphone signal every ~10.7 ms (4096-pt Hanning FFT at 48 kHz),
 * tracks 24 narrowband peaks, distinguishes feedback loops (steady straight-line growth +
 * clockwork phase stability) from sung voice notes (pitch wander / harmonic motion), probes
 * suspicious tones with a -12 dB narrow notch, confirms if the loop collapses (deepening to
 * -24 dB or applying a smooth broadband gain cut if overloaded), and withdraws immediately
 * on false-positive vocal notes.
 */
internal class WirelessMicFeedbackGuard(
    private val sampleRate: Float = WirelessMicConstants.TARGET_SAMPLE_RATE.toFloat(),
    private val asyncAnalysis: Boolean = false,
) {
    private enum class Stage { FREE, TRYING, HOLDING, LEAVING }

    private class Track {
        var len: Int = 0
        var lost: Int = 0
        var head: Int = 0
        val db = FloatArray(HISTORY)
        val phase = DoubleArray(HISTORY)
        var firstHz: Float = 0f
        var hz: Float = 0f
        var cleared: Boolean = false

        fun start(pHz: Float, pDb: Float) {
            len = 1
            lost = 0
            head = 0
            cleared = false
            firstHz = pHz
            hz = pHz
            db[0] = pDb
            phase[0] = 0.0
        }

        fun push(pHz: Float, pDb: Float, frameSec: Double) {
            val lastPhase = phase[head]
            head = (head + 1) % HISTORY
            db[head] = pDb
            phase[head] = lastPhase + (pHz - firstHz).toDouble() * frameSec
            hz = pHz
            len = min(len + 1, HISTORY)
            lost = 0
        }

        fun trend(w: Int, frameSec: Double, out: TrendOut): Boolean {
            if (len < w || lost > 0) return false
            val baseIdx = (head + HISTORY + 1 - w) % HISTORY
            val basePhase = phase[baseIdx]
            val mid = (w - 1) * 0.5
            var my = 0.0
            var mp = 0.0
            var cy = 0.0
            var cp = 0.0
            var xx = 0.0
            for (i in 0 until w) {
                val at = (head + HISTORY + 1 + i - w) % HISTORY
                val x = i - mid
                val y = db[at].toDouble()
                val p = phase[at] - basePhase
                my += y
                mp += p
                cy += x * y
                cp += x * p
                xx += x * x
            }
            my /= w
            mp /= w
            cy /= xx
            cp /= xx
            var ry = 0.0
            var rp = 0.0
            for (i in 0 until w) {
                val at = (head + HISTORY + 1 + i - w) % HISTORY
                val x = i - mid
                val dy = db[at].toDouble() - my - cy * x
                val dp = (phase[at] - basePhase) - mp - cp * x
                ry += dy * dy
                rp += dp * dp
            }
            out.rise = (cy * (w - 1)).toFloat()
            out.rough = sqrt(ry / w).toFloat()
            out.slip = sqrt(rp / w).toFloat()
            out.hz = firstHz + (cp / frameSec).toFloat()
            return true
        }
    }

    private class TrendOut {
        var rise: Float = 0f
        var rough: Float = 0f
        var slip: Float = 0f
        var hz: Float = 0f
    }

    private class PeakingBiquad {
        var b0 = 1f
        var b1 = 0f
        var b2 = 0f
        var a1 = 0f
        var a2 = 0f
        var z1 = 0f
        var z2 = 0f

        fun setPeaking(hz: Float, q: Float, gainDb: Float, sr: Float) {
            val clampedHz = hz.coerceIn(20f, sr * 0.45f)
            val clampedQ = q.coerceAtLeast(0.1f)
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * clampedHz / sr
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * clampedQ)

            val nb0 = 1.0 + alpha * a
            val nb1 = -2.0 * cosW0
            val nb2 = 1.0 - alpha * a
            val na0 = 1.0 + alpha / a
            val na1 = -2.0 * cosW0
            val na2 = 1.0 - alpha / a

            b0 = (nb0 / na0).toFloat()
            b1 = (nb1 / na0).toFloat()
            b2 = (nb2 / na0).toFloat()
            a1 = (na1 / na0).toFloat()
            a2 = (na2 / na0).toFloat()
        }

        fun tick(x: Float): Float {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }

        fun flushDenormals() {
            if (abs(z1) < 1e-15f) z1 = 0f
            if (abs(z2) < 1e-15f) z2 = 0f
        }

        fun reset() {
            z1 = 0f
            z2 = 0f
        }
    }

    private class Notch {
        var stage: Stage = Stage.FREE
        var hz: Float = 1000f
        @Volatile var depth: Float = 0f
        var want: Float = 0f
        var level: Int = 0
        var age: Int = 0
        var peak: Float = 0f
        var rest: Float = 0f
        var turned: Int = 0
        var slope: Float = 0f
        var strikes: Int = 0
        var generation: Int = 0
        val filter = PeakingBiquad()
    }

    private class PublishedTargets {
        val hz = FloatArray(NOTCHES) { 1000f }
        val want = FloatArray(NOTCHES)
        val leaving = BooleanArray(NOTCHES)
        val generation = IntArray(NOTCHES)
        var gainWantDb: Float = 0f
        var active: Boolean = false
        var lastHz: Float = 0f
        var tried: Int = 0
        var confirmed: Int = 0
        var cuts: Int = 0
    }

    /** Zero-allocation in-place Radix-2 FFT returning real/imag spectra for real input. */
    private class SimpleRealFft(val n: Int) {
        val bins: Int = n / 2 + 1
        private val bitRev = IntArray(n)
        private val cosTable = FloatArray(n / 2)
        private val sinTable = FloatArray(n / 2)

        init {
            require(n > 0 && (n and (n - 1)) == 0) { "FFT size must be power of two" }
            val bits = Integer.numberOfTrailingZeros(n)
            for (i in 0 until n) {
                var x = i
                var r = 0
                for (b in 0 until bits) {
                    r = (r shl 1) or (x and 1)
                    x = x ushr 1
                }
                bitRev[i] = r
            }
            for (i in 0 until n / 2) {
                val angle = -2.0 * PI * i / n
                cosTable[i] = cos(angle).toFloat()
                sinTable[i] = sin(angle).toFloat()
            }
        }

        fun forward(input: FloatArray, outRe: FloatArray, outIm: FloatArray) {
            for (i in 0 until n) {
                outRe[bitRev[i]] = input[i]
                outIm[i] = 0f
            }
            var size = 2
            while (size <= n) {
                val half = size ushr 1
                val step = n / size
                var i = 0
                while (i < n) {
                    var k = 0
                    for (j in i until i + half) {
                        val wr = cosTable[k]
                        val wi = sinTable[k]
                        val idx = j + half
                        val tr = wr * outRe[idx] - wi * outIm[idx]
                        val ti = wr * outIm[idx] + wi * outRe[idx]
                        outRe[idx] = outRe[j] - tr
                        outIm[idx] = outIm[j] - ti
                        outRe[j] += tr
                        outIm[j] += ti
                        k += step
                    }
                    i += size
                }
                size = size shl 1
            }
        }
    }

    private val fftSize: Int = nextPowerOfTwo((sampleRate * 0.0625f).toInt().coerceAtLeast(512))
    private val fft = SimpleRealFft(fftSize)
    private val hop: Int = fftSize / 8
    private val frameSec: Double = hop.toDouble() / sampleRate.toDouble()
    private val bins: Int = fft.bins

    private val window = FloatArray(fftSize) { i ->
        (0.5 - 0.5 * cos(2.0 * PI * (i + 0.5) / fftSize)).toFloat()
    }
    private val ring = FloatArray(fftSize)
    private val work = FloatArray(fftSize)

    // Ping-pong full-size complex FFT buffers (avoiding allocations per frame).
    private var specRe = FloatArray(fftSize)
    private var specIm = FloatArray(fftSize)
    private var lastRe = FloatArray(fftSize)
    private var lastIm = FloatArray(fftSize)
    private val power = FloatArray(bins)

    // Pre-allocated peak scratch arrays for follow().
    private val peakHz = FloatArray(TRACKS)
    private val peakDb = FloatArray(TRACKS)
    private val peakRank = FloatArray(TRACKS)
    private val peakUsed = BooleanArray(TRACKS)
    private val trendScratch = TrendOut()

    private val tracks = Array(TRACKS) { Track() }
    private val notches = Array(NOTCHES) { Notch() }

    // Lock-free double-buffered async FFT handoff (used when asyncAnalysis = true so the 5 ms
    // mixer thread never stalls on 4096-pt FFT and reads atomically published targets on ARM64).
    private val pendingSnapshot = FloatArray(fftSize)
    private val snapshotReady = AtomicBoolean(false)
    private val workerRunning = AtomicBoolean(false)
    private val targetBufA = PublishedTargets()
    private val targetBufB = PublishedTargets()
    @Volatile private var activeTargets: PublishedTargets = targetBufA
    private val appliedHz = FloatArray(NOTCHES) { 1000f }
    private val appliedGen = IntArray(NOTCHES)
    @Volatile private var analysisResetPending: Boolean = false
    @Volatile private var clearTracksPending: Boolean = false
    @Volatile private var closed: Boolean = false
    @Volatile private var analysisThread: Thread? = null

    private fun ensureAnalysisWorkerStarted() {
        if (closed || !workerRunning.compareAndSet(false, true)) return
        analysisThread = Thread({
            while (workerRunning.get()) {
                if (!snapshotReady.get()) {
                    LockSupport.parkNanos(20_000_000L)
                    continue
                }
                if (!workerRunning.get()) break
                if (analysisResetPending) {
                    analysisResetPending = false
                    clearTracksPending = false
                    resetAnalysisOnly()
                } else if (clearTracksPending) {
                    clearTracksPending = false
                    for (t in tracks) t.len = 0
                    foundFrame = -1
                }
                for (i in 0 until fftSize) {
                    work[i] = pendingSnapshot[i] * window[i]
                }
                // Release pendingSnapshot only AFTER copying into work so the mixer thread never overwrites mid-read.
                snapshotReady.set(false)
                lookPrepared()
                publishAnalysisTargets()
            }
        }, "WirelessMic-HowlFft").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
            start()
        }
    }

    fun close() {
        closed = true
        workerRunning.set(false)
        analysisThread?.let { LockSupport.unpark(it) }
        analysisThread = null
    }

    private fun publishAnalysisTargets() {
        val next = if (activeTargets === targetBufA) targetBufB else targetBufA
        for (k in 0 until NOTCHES) {
            val n = notches[k]
            next.hz[k] = n.hz
            next.want[k] = n.want
            next.leaving[k] = n.stage == Stage.LEAVING
            next.generation[k] = n.generation
        }
        next.gainWantDb = gainWantDb
        next.active = enabled && foundFrame >= 0 && (frame - foundFrame) < frames(5.0f)
        next.lastHz = lastHowlHz
        next.tried = triedCount
        next.confirmed = confirmedCount
        next.cuts = cutCount
        // Single volatile write establishes happens-before visibility for all fields on ARM64.
        activeTargets = next
    }

    private fun resetAnalysisOnly() {
        specRe.fill(0f)
        specIm.fill(0f)
        lastRe.fill(0f)
        lastIm.fill(0f)
        power.fill(0f)
        for (t in tracks) t.len = 0
        for (n in notches) {
            n.stage = Stage.FREE
            n.want = 0f
            n.level = 0
            n.age = 0
            n.strikes = 0
            n.generation++
        }
        frame = 0
        foundFrame = -1
        lastHowlHz = 0f
        recent.fill(0)
        gainWantDb = 0f
        gainFromFrame = 0
        triedCount = 0
        confirmedCount = 0
        cutCount = 0
        publishAnalysisTargets()
    }

    private var pos = 0
    private var since = 0
    private var frame = 0
    private var foundFrame: Int = -1
    private var lastHowlHz: Float = 0f
    private val recent = IntArray(3)
    private var gainDb: Float = 0f
    private var gainWantDb: Float = 0f
    private var gainFromFrame: Int = 0
    private var triedCount = 0
    private var confirmedCount = 0
    private var cutCount = 0

    @Volatile
    var enabled: Boolean = true
        set(value) {
            if (value && !field) {
                if (asyncAnalysis) {
                    clearTracksPending = true
                } else {
                    for (t in tracks) t.len = 0
                    foundFrame = -1
                }
            }
            field = value
        }

    fun reset() {
        ring.fill(0f)
        pos = 0
        since = 0
        gainDb = 0f
        for (k in 0 until NOTCHES) {
            notches[k].depth = 0f
            notches[k].filter.reset()
        }
        if (asyncAnalysis) {
            analysisResetPending = true
            clearTracksPending = false
            snapshotReady.set(false)
            return
        }
        specRe.fill(0f)
        specIm.fill(0f)
        lastRe.fill(0f)
        lastIm.fill(0f)
        power.fill(0f)
        for (t in tracks) t.len = 0
        for (n in notches) {
            n.stage = Stage.FREE
            n.want = 0f
            n.level = 0
            n.age = 0
            n.strikes = 0
        }
        frame = 0
        foundFrame = -1
        lastHowlHz = 0f
        recent.fill(0)
        gainWantDb = 0f
        gainFromFrame = 0
        triedCount = 0
        confirmedCount = 0
        cutCount = 0
    }

    fun state(): FeedbackGuardState {
        var activeNotches = 0
        for (n in notches) {
            if (n.depth < -1f) activeNotches++
        }
        if (asyncAnalysis) {
            val snap = activeTargets
            return FeedbackGuardState(
                active = enabled && !analysisResetPending && snap.active,
                hz = if (analysisResetPending) 0f else snap.lastHz,
                notches = activeNotches,
                gainDb = gainDb,
                tried = snap.tried,
                confirmed = snap.confirmed,
                cuts = snap.cuts,
            )
        }
        val active = enabled && foundFrame >= 0 && (frame - foundFrame) < frames(5.0f)
        return FeedbackGuardState(
            active = active,
            hz = lastHowlHz,
            notches = activeNotches,
            gainDb = gainDb,
            tried = triedCount,
            confirmed = confirmedCount,
            cuts = cutCount,
        )
    }

    private fun isIdle(): Boolean {
        if (enabled || gainDb != 0f) return false
        for (n in notches) {
            if (n.depth != 0f) return false
        }
        return true
    }

    /**
     * Filters [buf] (first [count] mono float samples) in place.
     * [count] should be <= [hop] (512 samples at 48 kHz; 10 ms = 480 samples fits cleanly).
     */
    fun process(buf: FloatArray, count: Int) {
        if (count <= 0 || isIdle()) return
        val on = enabled

        if (on) {
            for (i in 0 until count) {
                ring[pos] = buf[i]
                pos++
                if (pos == fftSize) pos = 0
                since++
                if (since == hop) {
                    since = 0
                    if (asyncAnalysis) {
                        submitAsyncSnapshot()
                    } else {
                        look()
                    }
                }
            }
        }

        val ms = count * 1000f / sampleRate
        val snap = if (asyncAnalysis) activeTargets else null
        if (snap != null) {
            val resetPending = analysisResetPending
            for (k in 0 until NOTCHES) {
                val n = notches[k]
                val targetGen = snap.generation[k]
                val targetHz = snap.hz[k]
                val want = if (on && !resetPending) snap.want[k] else 0f
                val leaving = snap.leaving[k]
                if (targetGen != appliedGen[k]) {
                    appliedGen[k] = targetGen
                    n.depth = 0f
                    n.filter.reset()
                }
                val hzChanged = want < 0f && abs(appliedHz[k] - targetHz) > 0.5f
                if (n.depth != want || hzChanged) {
                    val upRate = if (leaving && on) 0.001f else 0.5f
                    val delta = (want - n.depth).coerceIn(-2.0f * ms, upRate * ms)
                    n.depth += delta
                    if (abs(n.depth - want) < 1e-4f) n.depth = want
                    appliedHz[k] = targetHz
                    n.filter.setPeaking(targetHz, targetHz / notchWidth(targetHz), n.depth, sampleRate)
                }
                if (n.depth == 0f) {
                    n.filter.reset()
                    continue
                }
                for (i in 0 until count) {
                    buf[i] = n.filter.tick(buf[i])
                }
                n.filter.flushDenormals()
            }
        } else {
            for (n in notches) {
                val want = if (on) n.want else 0f
                if (n.depth != want) {
                    val upRate = if (n.stage == Stage.LEAVING && on) 0.001f else 0.5f
                    val delta = (want - n.depth).coerceIn(-2.0f * ms, upRate * ms)
                    n.depth += delta
                    if (abs(n.depth - want) < 1e-4f) n.depth = want
                    n.filter.setPeaking(n.hz, n.hz / notchWidth(n.hz), n.depth, sampleRate)
                }
                if (n.depth == 0f) {
                    n.filter.reset()
                    continue
                }
                for (i in 0 until count) {
                    buf[i] = n.filter.tick(buf[i])
                }
                n.filter.flushDenormals()
            }
        }

        val from = gainDb
        val wantGain = if (on) {
            if (snap != null) (if (analysisResetPending) 0f else snap.gainWantDb) else gainWantDb
        } else {
            0f
        }
        val upGainRate = if (on) 0.0005f else 0.1f
        gainDb += (wantGain - from).coerceIn(-0.06f * ms, upGainRate * ms)
        if (abs(gainDb - wantGain) < 1e-4f) gainDb = wantGain
        if (from != 0f || gainDb != 0f) {
            val a = dbToGain(from)
            val b = dbToGain(gainDb)
            val invCount = 1f / count
            for (i in 0 until count) {
                val g = a + (b - a) * (i + 1) * invCount
                buf[i] *= g
            }
        }
    }

    private fun submitAsyncSnapshot() {
        ensureAnalysisWorkerStarted()
        // Non-blocking handoff: if the worker is still finishing the previous FFT, skip this hop cleanly.
        if (snapshotReady.get()) return
        val firstPart = fftSize - pos
        ring.copyInto(pendingSnapshot, 0, pos, fftSize)
        if (pos > 0) {
            ring.copyInto(pendingSnapshot, firstPart, 0, pos)
        }
        snapshotReady.set(true)
        analysisThread?.let { LockSupport.unpark(it) }
    }

    private fun frames(seconds: Float): Int = (seconds.toDouble() / frameSec).toInt()

    private fun look() {
        for (i in 0 until fftSize) {
            work[i] = ring[(pos + i) % fftSize] * window[i]
        }
        lookPrepared()
    }

    private fun lookPrepared() {
        frame++
        val tmpRe = specRe
        val tmpIm = specIm
        specRe = lastRe
        specIm = lastIm
        lastRe = tmpRe
        lastIm = tmpIm

        fft.forward(work, specRe, specIm)

        val scale = 16f / (fftSize.toFloat() * fftSize.toFloat()) / 1.5f
        val lastBin = bins - 1
        for (k in 1 until lastBin) {
            val pPrev = specRe[k - 1] * specRe[k - 1] + specIm[k - 1] * specIm[k - 1]
            val pCur = specRe[k] * specRe[k] + specIm[k] * specIm[k]
            val pNext = specRe[k + 1] * specRe[k + 1] + specIm[k + 1] * specIm[k + 1]
            power[k] = scale * (pPrev + pCur + pNext)
        }
        power[0] = 0f
        power[lastBin] = 0f

        follow()
        judge()
        manage()
    }

    private fun follow() {
        val binHz = sampleRate / fftSize.toFloat()
        val from = max((90f / binHz).toInt(), 9)
        val to = min((min(16_000f, sampleRate * 0.42f) / binHz).toInt(), bins - 9)
        peakRank.fill(Float.NEGATIVE_INFINITY)
        var count = 0

        for (k in from until to) {
            val p = power[k]
            if (p < 1e-7f || p < power[k - 1] || p <= power[k + 1]) continue
            var around = 0f
            for (d in 4..7) {
                around += power[k - d] + power[k + d]
            }
            around *= 0.125f
            if (p < 10f * around) continue

            val ratio = max(k * binHz / 500f, 1f)
            val score = powerToDb(p) + 4f * (ln(ratio.toDouble()) / LN2).toFloat()
            if (count == TRACKS && score <= peakRank[TRACKS - 1]) continue

            var insertAt = min(count, TRACKS - 1)
            while (insertAt > 0 && peakRank[insertAt - 1] < score) {
                peakRank[insertAt] = peakRank[insertAt - 1]
                peakHz[insertAt] = peakHz[insertAt - 1]
                peakDb[insertAt] = peakDb[insertAt - 1]
                insertAt--
            }

            // Refine frequency from inter-frame phase increment (phase vocoder).
            var c = k
            var bestNorm = specRe[k] * specRe[k] + specIm[k] * specIm[k]
            val prevNorm = specRe[k - 1] * specRe[k - 1] + specIm[k - 1] * specIm[k - 1]
            if (prevNorm > bestNorm) {
                bestNorm = prevNorm
                c = k - 1
            }
            val nextNorm = specRe[k + 1] * specRe[k + 1] + specIm[k + 1] * specIm[k + 1]
            if (nextNorm > bestNorm) {
                c = k + 1
            }
            val turnRe = specRe[c] * lastRe[c] + specIm[c] * lastIm[c]
            val turnIm = specIm[c] * lastRe[c] - specRe[c] * lastIm[c]
            var d = (atan2(turnIm.toDouble(), turnRe.toDouble()) / (2.0 * PI) - (c % 8) / 8.0).toFloat()
            d -= kotlin.math.round(d)
            peakRank[insertAt] = score
            peakHz[insertAt] = (c + 8f * d) * binHz
            peakDb[insertAt] = powerToDb(p)
            if (count < TRACKS) count++
        }

        peakUsed.fill(false)
        for (t in tracks) {
            if (t.len == 0) continue
            var bestIdx = -1
            var bestDist = Float.POSITIVE_INFINITY
            for (i in 0 until count) {
                if (peakUsed[i]) continue
                val dist = abs(peakHz[i] - t.hz)
                if (dist < bestDist) {
                    bestDist = dist
                    bestIdx = i
                }
            }
            val limit = max(0.006f * t.hz, 5f)
            if (bestIdx >= 0 && bestDist < limit) {
                peakUsed[bestIdx] = true
                t.push(peakHz[bestIdx], peakDb[bestIdx], frameSec)
            } else if (t.lost < 2) {
                t.lost++
            } else {
                t.len = 0
            }
        }
        for (i in 0 until count) {
            if (peakUsed[i]) continue
            for (t in tracks) {
                if (t.len == 0) {
                    t.start(peakHz[i], peakDb[i])
                    break
                }
            }
        }
    }

    private fun hasHarmonic(hz: Float, levelDb: Float): Boolean {
        val binHz = sampleRate / fftSize.toFloat()
        fun isPresent(f: Float): Boolean {
            val reach = max((0.012f * f / binHz).toInt(), 1)
            val k = (f / binHz).roundToInt()
            if (k < 9 + reach || k + 9 + reach >= bins) return false
            var bestAt = k
            var bestP = 0f
            for (i in (k - reach)..(k + reach)) {
                if (power[i] > bestP) {
                    bestP = power[i]
                    bestAt = i
                }
            }
            return powerToDb(bestP) > levelDb - 40f && bestP > 10f * min(power[bestAt - 4], power[bestAt + 4])
        }
        if (isPresent(2f * hz) && isPresent(3f * hz)) return true
        for (h in 2..12) {
            val f0 = hz / h
            if (f0 in 75f..1100f && isPresent(hz - f0) && isPresent(hz + f0)) return true
        }
        return false
    }

    private fun isSung(hz: Float, levelDb: Float): Boolean {
        if (!hasHarmonic(hz, levelDb)) return false
        var topTrack: Track? = null
        for (t in tracks) {
            if (t.len == 0) continue
            val k = t.hz / hz
            if (k > 1.5f && abs(k - kotlin.math.round(k)) < 0.004f * k) {
                if (topTrack == null || t.hz > topTrack.hz) {
                    topTrack = t
                }
            }
        }
        if (topTrack != null && topTrack.trend(32, frameSec, trendScratch) && trendScratch.slip < 0.008f) {
            return false
        }
        return true
    }

    private fun judge() {
        for (t in tracks) {
            if (t.len < WINDOW_FRAMES[0] || t.cleared) continue
            var known = false
            for (n in notches) {
                if (n.strikes > 0 && abs(n.hz - t.hz) < 0.7f * notchWidth(n.hz)) {
                    known = true
                    break
                }
            }
            val level = t.db[t.head]
            var matchedWindow = -1
            val startIdx = if (known) 0 else 1
            for (wi in startIdx until WINDOW_FRAMES.size) {
                val w = WINDOW_FRAMES[wi]
                if (!t.trend(w, frameSec, trendScratch)) continue
                val minRise = WINDOW_RISE[wi]
                val maxRough = WINDOW_ROUGH[wi] * max(trendScratch.rise / 12f, 1f)
                val maxSlip = WINDOW_SLIP[wi]
                if (trendScratch.rise >= minRise && trendScratch.rough <= maxRough && trendScratch.slip <= maxSlip) {
                    matchedWindow = w
                    break
                }
            }
            if (matchedWindow < 0) {
                // Steady pure tone that hardly decays: sustained howl on the brink or saturated.
                if (level > -50f && t.trend(32, frameSec, trendScratch) &&
                    trendScratch.rise > -4f && trendScratch.rough < 0.6f && trendScratch.slip < 0.008f
                ) {
                    matchedWindow = 32
                }
            }
            if (matchedWindow < 0) continue
            val foundHz = trendScratch.hz
            val slope = trendScratch.rise / ((matchedWindow - 1) * frameSec).toFloat()
            if (!known && isSung(foundHz, level)) continue
            catchHowl(foundHz, level, slope)
        }
    }

    private fun restPowerDb(hz: Float): Float {
        val c = (hz / sampleRate * fftSize).toInt()
        var sum = 0f
        for (k in 0 until bins) {
            if (abs(k - c) > 6) sum += power[k]
        }
        return powerToDb(sum)
    }

    private fun catchHowl(hz: Float, levelDb: Float, slope: Float) {
        val rest = restPowerDb(hz)
        for (n in notches) {
            if (n.stage != Stage.FREE && abs(n.hz - hz) < 0.7f * notchWidth(n.hz)) {
                if (n.stage == Stage.TRYING) return
                if (n.want < 0f && n.depth <= n.want + 1f) {
                    n.level = DEPTH_DB.lastIndex
                }
                n.stage = Stage.TRYING
                n.age = 0
                n.peak = levelDb
                n.rest = rest
                n.hz = hz
                n.want = DEPTH_DB[n.level]
                n.turned = 0
                n.slope = slope
                return
            }
        }
        triedCount++
        var slotIdx = -1
        for (k in notches.indices) {
            if (notches[k].stage == Stage.FREE && notches[k].depth == 0f) {
                slotIdx = k
                break
            }
        }
        val hadFree = slotIdx >= 0
        if (!hadFree) {
            var shallowest = Float.NEGATIVE_INFINITY
            for (k in notches.indices) {
                if (notches[k].stage != Stage.TRYING && notches[k].depth > shallowest) {
                    shallowest = notches[k].depth
                    slotIdx = k
                }
            }
        }
        if (slotIdx >= 0) {
            val n = notches[slotIdx]
            n.stage = Stage.TRYING
            n.hz = hz
            n.want = DEPTH_DB[0]
            n.level = 0
            n.age = 0
            n.peak = levelDb
            n.rest = rest
            n.turned = 0
            n.slope = slope
            n.strikes = 0
            n.generation++
            if (!asyncAnalysis) {
                n.depth = 0f
                n.filter.reset()
                n.filter.setPeaking(hz, hz / notchWidth(hz), 0f, sampleRate)
            }
        }
        if (!hadFree) {
            cutGain()
        }
    }

    private fun cutGain() {
        foundFrame = frame
        if (gainWantDb > MOST_CUT_DB && frame - gainFromFrame >= frames(0.3f)) {
            gainWantDb = (gainWantDb - 3f).coerceAtLeast(MOST_CUT_DB)
            cutCount++
            gainFromFrame = frame
        }
    }

    private fun manage() {
        val prompt = frames(0.2f)
        val quick = frames(0.25f)
        val slow = frames(0.5f)
        val hold = frames(5.0f)
        val several = frames(1.5f)

        for (n in notches) {
            if (n.stage == Stage.FREE) continue
            val hz = n.hz
            val trying = n.stage == Stage.TRYING
            val rest = if (trying) restPowerDb(hz) else 0f
            val sung = trying && isSung(hz, n.peak)

            var growth: Float? = null
            for (t in tracks) {
                if (t.len > 0 && abs(t.hz - hz) < 0.7f * notchWidth(hz)) {
                    if (t.trend(12, frameSec, trendScratch) && trendScratch.rise > 0.5f) {
                        growth = trendScratch.rise / (11.0 * frameSec).toFloat()
                    }
                    break
                }
            }

            val bin = (hz / sampleRate * fftSize).roundToInt().coerceIn(1, bins - 1)
            val nowDb = powerToDb(power[bin])
            n.age++

            when (n.stage) {
                Stage.TRYING -> {
                    var clear = false
                    if (nowDb > n.peak) {
                        n.peak = nowDb
                        n.turned = n.age
                    }
                    if (rest > n.rest) n.rest = rest
                    val fell = n.peak - nowDb
                    if (fell > 8f) {
                        if (n.strikes == 0 && (n.rest - rest > fell - 3f || n.turned > prompt)) {
                            n.stage = Stage.FREE
                            n.want = 0f
                        } else {
                            n.stage = Stage.HOLDING
                            n.age = 0
                            n.strikes++
                            confirmedCount++
                            foundFrame = frame
                            lastHowlHz = hz
                            val first = recent[0]
                            recent[0] = recent[1]
                            recent[1] = recent[2]
                            recent[2] = frame
                            if (first > 0 && frame - first < several) {
                                cutGain()
                            }
                        }
                    } else if (n.age > quick && fell < 1f && growth != null) {
                        if (sung || growth > n.slope - 30f) {
                            clear = true
                        } else if (n.level + 1 < DEPTH_DB.size) {
                            n.level++
                            n.age = 0
                            n.turned = 0
                            n.slope = growth
                            n.want = DEPTH_DB[n.level]
                        } else {
                            n.age = 0
                            cutGain()
                        }
                    } else if (n.age >= slow) {
                        clear = true
                    }
                    if (clear) {
                        n.stage = Stage.FREE
                        n.want = 0f
                        n.strikes = 0
                        for (t in tracks) {
                            if (abs(t.hz - hz) < notchWidth(hz)) t.cleared = true
                        }
                    }
                }

                Stage.HOLDING -> {
                    val shift = min(2 * max(n.strikes, 1) - 2, 5)
                    if (n.age > (hold shl shift)) {
                        n.stage = Stage.LEAVING
                        n.want = 0f
                        n.age = 0
                    }
                }

                Stage.LEAVING -> {
                    if (n.depth == 0f && n.age > 24 * hold) {
                        n.stage = Stage.FREE
                    }
                }

                Stage.FREE -> Unit
            }
        }

        if (gainWantDb < 0f && frame - gainFromFrame > (frames(5.0f) shl min(cutCount, 4))) {
            gainWantDb = 0f
        }
    }

    companion object {
        private const val TRACKS = 24
        private const val NOTCHES = 12
        private const val HISTORY = 64
        private val DEPTH_DB = floatArrayOf(-12f, -24f)
        private const val MOST_CUT_DB = -9f
        private val WINDOW_FRAMES = intArrayOf(10, 12, 18, 32, 60)
        private val WINDOW_RISE = floatArrayOf(3.0f, 5.0f, 4.0f, 3.0f, 2.0f)
        private val WINDOW_ROUGH = floatArrayOf(0.6f, 0.6f, 0.6f, 0.7f, 0.8f)
        private val WINDOW_SLIP = floatArrayOf(0.010f, 0.010f, 0.012f, 0.015f, 0.020f)
        private val LN2 = ln(2.0)

        private fun powerToDb(p: Float): Float = (10.0 * log10(p.toDouble() + 1e-20)).toFloat()
        private fun dbToGain(db: Float): Float = 10.0.pow(db / 20.0).toFloat()
        private fun notchWidth(hz: Float): Float = max(hz / 17f, 30f)

        private fun nextPowerOfTwo(v: Int): Int {
            var n = 1
            while (n < v) n = n shl 1
            return n
        }
    }
}
