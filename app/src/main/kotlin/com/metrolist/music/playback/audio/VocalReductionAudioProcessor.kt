/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.playback.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import timber.log.Timber
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.tan
import kotlin.math.tanh

/**
 * Audio processor that reduces centre-panned vocals ("vocal reduction").
 *
 * Pop mixes place the lead vocal in the exact centre, so subtracting the
 * right channel from the left cancels it. A plain L-R subtraction also kills
 * the bass, which is mixed mono in the centre too, so the stereo pair is
 * split at a fixed crossover instead:
 *
 *   wet = 0.5 * (lowPass3(L + R) + highPass3(L - R))
 *
 * Below [CROSSOVER_HZ] the mono sum passes through, keeping drums and bass;
 * above it the L-R difference cancels centre content.
 *
 * A 3rd-order Butterworth crossover (18 dB/oct: 1st-order + Q=1.0 2nd-order
 * cascade using the same pre-warped bilinear transform) keeps LP and HP in
 * exact 90-degree quadrature at every frequency. Therefore BOTH hard-left
 * (`|H_LP + H_HP| = 1`) and hard-right (`|H_LP - H_HP| = 1`) signals stay
 * completely flat across the crossover with zero notch or +3 dB bump.
 *
 * Toggling mid-playback crossfades dry/wet over [RAMP_DURATION_SEC] so there
 * is no audible click/pop. Mono inputs return [AudioProcessor.AudioFormat.NOT_SET]
 * from [onConfigure] so Media3 bypasses the processor with zero buffer copies.
 */
@UnstableApi
class VocalReductionAudioProcessor(
    private val onInputChannelCountChanged: ((Int) -> Unit)? = null,
) : BaseAudioProcessor() {

    @Volatile
    private var vocalReductionEnabled = false

    @Volatile
    private var lastChannelCount = 0

    // Audio-thread-only processing state.
    private var lowPass: ThirdOrderButterworth? = null
    private var highPass: ThirdOrderButterworth? = null
    private var configuredSampleRate = 0
    private var currentMix = 0.0
    private var rampStep = 1.0
    private var hasProcessedAudio = false
    private var filtersPrimed = false

    val inputChannelCount: Int
        get() = lastChannelCount

    companion object {
        private const val TAG = "VocalReductionAudioProcessor"

        /**
         * Crossover between the kept bass (channel sum) and the cancelled
         * centre (channel difference). The lead vocal fundamental rarely sits
         * far below it, while kick and bass stay under it in most mixes.
         */
        internal const val CROSSOVER_HZ = 200.0

        // 0.5 keeps the bass sum at its original amplitude and side content
        // above the crossover at its per-channel amplitude.
        private const val OUTPUT_SCALE = 0.5

        // Short wet/dry crossfade to avoid clicks/pops on mid-playback toggles.
        internal const val RAMP_DURATION_SEC = 0.025

        // Linear up to 0.95 (-0.45 dBFS); smooth C1 tanh limiting above 0.95.
        private const val SOFT_CLIP_THRESHOLD = 0.95
    }

    /**
     * Enable or disable vocal reduction. Safe to call during playback: the
     * audio thread smoothly ramps wet/dry mix on the next input buffer.
     */
    @Synchronized
    fun setEnabled(enabled: Boolean) {
        if (vocalReductionEnabled != enabled) {
            Timber.tag(TAG).d("Vocal reduction %s", if (enabled) "enabled" else "disabled")
        }
        vocalReductionEnabled = enabled
    }

    fun isEnabled(): Boolean = vocalReductionEnabled

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val sampleRate = inputAudioFormat.sampleRate
        val channelCount = inputAudioFormat.channelCount
        val encoding = inputAudioFormat.encoding

        Timber.tag(TAG)
            .d("Configured: sampleRate=$sampleRate, channels=$channelCount, encoding=$encoding")

        // Validate BEFORE mutating any state so failed configurations never pollute state.
        if (encoding != C.ENCODING_PCM_16BIT ||
            channelCount !in 1..2 ||
            sampleRate <= 0 ||
            CROSSOVER_HZ >= sampleRate / 2.0
        ) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }

        // Mono input has no centre/side split; returning NOT_SET marks this
        // processor inactive so Media3 skips it with zero buffer copies.
        return if (channelCount == 1) {
            AudioProcessor.AudioFormat.NOT_SET
        } else {
            inputAudioFormat
        }
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        val sampleRate = inputAudioFormat.sampleRate
        val channelCount = inputAudioFormat.channelCount

        if (lastChannelCount != channelCount) {
            lastChannelCount = channelCount
            onInputChannelCountChanged?.invoke(channelCount)
        }

        if (channelCount == 2 && sampleRate > 0) {
            if (configuredSampleRate != sampleRate || lowPass == null || highPass == null) {
                lowPass = ThirdOrderButterworth.lowPass(CROSSOVER_HZ, sampleRate)
                highPass = ThirdOrderButterworth.highPass(CROSSOVER_HZ, sampleRate)
                configuredSampleRate = sampleRate
            } else {
                lowPass?.reset()
                highPass?.reset()
            }
            rampStep = 1.0 / (sampleRate * RAMP_DURATION_SEC).coerceAtLeast(1.0)
        } else {
            lowPass?.reset()
            highPass?.reset()
        }

        // Snap to target on fresh stream/seek so tracks start cleanly without leaking dry vocal.
        currentMix = if (vocalReductionEnabled) 1.0 else 0.0
        hasProcessedAudio = false
        filtersPrimed = false
    }

    override fun onReset() {
        lowPass = null
        highPass = null
        configuredSampleRate = 0
        currentMix = 0.0
        rampStep = 1.0
        hasProcessedAudio = false
        filtersPrimed = false
        if (lastChannelCount != 0) {
            lastChannelCount = 0
            onInputChannelCountChanged?.invoke(0)
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val inputSize = inputBuffer.remaining()
        if (inputSize == 0) return

        val targetMix = if (vocalReductionEnabled) 1.0 else 0.0
        if (!hasProcessedAudio) {
            currentMix = targetMix
            hasProcessedAudio = true
        }

        val lp = lowPass
        val hp = highPass
        if (inputAudioFormat.channelCount != 2 ||
            inputAudioFormat.encoding != C.ENCODING_PCM_16BIT ||
            lp == null ||
            hp == null ||
            (targetMix == 0.0 && currentMix == 0.0)
        ) {
            // Completely dry or unconfigured: pass through untouched and mark
            // filter history stale so the next enable starts from clean state.
            filtersPrimed = false
            val out = replaceOutputBuffer(inputSize)
            out.put(inputBuffer)
            out.flip()
            return
        }

        if (!filtersPrimed) {
            lp.reset()
            hp.reset()
            filtersPrimed = true
        }

        val out = replaceOutputBuffer(inputSize)
        processAudioBuffer16Bit(inputBuffer, out, lp, hp, targetMix)
        out.flip()
    }

    /**
     * Process interleaved 16-bit stereo PCM, smoothly blending dry `(L, R)`
     * with `wet = 0.5 * (lowPass3(L+R) + highPass3(L-R))`.
     */
    private fun processAudioBuffer16Bit(
        input: ByteBuffer,
        output: ByteBuffer,
        lp: ThirdOrderButterworth,
        hp: ThirdOrderButterworth,
        targetMix: Double,
    ) {
        val originalOrder = input.order()
        if (originalOrder != ByteOrder.LITTLE_ENDIAN) {
            input.order(ByteOrder.LITTLE_ENDIAN)
        }
        output.order(ByteOrder.LITTLE_ENDIAN)

        val frameCount = input.remaining() / 4 // 2 channels * 2 bytes per 16-bit sample
        val step = rampStep
        var mix = currentMix

        if (mix == 1.0 && targetMix == 1.0) {
            // Fast steady-state path when fully engaged.
            repeat(frameCount) {
                val left = input.getShort().toDouble() / 32768.0
                val right = input.getShort().toDouble() / 32768.0
                val wet = softClip(OUTPUT_SCALE * (lp.processSample(left + right) + hp.processSample(left - right)))
                val sample = (wet * 32768.0).roundToInt().coerceIn(-32768, 32767).toShort()
                output.putShort(sample)
                output.putShort(sample)
            }
        } else {
            repeat(frameCount) {
                if (mix < targetMix) {
                    mix = (mix + step).coerceAtMost(targetMix)
                } else if (mix > targetMix) {
                    mix = (mix - step).coerceAtLeast(targetMix)
                }

                val left = input.getShort().toDouble() / 32768.0
                val right = input.getShort().toDouble() / 32768.0
                val wet = OUTPUT_SCALE * (lp.processSample(left + right) + hp.processSample(left - right))

                val dryWeight = 1.0 - mix
                val outLeft = softClip(dryWeight * left + mix * wet)
                val outRight = softClip(dryWeight * right + mix * wet)

                output.putShort((outLeft * 32768.0).roundToInt().coerceIn(-32768, 32767).toShort())
                output.putShort((outRight * 32768.0).roundToInt().coerceIn(-32768, 32767).toShort())
            }
        }

        currentMix = mix
        if (originalOrder != ByteOrder.LITTLE_ENDIAN) {
            input.order(originalOrder)
        }
    }

    private fun softClip(sample: Double): Double {
        val absSample = abs(sample)
        if (absSample <= SOFT_CLIP_THRESHOLD) return sample
        val headroom = 1.0 - SOFT_CLIP_THRESHOLD
        val shaped = SOFT_CLIP_THRESHOLD + headroom * tanh((absSample - SOFT_CLIP_THRESHOLD) / headroom)
        return if (sample >= 0.0) shaped else -shaped
    }
}

/**
 * 3rd-order Butterworth low-pass / high-pass filter realized as a pre-warped
 * bilinear cascade of a 1st-order section `(s + 1)` and a Q=1.0 2nd-order
 * section `(s^2 + s + 1)`.
 */
private class ThirdOrderButterworth private constructor(
    // 1st-order section
    private val f1b0: Double,
    private val f1b1: Double,
    private val f1a1: Double,
    // 2nd-order section (Q = 1.0)
    private val f2b0: Double,
    private val f2b1: Double,
    private val f2b2: Double,
    private val f2a1: Double,
    private val f2a2: Double,
) {
    private var s1x1 = 0.0
    private var s1y1 = 0.0

    private var s2x1 = 0.0
    private var s2x2 = 0.0
    private var s2y1 = 0.0
    private var s2y2 = 0.0

    fun processSample(x: Double): Double {
        val y1 = f1b0 * x + f1b1 * s1x1 - f1a1 * s1y1
        s1x1 = x
        s1y1 = y1

        val y2 = f2b0 * y1 + f2b1 * s2x1 + f2b2 * s2x2 - f2a1 * s2y1 - f2a2 * s2y2
        s2x2 = s2x1
        s2x1 = y1
        s2y2 = s2y1
        s2y1 = y2
        return y2
    }

    fun reset() {
        s1x1 = 0.0
        s1y1 = 0.0
        s2x1 = 0.0
        s2x2 = 0.0
        s2y1 = 0.0
        s2y2 = 0.0
    }

    companion object {
        fun lowPass(frequencyHz: Double, sampleRate: Int): ThirdOrderButterworth {
            val k = tan(PI * frequencyHz / sampleRate)
            val k2 = k * k

            // 1st-order LP: K(1 + z^-1) / ((1 + K) + (K - 1)z^-1)
            val d1 = 1.0 + k
            val f1b = k / d1
            val f1a1 = (k - 1.0) / d1

            // 2nd-order LP (Q = 1.0): K^2(1 + 2z^-1 + z^-2) / ((1 + K + K^2) + 2(K^2 - 1)z^-1 + (1 - K + K^2)z^-2)
            val d2 = 1.0 + k + k2
            val f2b0 = k2 / d2
            val f2b1 = (2.0 * k2) / d2
            val f2b2 = k2 / d2
            val f2a1 = (2.0 * (k2 - 1.0)) / d2
            val f2a2 = (1.0 - k + k2) / d2

            return ThirdOrderButterworth(
                f1b0 = f1b,
                f1b1 = f1b,
                f1a1 = f1a1,
                f2b0 = f2b0,
                f2b1 = f2b1,
                f2b2 = f2b2,
                f2a1 = f2a1,
                f2a2 = f2a2,
            )
        }

        fun highPass(frequencyHz: Double, sampleRate: Int): ThirdOrderButterworth {
            val k = tan(PI * frequencyHz / sampleRate)
            val k2 = k * k

            // 1st-order HP: (1 - z^-1) / ((1 + K) + (K - 1)z^-1)
            val d1 = 1.0 + k
            val f1b = 1.0 / d1
            val f1a1 = (k - 1.0) / d1

            // 2nd-order HP (Q = 1.0): (1 - 2z^-1 + z^-2) / ((1 + K + K^2) + 2(K^2 - 1)z^-1 + (1 - K + K^2)z^-2)
            val d2 = 1.0 + k + k2
            val f2b0 = 1.0 / d2
            val f2b1 = -2.0 / d2
            val f2b2 = 1.0 / d2
            val f2a1 = (2.0 * (k2 - 1.0)) / d2
            val f2a2 = (1.0 - k + k2) / d2

            return ThirdOrderButterworth(
                f1b0 = f1b,
                f1b1 = -f1b,
                f1a1 = f1a1,
                f2b0 = f2b0,
                f2b1 = f2b1,
                f2b2 = f2b2,
                f2a1 = f2a1,
                f2a2 = f2a2,
            )
        }
    }
}
