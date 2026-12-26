/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.mic

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Selectable real-time vocal tone / beauty presets for the wireless microphone host mixer.
 *
 * Each preset shapes multi-band EQ, sibilance control (de-essing), warm analog harmonic
 * fullness, and vocal compression while preserving zero dry-vocal latency and anti-howling margin.
 */
enum class WirelessMicVocalPreset {
    /** Clean, uncolored baseline vocal tone with gentle clarity and vocal leveling. */
    NATURAL,

    /** Balanced studio vocal polish: warm chest body, cabin de-mud, silky air, de-esser, and subtle tube warmth (default). */
    STUDIO,

    /** Rich, smoky broadcast / car-singing warmth with strong chest fullness and velvety highs. */
    WARM_MAGNETIC,

    /** Crisp, airy pop vocal clarity with deeper mud cleanup and bright articulation. */
    BRIGHT_CLEAR,
}

/**
 * Selectable KTV / studio space reverb & echo profiles for the host wireless microphone mixer.
 */
enum class WirelessMicKtvEffect {
    /** Dry vocals (no reverb/echo tail; still uses the selected vocal beauty preset and anti-howling). */
    OFF,

    /** Tight, dense studio vocal room ambience with zero karaoke slapback echo. */
    STUDIO,

    /** Silky classic vocal plate reverb with smooth tail and zero slapback echo. */
    WARM_PLATE,

    /** Balanced KTV room reverb with subtle warm echo tail (default). */
    KTV_ROOM,

    /** Classic karaoke machine warm feedback echo paired with smooth room ambience. */
    CLASSIC_ECHO,

    /** Wide concert hall reverb with lush tail and gentle echo depth. */
    CONCERT_HALL,
}

/**
 * Real-time, zero-allocation anti-howling, multi-band vocal beauty, dynamics, and stereo
 * studio/KTV reverb & echo processor.
 *
 * Processing chain per mono vocal frame (at [sampleRate], normally 48 kHz):
 * 1. Adaptive anti-howling notch suppressor ([WirelessMicFeedbackGuard], ported from KeyUp) —
 *    runs BEFORE EQ/dynamics/reverb so feedback loops are broken cleanly at the source.
 * 2. Optional +5 Hz Hilbert frequency shifter ([WirelessMicFrequencyShifter]) — breaks
 *    fixed-frequency acoustic feedback loops in close-range speaker/phone scenarios.
 * 3. 2nd-order Butterworth high-pass filter (75–115 Hz) removing cabin rumble and breath plosives.
 * 4. Downward expander below -34 dBFS — prevents quiet speaker/road bleed from getting boosted
 *    by EQ, harmonic warmth, or compressor makeup gain.
 * 5. Multi-band studio vocal EQ (chest body peaking, cabin boxiness de-mud cut, vocal presence
 *    peaking, silky air/velvet high-shelf, and gentle anti-hiss ceiling LPF).
 * 6. Zero-latency split-band dynamic de-esser (6.5 kHz sidechain detector ducking harsh 4.5 kHz+
 *    sibilance without dulling normal singing).
 * 7. Soft-knee vocal compressor + smooth preset makeup gain.
 * 8. Subtle DC-blocked even-order warm harmonic exciter (tube/preamp fullness for phone mics).
 * 9. Parallel Abbey-Road high-passed stereo reverb (220 Hz send HPF + pre-delay + 4 damped
 *    Schroeder comb filters + 2 all-pass diffusers per channel) + warm band-limited stereo echo.
 *
 * All buffers and biquads are pre-allocated once; [processMonoToStereoPcm] allocates zero heap objects.
 */
internal class WirelessMicVocalProcessor(
    private val sampleRate: Int = WirelessMicConstants.TARGET_SAMPLE_RATE,
    asyncFeedbackAnalysis: Boolean = false,
) {
    private data class VocalPresetTuning(
        val hpfHz: Float,
        val lpfHz: Float,
        val bodyHz: Float,
        val bodyQ: Float,
        val bodyGainDb: Float,
        val mudHz: Float,
        val mudQ: Float,
        val mudGainDb: Float,
        val presenceHz: Float,
        val presenceQ: Float,
        val presenceGainDb: Float,
        val airHz: Float,
        val airGainDb: Float,
        val deEssThreshold: Float,
        val deEssMaxFloor: Float,
        val compThreshold: Float,
        val compKneeStart: Float,
        val compKneeEnd: Float,
        val compSlope: Float,
        val makeupGain: Float,
        val warmthDrive: Float,
    )

    private data class EffectTuning(
        val reverbWetMax: Float,
        val echoWetMax: Float,
        val combFeedback: Float,
        val combDamp: Float,
        val preDelayMs: Float,
        val echoLeftMs: Float,
        val echoRightMs: Float,
        val echoFeedback: Float,
    )

    /** Direct Form II Transposed biquad filter with RBJ Audio EQ Cookbook coefficient builders. */
    private class BiquadFilter {
        private var b0 = 1f
        private var b1 = 0f
        private var b2 = 0f
        private var a1 = 0f
        private var a2 = 0f
        private var z1 = 0f
        private var z2 = 0f
        private var bypass = true

        fun setBypass() {
            b0 = 1f
            b1 = 0f
            b2 = 0f
            a1 = 0f
            a2 = 0f
            z1 = 0f
            z2 = 0f
            bypass = true
        }

        fun setHighPass(hz: Float, q: Float, sr: Int) {
            val clampedHz = hz.coerceIn(20f, sr * 0.45f)
            val w0 = 2.0 * PI * clampedHz / sr
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1f))
            val a0 = 1.0 + alpha
            b0 = (((1.0 + cosW0) * 0.5) / a0).toFloat()
            b1 = (-(1.0 + cosW0) / a0).toFloat()
            b2 = (((1.0 + cosW0) * 0.5) / a0).toFloat()
            a1 = ((-2.0 * cosW0) / a0).toFloat()
            a2 = ((1.0 - alpha) / a0).toFloat()
            bypass = false
        }

        fun setLowPass(hz: Float, q: Float, sr: Int) {
            val clampedHz = hz.coerceIn(20f, sr * 0.45f)
            val w0 = 2.0 * PI * clampedHz / sr
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1f))
            val a0 = 1.0 + alpha
            b0 = (((1.0 - cosW0) * 0.5) / a0).toFloat()
            b1 = ((1.0 - cosW0) / a0).toFloat()
            b2 = (((1.0 - cosW0) * 0.5) / a0).toFloat()
            a1 = ((-2.0 * cosW0) / a0).toFloat()
            a2 = ((1.0 - alpha) / a0).toFloat()
            bypass = false
        }

        fun setPeaking(hz: Float, q: Float, gainDb: Float, sr: Int) {
            if (abs(gainDb) < 0.05f) {
                setBypass()
                return
            }
            val clampedHz = hz.coerceIn(20f, sr * 0.45f)
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * clampedHz / sr
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1f))
            val a0 = 1.0 + alpha / a
            b0 = ((1.0 + alpha * a) / a0).toFloat()
            b1 = ((-2.0 * cosW0) / a0).toFloat()
            b2 = ((1.0 - alpha * a) / a0).toFloat()
            a1 = ((-2.0 * cosW0) / a0).toFloat()
            a2 = ((1.0 - alpha / a) / a0).toFloat()
            bypass = false
        }

        fun setHighShelf(hz: Float, q: Float, gainDb: Float, sr: Int) {
            if (abs(gainDb) < 0.05f) {
                setBypass()
                return
            }
            val clampedHz = hz.coerceIn(20f, sr * 0.45f)
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * clampedHz / sr
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1f))
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
            val a0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
            b0 = (a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha) / a0).toFloat()
            b1 = (-2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0) / a0).toFloat()
            b2 = (a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0).toFloat()
            a1 = (2.0 * ((a - 1.0) - (a + 1.0) * cosW0) / a0).toFloat()
            a2 = (((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0).toFloat()
            bypass = false
        }

        fun setBandPass(hz: Float, q: Float, sr: Int) {
            val clampedHz = hz.coerceIn(20f, sr * 0.45f)
            val w0 = 2.0 * PI * clampedHz / sr
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1f))
            val a0 = 1.0 + alpha
            b0 = (alpha / a0).toFloat()
            b1 = 0f
            b2 = (-alpha / a0).toFloat()
            a1 = ((-2.0 * cosW0) / a0).toFloat()
            a2 = ((1.0 - alpha) / a0).toFloat()
            bypass = false
        }

        fun tick(x: Float): Float {
            if (bypass) return x
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }

        fun flushDenormals() {
            z1 = flushDenormal(z1)
            z2 = flushDenormal(z2)
        }

        fun reset() {
            z1 = 0f
            z2 = 0f
        }
    }

    private class DampedComb(length: Int) {
        private val buffer = FloatArray(length.coerceAtLeast(16))
        private var index = 0
        private var filterStore = 0f

        fun process(input: Float, feedback: Float, damp: Float): Float {
            val output = buffer[index]
            filterStore = flushDenormal(output * (1f - damp) + filterStore * damp)
            buffer[index] = flushDenormal(input + filterStore * feedback)
            if (++index >= buffer.size) index = 0
            return output
        }

        fun clear() {
            buffer.fill(0f)
            index = 0
            filterStore = 0f
        }
    }

    private class AllPass(length: Int) {
        private val buffer = FloatArray(length.coerceAtLeast(16))
        private var index = 0

        fun process(input: Float): Float {
            val bufOut = buffer[index]
            val v = input + bufOut * 0.5f
            val output = bufOut - v * 0.5f
            buffer[index] = flushDenormal(v)
            if (++index >= buffer.size) index = 0
            return output
        }

        fun clear() {
            buffer.fill(0f)
            index = 0
        }
    }

    private class DelayLine(maxSamples: Int) {
        private val buffer = FloatArray(maxSamples.coerceAtLeast(32))
        private var writeIndex = 0

        fun read(delaySamples: Int): Float {
            val d = delaySamples.coerceIn(1, buffer.size - 1)
            var idx = writeIndex - d
            if (idx < 0) idx += buffer.size
            return buffer[idx]
        }

        fun write(sample: Float) {
            buffer[writeIndex] = flushDenormal(sample)
            if (++writeIndex >= buffer.size) writeIndex = 0
        }

        fun clear() {
            buffer.fill(0f)
            writeIndex = 0
        }
    }

    // Stage 1 & 2: Anti-howling front-end (runs BEFORE EQ/compression/reverb)
    private val feedbackGuard = WirelessMicFeedbackGuard(sampleRate.toFloat(), asyncAnalysis = asyncFeedbackAnalysis)
    private val frequencyShifter = WirelessMicFrequencyShifter(sampleRate)
    private val workMono = FloatArray(WirelessMicConstants.MAX_PACKET_SAMPLES)

    // Stage 3 & 5: Preset-driven multi-band vocal tone EQ biquads
    private val hpfFilter = BiquadFilter()
    private val bodyFilter = BiquadFilter()
    private val mudFilter = BiquadFilter()
    private val presenceFilter = BiquadFilter()
    private val airFilter = BiquadFilter()
    private val ceilingLpf = BiquadFilter()

    // Stage 4: Downward expander below -34 dBFS (prevents idle speaker bleed from getting boosted)
    private val expAttackCoeff: Float = exp(-1.0 / (sampleRate * 0.005)).toFloat()
    private val expReleaseCoeff: Float = exp(-1.0 / (sampleRate * 0.090)).toFloat()
    private val expGainSmoothCoeff: Float = exp(-1.0 / (sampleRate * 0.012)).toFloat()
    private var expEnvelope = 0f
    private var expGain = EXPANDER_FLOOR

    // Stage 6: Zero-latency dynamic de-esser (6.5 kHz, Q=1.2 zero-phase-at-center bandpass subtraction)
    private val deEsserSupported: Boolean = sampleRate >= 16_000
    private val deEssDetector = BiquadFilter().apply {
        if (deEsserSupported) setBandPass(6500f, 1.2f, sampleRate) else setBypass()
    }
    private val deEssAttackCoeff: Float = exp(-1.0 / (sampleRate * 0.0015)).toFloat()
    private val deEssReleaseCoeff: Float = exp(-1.0 / (sampleRate * 0.045)).toFloat()
    private val deEssGainSmoothCoeff: Float = exp(-1.0 / (sampleRate * 0.004)).toFloat()
    private var deEssEnvelope = 0f
    private var deEssGain = 1f

    // Stage 7: Soft-knee vocal compressor + preset makeup gain
    private val compAttackCoeff: Float = exp(-1.0 / (sampleRate * 0.004)).toFloat()
    private val compReleaseCoeff: Float = exp(-1.0 / (sampleRate * 0.115)).toFloat()
    private var compEnvelope = 0f

    // Stage 8: Warm even-order harmonic exciter + 25 Hz DC blocker
    private val dcBlockCoeff: Float = (1.0 / (1.0 + 2.0 * PI * 25.0 / sampleRate)).toFloat()
    private var dcPrevIn = 0f
    private var dcPrevOut = 0f

    // Stage 9a: Abbey-Road 220 Hz reverb send HPF + pre-delay + 4 parallel damped combs + 2 all-passes per channel
    private val reverbSendHpCoeff: Float = (1.0 / (1.0 + 2.0 * PI * 220.0 / sampleRate)).toFloat()
    private var reverbSendHpIn = 0f
    private var reverbSendHpOut = 0f
    private val preDelay = DelayLine((sampleRate * 0.045f).roundToInt())

    private val scale = sampleRate / 48_000f
    private val combsL = arrayOf(
        DampedComb((1217 * scale).roundToInt()),
        DampedComb((1361 * scale).roundToInt()),
        DampedComb((1553 * scale).roundToInt()),
        DampedComb((1747 * scale).roundToInt()),
    )
    private val combsR = arrayOf(
        DampedComb((1249 * scale).roundToInt()),
        DampedComb((1381 * scale).roundToInt()),
        DampedComb((1579 * scale).roundToInt()),
        DampedComb((1777 * scale).roundToInt()),
    )
    private val allPassesL = arrayOf(
        AllPass((241 * scale).roundToInt()),
        AllPass((607 * scale).roundToInt()),
    )
    private val allPassesR = arrayOf(
        AllPass((263 * scale).roundToInt()),
        AllPass((631 * scale).roundToInt()),
    )

    // Stage 9b: Warm band-limited stereo echo delay lines (up to 350 ms)
    private val echoDelayL = DelayLine((sampleRate * 0.35f).roundToInt())
    private val echoDelayR = DelayLine((sampleRate * 0.35f).roundToInt())
    private val echoSendLpCoeff: Float = exp(-2.0 * PI * 3200.0 / sampleRate).toFloat()
    private val echoSendHpCoeff: Float = (1.0 / (1.0 + 2.0 * PI * 260.0 / sampleRate)).toFloat()
    private var echoSendLp = 0f
    private var echoSendHpIn = 0f
    private var echoSendHpOut = 0f
    private var echoFbLpL = 0f
    private var echoFbLpR = 0f

    // Smooth parameter ramping to prevent zipper noise or clicks when switching presets / sliders
    private val paramSmoothCoeff: Float = exp(-1.0 / (sampleRate * 0.015)).toFloat()
    private var currentReverbWet = 0f
    private var currentEchoWet = 0f
    private var currentWarmthDrive = vocalTuningFor(DEFAULT_VOCAL_PRESET).warmthDrive
    private var currentMakeupGain = vocalTuningFor(DEFAULT_VOCAL_PRESET).makeupGain
    private var reverbBuffersDirty = false
    private var echoBuffersDirty = false

    @Volatile
    private var activeVocalPreset: WirelessMicVocalPreset = DEFAULT_VOCAL_PRESET

    private var appliedVocalPreset: WirelessMicVocalPreset? = null

    @Volatile
    private var activeEffect: WirelessMicKtvEffect = WirelessMicKtvEffect.KTV_ROOM

    @Volatile
    private var activeIntensity: Float = DEFAULT_KTV_INTENSITY

    init {
        applyVocalPresetFilters(DEFAULT_VOCAL_PRESET)
    }

    fun configure(
        effect: WirelessMicKtvEffect,
        intensity: Float,
        vocalPreset: WirelessMicVocalPreset = activeVocalPreset,
    ) {
        activeEffect = effect
        activeIntensity = intensity.coerceIn(0f, 1f)
        activeVocalPreset = vocalPreset
    }

    fun configureVocalPreset(preset: WirelessMicVocalPreset) {
        activeVocalPreset = preset
    }

    fun configureAntiHowling(feedbackGuardEnabled: Boolean, frequencyShiftEnabled: Boolean) {
        feedbackGuard.enabled = feedbackGuardEnabled
        frequencyShifter.enabled = frequencyShiftEnabled
    }

    fun feedbackGuardState(): FeedbackGuardState = feedbackGuard.state()

    fun close() {
        feedbackGuard.close()
    }

    fun reset() {
        feedbackGuard.reset()
        frequencyShifter.reset()
        hpfFilter.reset()
        bodyFilter.reset()
        mudFilter.reset()
        presenceFilter.reset()
        airFilter.reset()
        ceilingLpf.reset()
        deEssDetector.reset()
        deEssEnvelope = 0f
        deEssGain = 1f
        expEnvelope = 0f
        expGain = EXPANDER_FLOOR
        compEnvelope = 0f
        dcPrevIn = 0f
        dcPrevOut = 0f
        clearReverbBuffers()
        clearEchoBuffers()
        currentReverbWet = 0f
        currentEchoWet = 0f
        val tuning = vocalTuningFor(activeVocalPreset)
        currentWarmthDrive = tuning.warmthDrive
        currentMakeupGain = tuning.makeupGain
    }

    private fun clearReverbBuffers() {
        reverbSendHpIn = 0f
        reverbSendHpOut = 0f
        preDelay.clear()
        combsL.forEach { it.clear() }
        combsR.forEach { it.clear() }
        allPassesL.forEach { it.clear() }
        allPassesR.forEach { it.clear() }
        reverbBuffersDirty = false
    }

    private fun clearEchoBuffers() {
        echoDelayL.clear()
        echoDelayR.clear()
        echoSendLp = 0f
        echoSendHpIn = 0f
        echoSendHpOut = 0f
        echoFbLpL = 0f
        echoFbLpR = 0f
        echoBuffersDirty = false
    }

    private fun applyVocalPresetFilters(preset: WirelessMicVocalPreset) {
        val t = vocalTuningFor(preset)
        hpfFilter.setHighPass(t.hpfHz, BUTTERWORTH_Q, sampleRate)
        bodyFilter.setPeaking(t.bodyHz, t.bodyQ, t.bodyGainDb, sampleRate)
        mudFilter.setPeaking(t.mudHz, t.mudQ, t.mudGainDb, sampleRate)
        presenceFilter.setPeaking(t.presenceHz, t.presenceQ, t.presenceGainDb, sampleRate)
        if (t.airHz < sampleRate * 0.44f) {
            airFilter.setHighShelf(t.airHz, BUTTERWORTH_Q, t.airGainDb, sampleRate)
        } else {
            airFilter.setBypass()
        }
        if (t.lpfHz < sampleRate * 0.45f) {
            ceilingLpf.setLowPass(t.lpfHz, BUTTERWORTH_Q, sampleRate)
        } else {
            ceilingLpf.setBypass()
        }
        appliedVocalPreset = preset
    }

    /**
     * Processes [frameSamples] mono float input samples in [monoInput] and writes
     * `[frameSamples] * 2` interleaved stereo 16-bit PCM samples into [stereoOutShort].
     */
    fun processMonoToStereoPcm(
        monoInput: FloatArray,
        frameSamples: Int,
        masterVolume: Float,
        stereoOutShort: ShortArray,
    ) {
        val count = frameSamples.coerceAtMost(workMono.size)
        for (i in 0 until count) {
            workMono[i] = monoInput[i]
        }

        val preset = activeVocalPreset
        if (appliedVocalPreset != preset) {
            applyVocalPresetFilters(preset)
        }
        val vocalTuning = vocalTuningFor(preset)

        // 1. Adaptive anti-howling notch filter (KeyUp FeedbackGuard) BEFORE EQ/dynamics/reverb
        feedbackGuard.process(workMono, count)

        // 2. +5 Hz frequency shifter to break close-range acoustic feedback loops
        frequencyShifter.processInPlace(workMono, count)

        val effect = activeEffect
        val intensity = activeIntensity
        val tuning = tuningFor(effect)
        val targetReverbWet = tuning.reverbWetMax * intensity
        val targetEchoWet = tuning.echoWetMax * intensity
        val targetWarmthDrive = vocalTuning.warmthDrive
        val targetMakeupGain = vocalTuning.makeupGain
        val preDelaySamples = (sampleRate * tuning.preDelayMs / 1000f).roundToInt()
        val echoSamplesL = (sampleRate * tuning.echoLeftMs / 1000f).roundToInt()
        val echoSamplesR = (sampleRate * tuning.echoRightMs / 1000f).roundToInt()
        val combFb = tuning.combFeedback
        val combDamp = tuning.combDamp
        val echoFb = tuning.echoFeedback
        val smooth = paramSmoothCoeff
        val oneMinusSmooth = 1f - smooth
        val runWet = effect != WirelessMicKtvEffect.OFF || currentReverbWet > 1e-4f || currentEchoWet > 1e-4f
        val runEcho = (effect != WirelessMicKtvEffect.OFF && tuning.echoWetMax > 0f) || currentEchoWet > 1e-4f
        if (!runWet && reverbBuffersDirty) {
            clearReverbBuffers()
        }
        if (!runEcho && echoBuffersDirty) {
            clearEchoBuffers()
        }
        if (runWet) reverbBuffersDirty = true
        if (runEcho) echoBuffersDirty = true

        for (i in 0 until count) {
            val raw = workMono[i]

            // 3. 2nd-order Butterworth HPF (removes cabin rumble, engine hum, breath plosives)
            val hp = hpfFilter.tick(raw)

            // 4. Downward expander below -34 dBFS (suppresses idle speaker/road bleed before EQ/boost)
            val expanded = applyDownwardExpander(hp)

            // 5. Multi-band studio vocal EQ (chest warmth -> de-mud -> presence -> air/velvet -> ceiling LPF)
            val eqBody = bodyFilter.tick(expanded)
            val eqDeMud = mudFilter.tick(eqBody)
            val eqPresence = presenceFilter.tick(eqDeMud)
            val eqAir = airFilter.tick(eqPresence)
            val shaped = ceilingLpf.tick(eqAir)

            // 6. Zero-latency split-band dynamic de-esser (tames harsh sibilance while keeping air)
            val deEssed = applyDeEsser(shaped, vocalTuning)

            // Smooth preset parameters
            currentMakeupGain = flushDenormal(currentMakeupGain * smooth + targetMakeupGain * oneMinusSmooth)
            currentWarmthDrive = flushDenormal(currentWarmthDrive * smooth + targetWarmthDrive * oneMinusSmooth)
            currentReverbWet = flushDenormal(currentReverbWet * smooth + targetReverbWet * oneMinusSmooth)
            currentEchoWet = flushDenormal(currentEchoWet * smooth + targetEchoWet * oneMinusSmooth)

            // 7. Soft-knee vocal compressor + preset makeup gain
            val compressed = applyVocalCompressor(deEssed, vocalTuning, currentMakeupGain)

            // 8. Subtle even-order warm harmonic exciter + DC blocker
            val leveled = applyWarmHarmonicExciter(compressed, currentWarmthDrive)

            var outL = leveled
            var outR = leveled

            if (runWet) {
                // 9a. Abbey-Road high-passed Stereo Reverb (220 Hz HPF -> pre-delay -> 4 combs -> 2 all-passes)
                val revInRaw = if (effect == WirelessMicKtvEffect.OFF) 0f else leveled * REVERB_INPUT_SCALE
                val revHp = flushDenormal(reverbSendHpCoeff * (reverbSendHpOut + revInRaw - reverbSendHpIn))
                reverbSendHpIn = revInRaw
                reverbSendHpOut = revHp

                val delayedSend = preDelay.read(preDelaySamples)
                preDelay.write(revHp)

                var revL = 0f
                var revR = 0f
                for (c in 0 until combsL.size) {
                    revL += combsL[c].process(delayedSend, combFb, combDamp)
                    revR += combsR[c].process(delayedSend, combFb, combDamp)
                }
                revL *= 0.25f
                revR *= 0.25f
                for (a in 0 until allPassesL.size) {
                    revL = allPassesL[a].process(revL)
                    revR = allPassesR[a].process(revR)
                }

                outL += revL * currentReverbWet
                outR += revR * currentReverbWet

                if (runEcho) {
                    // 9b. Warm band-limited stereo KTV Echo (HPF 260 Hz + LPF 3.2 kHz on send & feedback)
                    val echoInput = if (effect == WirelessMicKtvEffect.OFF || tuning.echoWetMax <= 0f) 0f else leveled
                    val echoHp = flushDenormal(echoSendHpCoeff * (echoSendHpOut + echoInput - echoSendHpIn))
                    echoSendHpIn = echoInput
                    echoSendHpOut = echoHp
                    echoSendLp = flushDenormal(echoSendLpCoeff * echoSendLp + (1f - echoSendLpCoeff) * echoHp)

                    val tapL = echoDelayL.read(echoSamplesL)
                    val tapR = echoDelayR.read(echoSamplesR)
                    echoFbLpL = flushDenormal(echoSendLpCoeff * echoFbLpL + (1f - echoSendLpCoeff) * tapL)
                    echoFbLpR = flushDenormal(echoSendLpCoeff * echoFbLpR + (1f - echoSendLpCoeff) * tapR)

                    // Slight cross-feed (80% same side + 20% opposite side) gives warm stereo KTV bounce
                    echoDelayL.write(echoSendLp + (echoFbLpL * 0.8f + echoFbLpR * 0.2f) * echoFb)
                    echoDelayR.write(echoSendLp + (echoFbLpR * 0.8f + echoFbLpL * 0.2f) * echoFb)

                    outL += tapL * currentEchoWet
                    outR += tapR * currentEchoWet
                }
            }

            val finalL = softClip(outL * masterVolume)
            val finalR = softClip(outR * masterVolume)
            val outIdx = i * 2
            stereoOutShort[outIdx] = (finalL * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
            stereoOutShort[outIdx + 1] = (finalR * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
        }

        hpfFilter.flushDenormals()
        bodyFilter.flushDenormals()
        mudFilter.flushDenormals()
        presenceFilter.flushDenormals()
        airFilter.flushDenormals()
        ceilingLpf.flushDenormals()
        deEssDetector.flushDenormals()
    }

    private fun applyDownwardExpander(sample: Float): Float {
        val absSample = abs(sample)
        val env = if (absSample > expEnvelope) {
            expAttackCoeff * expEnvelope + (1f - expAttackCoeff) * absSample
        } else {
            expReleaseCoeff * expEnvelope + (1f - expReleaseCoeff) * absSample
        }
        expEnvelope = flushDenormal(env)

        val targetGain = if (env >= EXPANDER_THRESHOLD) {
            1f
        } else if (env <= 1e-6f) {
            EXPANDER_FLOOR
        } else {
            (env / EXPANDER_THRESHOLD).pow(EXPANDER_SLOPE).coerceAtLeast(EXPANDER_FLOOR)
        }
        expGain = flushDenormal(expGainSmoothCoeff * expGain + (1f - expGainSmoothCoeff) * targetGain)
        return sample * expGain
    }

    private fun applyDeEsser(sample: Float, tuning: VocalPresetTuning): Float {
        if (!deEsserSupported) return sample
        val sibSample = deEssDetector.tick(sample)
        val sib = abs(sibSample)
        val env = if (sib > deEssEnvelope) {
            deEssAttackCoeff * deEssEnvelope + (1f - deEssAttackCoeff) * sib
        } else {
            deEssReleaseCoeff * deEssEnvelope + (1f - deEssReleaseCoeff) * sib
        }
        deEssEnvelope = flushDenormal(env)

        val targetGain = if (env <= tuning.deEssThreshold || env <= 1e-6f) {
            1f
        } else {
            (tuning.deEssThreshold / env).pow(DEESS_SLOPE).coerceAtLeast(tuning.deEssMaxFloor)
        }
        deEssGain = flushDenormal(deEssGainSmoothCoeff * deEssGain + (1f - deEssGainSmoothCoeff) * targetGain)

        // Constant-0 dB bandpass subtraction notches only the 4.3–9.7 kHz sibilance band cleanly.
        return sample - (1f - deEssGain) * sibSample
    }

    private fun applyVocalCompressor(
        sample: Float,
        tuning: VocalPresetTuning,
        makeupGain: Float,
    ): Float {
        val absSample = abs(sample)
        val env = if (absSample > compEnvelope) {
            compAttackCoeff * compEnvelope + (1f - compAttackCoeff) * absSample
        } else {
            compReleaseCoeff * compEnvelope + (1f - compReleaseCoeff) * absSample
        }
        compEnvelope = flushDenormal(env)

        val gainReduction = if (env <= tuning.compKneeStart) {
            1f
        } else if (env >= tuning.compKneeEnd) {
            (tuning.compThreshold / env).pow(tuning.compSlope)
        } else {
            val t = (env - tuning.compKneeStart) / (tuning.compKneeEnd - tuning.compKneeStart)
            val fullGr = (tuning.compThreshold / max(env, tuning.compThreshold)).pow(tuning.compSlope)
            1f + (fullGr - 1f) * t * t
        }
        return sample * gainReduction * makeupGain
    }

    private fun applyWarmHarmonicExciter(sample: Float, drive: Float): Float {
        if (drive <= 1e-4f) {
            dcPrevIn = sample
            dcPrevOut = flushDenormal(dcPrevOut * dcBlockCoeff)
            return sample
        }
        val absX = abs(sample)
        val x2 = sample * sample
        // Asymmetric even-order tube warmth (x^2/(1+|x|)) with gentle cubic rounding; DC stripped below.
        val enriched = sample + drive * (0.28f * x2 / (1f + absX) - 0.12f * x2 * sample / (1f + x2))
        val dcBlocked = flushDenormal(enriched - dcPrevIn + dcBlockCoeff * dcPrevOut)
        dcPrevIn = enriched
        dcPrevOut = dcBlocked
        return dcBlocked
    }

    companion object {
        val DEFAULT_VOCAL_PRESET: WirelessMicVocalPreset = WirelessMicVocalPreset.STUDIO
        const val DEFAULT_KTV_INTENSITY: Float = 0.40f

        private const val BUTTERWORTH_Q = 0.70710678f
        private const val EXPANDER_THRESHOLD = 0.020f // ~-34 dBFS: passes quiet singing (-28 dBFS), suppresses speaker bleed
        private const val EXPANDER_SLOPE = 1.5f // 2.5:1 downward expansion below threshold
        private const val EXPANDER_FLOOR = 0.08f // ~-22 dB idle floor so small-signal loop gain stays negative even at 2x default volume
        private const val DEESS_SLOPE = 0.75f // 4:1 dynamic sibilance attenuation above threshold
        private const val REVERB_INPUT_SCALE = 0.55f

        private val VOCAL_NATURAL = VocalPresetTuning(
            hpfHz = 95f,
            lpfHz = 7800f,
            bodyHz = 185f,
            bodyQ = 1.0f,
            bodyGainDb = 0f,
            mudHz = 420f,
            mudQ = 1.4f,
            mudGainDb = 0f,
            presenceHz = 2600f,
            presenceQ = 1.0f,
            presenceGainDb = 1.2f,
            airHz = 7200f,
            airGainDb = 0f,
            deEssThreshold = 0.11f,
            deEssMaxFloor = 0.65f, // gentle -3.7 dB safety cap
            compThreshold = 0.125f, // -18 dBFS
            compKneeStart = 0.080f,
            compKneeEnd = 0.200f,
            compSlope = 0.75f, // 4:1
            makeupGain = 3.50f, // +10.9 dB
            warmthDrive = 0f,
        )

        private val VOCAL_STUDIO = VocalPresetTuning(
            hpfHz = 85f,
            lpfHz = 11200f,
            bodyHz = 185f,
            bodyQ = 1.0f,
            bodyGainDb = 2.2f,
            mudHz = 420f,
            mudQ = 1.5f,
            mudGainDb = -2.4f,
            presenceHz = 2800f,
            presenceQ = 1.15f,
            presenceGainDb = 2.0f,
            airHz = 7200f,
            airGainDb = 1.8f,
            deEssThreshold = 0.065f,
            deEssMaxFloor = 0.45f, // up to -7 dB sibilance taming
            compThreshold = 0.110f, // -19.2 dBFS
            compKneeStart = 0.068f,
            compKneeEnd = 0.185f,
            compSlope = 0.76f, // ~4.2:1
            makeupGain = 3.70f, // +11.4 dB (keeps quiet voices lush & >= +8.5 dB even at 440 Hz)
            warmthDrive = 0.28f,
        )

        private val VOCAL_WARM_MAGNETIC = VocalPresetTuning(
            hpfHz = 75f,
            lpfHz = 9200f,
            bodyHz = 160f,
            bodyQ = 0.95f,
            bodyGainDb = 3.4f,
            mudHz = 470f,
            mudQ = 1.35f,
            mudGainDb = -2.2f,
            presenceHz = 2300f,
            presenceQ = 1.1f,
            presenceGainDb = 1.2f,
            airHz = 5200f,
            airGainDb = -2.0f,
            deEssThreshold = 0.055f,
            deEssMaxFloor = 0.42f, // velvety -7.5 dB sibilance cap
            compThreshold = 0.100f, // -20 dBFS
            compKneeStart = 0.060f,
            compKneeEnd = 0.170f,
            compSlope = 0.78f, // ~4.5:1 radio/broadcast smoothness
            makeupGain = 3.80f, // +11.6 dB
            warmthDrive = 0.42f,
        )

        private val VOCAL_BRIGHT_CLEAR = VocalPresetTuning(
            hpfHz = 115f,
            lpfHz = 12000f,
            bodyHz = 220f,
            bodyQ = 1.0f,
            bodyGainDb = 0.6f,
            mudHz = 380f,
            mudQ = 1.45f,
            mudGainDb = -3.0f,
            presenceHz = 3100f,
            presenceQ = 1.2f,
            presenceGainDb = 2.8f,
            airHz = 6500f,
            airGainDb = 2.8f,
            deEssThreshold = 0.050f,
            deEssMaxFloor = 0.36f, // strong -8.9 dB de-esser keeps airy highs silky
            compThreshold = 0.115f, // -18.8 dBFS
            compKneeStart = 0.072f,
            compKneeEnd = 0.190f,
            compSlope = 0.74f, // ~3.8:1
            makeupGain = 3.60f, // +11.1 dB
            warmthDrive = 0.22f,
        )

        private fun vocalTuningFor(preset: WirelessMicVocalPreset): VocalPresetTuning = when (preset) {
            WirelessMicVocalPreset.NATURAL -> VOCAL_NATURAL
            WirelessMicVocalPreset.STUDIO -> VOCAL_STUDIO
            WirelessMicVocalPreset.WARM_MAGNETIC -> VOCAL_WARM_MAGNETIC
            WirelessMicVocalPreset.BRIGHT_CLEAR -> VOCAL_BRIGHT_CLEAR
        }

        private val TUNING_OFF = EffectTuning(
            reverbWetMax = 0f,
            echoWetMax = 0f,
            combFeedback = 0.70f,
            combDamp = 0.45f,
            preDelayMs = 18f,
            echoLeftMs = 175f,
            echoRightMs = 205f,
            echoFeedback = 0f,
        )

        private val TUNING_STUDIO = EffectTuning(
            reverbWetMax = 0.36f,
            echoWetMax = 0f,
            combFeedback = 0.66f,
            combDamp = 0.56f,
            preDelayMs = 12f,
            echoLeftMs = 175f,
            echoRightMs = 205f,
            echoFeedback = 0f,
        )

        private val TUNING_WARM_PLATE = EffectTuning(
            reverbWetMax = 0.48f,
            echoWetMax = 0f,
            combFeedback = 0.79f,
            combDamp = 0.42f,
            preDelayMs = 22f,
            echoLeftMs = 175f,
            echoRightMs = 205f,
            echoFeedback = 0f,
        )

        private val TUNING_KTV_ROOM = EffectTuning(
            reverbWetMax = 0.42f,
            echoWetMax = 0.20f,
            combFeedback = 0.74f,
            combDamp = 0.46f,
            preDelayMs = 18f,
            echoLeftMs = 175f,
            echoRightMs = 205f,
            echoFeedback = 0.20f,
        )

        private val TUNING_CLASSIC_ECHO = EffectTuning(
            reverbWetMax = 0.30f,
            echoWetMax = 0.42f,
            combFeedback = 0.72f,
            combDamp = 0.48f,
            preDelayMs = 20f,
            echoLeftMs = 210f,
            echoRightMs = 245f,
            echoFeedback = 0.32f,
        )

        private val TUNING_CONCERT_HALL = EffectTuning(
            reverbWetMax = 0.58f,
            echoWetMax = 0.22f,
            combFeedback = 0.82f,
            combDamp = 0.38f,
            preDelayMs = 28f,
            echoLeftMs = 235f,
            echoRightMs = 275f,
            echoFeedback = 0.22f,
        )

        private fun tuningFor(effect: WirelessMicKtvEffect): EffectTuning = when (effect) {
            WirelessMicKtvEffect.OFF -> TUNING_OFF
            WirelessMicKtvEffect.STUDIO -> TUNING_STUDIO
            WirelessMicKtvEffect.WARM_PLATE -> TUNING_WARM_PLATE
            WirelessMicKtvEffect.KTV_ROOM -> TUNING_KTV_ROOM
            WirelessMicKtvEffect.CLASSIC_ECHO -> TUNING_CLASSIC_ECHO
            WirelessMicKtvEffect.CONCERT_HALL -> TUNING_CONCERT_HALL
        }

        private fun flushDenormal(value: Float): Float =
            if (abs(value) < 1e-15f) 0f else value
    }
}
