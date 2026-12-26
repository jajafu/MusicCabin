/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.mic

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Selectable KTV echo / reverb profiles for the host wireless microphone mixer.
 */
enum class WirelessMicKtvEffect {
    /** Dry vocals (still benefits from anti-howling, high-pass filtering, and vocal leveling). */
    OFF,

    /** Balanced KTV room reverb with subtle warm echo tail (default). */
    KTV_ROOM,

    /** Classic karaoke machine warm feedback echo paired with smooth room ambience. */
    CLASSIC_ECHO,

    /** Wide concert hall reverb with lush tail and gentle echo depth. */
    CONCERT_HALL,
}

/**
 * Real-time, zero-allocation anti-howling, vocal loudness enhancer, and stereo KTV echo/reverb processor.
 *
 * Processing chain per mono vocal frame (at [sampleRate], normally 48 kHz):
 * 1. Adaptive anti-howling notch suppressor ([WirelessMicFeedbackGuard], ported from KeyUp) —
 *    runs BEFORE dynamics/EQ/reverb so feedback loops are broken cleanly at the source.
 * 2. Optional +5 Hz Hilbert frequency shifter ([WirelessMicFrequencyShifter]) — breaks
 *    fixed-frequency acoustic feedback loops in close-range speaker/phone scenarios.
 * 3. 100 Hz 1st-order high-pass filter + gentle 6.5 kHz high-frequency rolloff (cuts cabin
 *    rumble and shrill phone-speaker squeal frequencies).
 * 4. Gentle vocal presence shelf (~2.5 kHz, +1.3 dB) for clear singing articulation.
 * 5. Downward expander below -34 dBFS (prevents quiet room/speaker bleed from getting amplified
 *    into a feedback loop) + soft-knee vocal compressor + makeup gain (~+8.8 dB on singing).
 * 6. Parallel stereo KTV reverb (pre-delay + 4 damped Schroeder comb filters + 2 all-pass
 *    diffusers per channel with stereo spread) + warm band-limited stereo echo delay line.
 *
 * All buffers are pre-allocated once; [processMonoToStereoPcm] allocates zero heap objects.
 */
internal class WirelessMicVocalProcessor(
    private val sampleRate: Int = WirelessMicConstants.TARGET_SAMPLE_RATE,
    asyncFeedbackAnalysis: Boolean = false,
) {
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

    // Stage 1 & 2: Anti-howling front-end (runs BEFORE compression/reverb)
    private val feedbackGuard = WirelessMicFeedbackGuard(sampleRate.toFloat(), asyncAnalysis = asyncFeedbackAnalysis)
    private val frequencyShifter = WirelessMicFrequencyShifter(sampleRate)
    private val workMono = FloatArray(WirelessMicConstants.MAX_PACKET_SAMPLES)

    // 100 Hz 1st-order high-pass filter (removes breath/handling/car-cabin rumble)
    private val hpfCoeff: Float = (1.0 / (1.0 + 2.0 * PI * 100.0 / sampleRate)).toFloat()
    private var hpfPrevIn = 0f
    private var hpfPrevOut = 0f

    // Gentle 6.5 kHz 1st-order low-pass rolloff (tames shrill phone-speaker feedback zone)
    private val lpfCoeff: Float = exp(-2.0 * PI * 6500.0 / sampleRate).toFloat()
    private var lpfState = 0f

    // Gentle vocal presence shelf (~2.5 kHz split, +1.3 dB lift)
    private val presenceLpCoeff: Float = exp(-2.0 * PI * 2500.0 / sampleRate).toFloat()
    private var presenceLpState = 0f

    // Downward expander below -34 dBFS to prevent idle speaker leakage from getting +8.8 dB makeup boost
    private val expAttackCoeff: Float = exp(-1.0 / (sampleRate * 0.005)).toFloat()
    private val expReleaseCoeff: Float = exp(-1.0 / (sampleRate * 0.090)).toFloat()
    private val expGainSmoothCoeff: Float = exp(-1.0 / (sampleRate * 0.012)).toFloat()
    private var expEnvelope = 0f
    private var expGain = EXPANDER_FLOOR

    // Soft-knee vocal compressor + makeup gain
    private val compAttackCoeff: Float = exp(-1.0 / (sampleRate * 0.004)).toFloat()
    private val compReleaseCoeff: Float = exp(-1.0 / (sampleRate * 0.110)).toFloat()
    private var compEnvelope = 0f

    // Reverb pre-delay (up to 40 ms)
    private val preDelay = DelayLine((sampleRate * 0.045f).roundToInt())

    // 4 parallel damped comb filters + 2 series all-pass diffusers per channel (Freeverb-derived, scaled to sampleRate)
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

    // Warm band-limited stereo echo delay lines (up to 350 ms)
    private val echoDelayL = DelayLine((sampleRate * 0.35f).roundToInt())
    private val echoDelayR = DelayLine((sampleRate * 0.35f).roundToInt())
    private val echoSendLpCoeff: Float = exp(-2.0 * PI * 3200.0 / sampleRate).toFloat()
    private val echoSendHpCoeff: Float = (1.0 / (1.0 + 2.0 * PI * 260.0 / sampleRate)).toFloat()
    private var echoSendLp = 0f
    private var echoSendHpIn = 0f
    private var echoSendHpOut = 0f
    private var echoFbLpL = 0f
    private var echoFbLpR = 0f

    // Smooth wet-mix ramping to prevent zipper noise or clicks when dragging sliders / toggling presets
    private val paramSmoothCoeff: Float = exp(-1.0 / (sampleRate * 0.015)).toFloat()
    private var currentReverbWet = 0f
    private var currentEchoWet = 0f

    @Volatile
    private var activeEffect: WirelessMicKtvEffect = WirelessMicKtvEffect.KTV_ROOM

    @Volatile
    private var activeIntensity: Float = DEFAULT_KTV_INTENSITY

    fun configure(effect: WirelessMicKtvEffect, intensity: Float) {
        activeEffect = effect
        activeIntensity = intensity.coerceIn(0f, 1f)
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
        hpfPrevIn = 0f
        hpfPrevOut = 0f
        lpfState = 0f
        presenceLpState = 0f
        expEnvelope = 0f
        expGain = EXPANDER_FLOOR
        compEnvelope = 0f
        preDelay.clear()
        combsL.forEach { it.clear() }
        combsR.forEach { it.clear() }
        allPassesL.forEach { it.clear() }
        allPassesR.forEach { it.clear() }
        echoDelayL.clear()
        echoDelayR.clear()
        echoSendLp = 0f
        echoSendHpIn = 0f
        echoSendHpOut = 0f
        echoFbLpL = 0f
        echoFbLpR = 0f
        currentReverbWet = 0f
        currentEchoWet = 0f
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

        // 1. Adaptive anti-howling notch filter (KeyUp FeedbackGuard) BEFORE dynamics/reverb
        feedbackGuard.process(workMono, count)

        // 2. +5 Hz frequency shifter to break close-range acoustic feedback loops
        frequencyShifter.processInPlace(workMono, count)

        val effect = activeEffect
        val intensity = activeIntensity
        val tuning = tuningFor(effect)
        val targetReverbWet = tuning.reverbWetMax * intensity
        val targetEchoWet = tuning.echoWetMax * intensity
        val preDelaySamples = (sampleRate * tuning.preDelayMs / 1000f).roundToInt()
        val echoSamplesL = (sampleRate * tuning.echoLeftMs / 1000f).roundToInt()
        val echoSamplesR = (sampleRate * tuning.echoRightMs / 1000f).roundToInt()
        val combFb = tuning.combFeedback
        val combDamp = tuning.combDamp
        val echoFb = tuning.echoFeedback
        val smooth = paramSmoothCoeff
        val oneMinusSmooth = 1f - smooth
        val runWet = effect != WirelessMicKtvEffect.OFF || currentReverbWet > 1e-4f || currentEchoWet > 1e-4f

        for (i in 0 until count) {
            val raw = workMono[i]

            // 3. 100 Hz High-pass filter + gentle 6.5 kHz low-pass rolloff
            val hp = flushDenormal(hpfCoeff * (hpfPrevOut + raw - hpfPrevIn))
            hpfPrevIn = raw
            hpfPrevOut = hp

            lpfState = flushDenormal(lpfCoeff * lpfState + (1f - lpfCoeff) * hp)
            val bandLimited = lpfState

            // 4. Gentle vocal presence lift (+1.3 dB shelf around 2.5-6.5 kHz)
            presenceLpState = flushDenormal(presenceLpCoeff * presenceLpState + (1f - presenceLpCoeff) * bandLimited)
            val highs = bandLimited - presenceLpState
            val voiced = bandLimited + highs * PRESENCE_BOOST_AMOUNT

            // 5. Downward expander (blocks idle speaker bleed) + soft-knee vocal compressor
            val expanded = applyDownwardExpander(voiced)
            val leveled = applyVocalCompressor(expanded)

            // Smooth wet mix targets
            currentReverbWet = flushDenormal(currentReverbWet * smooth + targetReverbWet * oneMinusSmooth)
            currentEchoWet = flushDenormal(currentEchoWet * smooth + targetEchoWet * oneMinusSmooth)

            var outL = leveled
            var outR = leveled

            if (runWet) {
                // 6a. Stereo KTV Reverb (pre-delay -> 4 parallel damped combs -> 2 all-passes)
                val reverbSend = if (effect == WirelessMicKtvEffect.OFF) 0f else leveled * REVERB_INPUT_SCALE
                val delayedSend = preDelay.read(preDelaySamples)
                preDelay.write(reverbSend)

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

                // 6b. Warm band-limited stereo KTV Echo (HPF 260 Hz + LPF 3.2 kHz on send & feedback)
                val echoInput = if (effect == WirelessMicKtvEffect.OFF) 0f else leveled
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

                outL += revL * currentReverbWet + tapL * currentEchoWet
                outR += revR * currentReverbWet + tapR * currentEchoWet
            }

            val finalL = softClip(outL * masterVolume)
            val finalR = softClip(outR * masterVolume)
            val outIdx = i * 2
            stereoOutShort[outIdx] = (finalL * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
            stereoOutShort[outIdx + 1] = (finalR * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
        }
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

    private fun applyVocalCompressor(sample: Float): Float {
        val absSample = abs(sample)
        val env = if (absSample > compEnvelope) {
            compAttackCoeff * compEnvelope + (1f - compAttackCoeff) * absSample
        } else {
            compReleaseCoeff * compEnvelope + (1f - compReleaseCoeff) * absSample
        }
        compEnvelope = flushDenormal(env)

        // Soft-knee compression above COMP_THRESHOLD (linear 0.125 = -18 dBFS), 4:1 ratio.
        val gainReduction = if (env <= COMP_KNEE_START) {
            1f
        } else if (env >= COMP_KNEE_END) {
            (COMP_THRESHOLD / env).pow(COMP_SLOPE)
        } else {
            val t = (env - COMP_KNEE_START) / (COMP_KNEE_END - COMP_KNEE_START)
            val fullGr = (COMP_THRESHOLD / max(env, COMP_THRESHOLD)).pow(COMP_SLOPE)
            1f + (fullGr - 1f) * t * t
        }
        return sample * gainReduction * VOCAL_MAKEUP_GAIN
    }

    companion object {
        const val DEFAULT_KTV_INTENSITY: Float = 0.40f

        private const val PRESENCE_BOOST_AMOUNT = 0.16f // ~+1.3 dB gentle presence lift (avoids 2.5-6 kHz howl spike)
        private const val EXPANDER_THRESHOLD = 0.020f // ~-34 dBFS: passes quiet singing (-28 dBFS), suppresses speaker bleed
        private const val EXPANDER_SLOPE = 1.5f // 2.5:1 downward expansion below threshold
        private const val EXPANDER_FLOOR = 0.08f // ~-22 dB idle floor so small-signal loop gain stays negative even at 2x default volume
        private const val COMP_THRESHOLD = 0.125f // -18 dBFS
        private const val COMP_KNEE_START = 0.080f // ~-22 dBFS
        private const val COMP_KNEE_END = 0.200f // ~-14 dBFS
        private const val COMP_SLOPE = 0.75f // 4:1 ratio => 1 - 1/4 = 0.75
        private const val VOCAL_MAKEUP_GAIN = 3.5f // ~+10.9 dB clean vocal lift during singing
        private const val REVERB_INPUT_SCALE = 0.55f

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
            WirelessMicKtvEffect.KTV_ROOM -> TUNING_KTV_ROOM
            WirelessMicKtvEffect.CLASSIC_ECHO -> TUNING_CLASSIC_ECHO
            WirelessMicKtvEffect.CONCERT_HALL -> TUNING_CONCERT_HALL
        }

        private fun flushDenormal(value: Float): Float =
            if (abs(value) < 1e-15f) 0f else value
    }
}
