/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.mic

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Zero-latency single-sideband (+5 Hz) acoustic feedback frequency shifter.
 *
 * Uses Olli Niemitalo's 8-pole (4 + 4) dual all-pass Hilbert transformer:
 *   H_i(z) = (a_i^2 - z^-2) / (1 - a_i^2 * z^-2)
 * with a 1-sample delay on path A, achieving 90.0° ± 0.7° quadrature accuracy across
 * ~20 Hz–20 kHz, followed by single-sideband upper modulation:
 *   y[n] = I[n] * cos(w*n) - Q[n] * sin(w*n)
 *
 * Shifting by +5 Hz breaks fixed-frequency room/cabin feedback loops (providing roughly
 * 6–10 dB extra gain-before-feedback in close-range speaker/phone scenarios) while
 * remaining nearly imperceptible for casual KTV singing.
 */
internal class WirelessMicFrequencyShifter(
    private val sampleRate: Int = WirelessMicConstants.TARGET_SAMPLE_RATE,
    private val shiftHz: Float = DEFAULT_SHIFT_HZ,
) {
    private class AllPass2(coeff: Float) {
        private val c = coeff * coeff
        private var x1 = 0f
        private var x2 = 0f
        private var y1 = 0f
        private var y2 = 0f

        fun process(x: Float): Float {
            // H(z) = (c - z^-2) / (1 - c * z^-2)
            val y = flushDenormal(c * (x + y2) - x2)
            x2 = x1
            x1 = x
            y2 = y1
            y1 = y
            return y
        }

        fun reset() {
            x1 = 0f
            x2 = 0f
            y1 = 0f
            y2 = 0f
        }
    }

    // Olli Niemitalo 8-pole (4 + 4) Hilbert all-pass coefficients (squared inside AllPass2).
    // Path A with 1-sample delay lags Path B by 90° ± 0.7° across the full audio band.
    private val pathA = arrayOf(
        AllPass2(0.6923878f),
        AllPass2(0.93606543f),
        AllPass2(0.98822952f),
        AllPass2(0.99874885f),
    )
    private val pathB = arrayOf(
        AllPass2(0.40219212f),
        AllPass2(0.85617109f),
        AllPass2(0.97229095f),
        AllPass2(0.99528848f),
    )

    private var pathADelay = 0f
    private var phase = 0.0
    private val phaseStep = 2.0 * PI * shiftHz / sampleRate
    private val smoothCoeff = exp(-1.0 / (sampleRate * 0.015)).toFloat()
    private var currentMix = 1f

    @Volatile
    var enabled: Boolean = true

    fun reset() {
        pathA.forEach { it.reset() }
        pathB.forEach { it.reset() }
        pathADelay = 0f
        phase = 0.0
        currentMix = if (enabled) 1f else 0f
    }

    fun processInPlace(samples: FloatArray, count: Int) {
        val targetMix = if (enabled) 1f else 0f
        if (targetMix == 0f && currentMix < 1e-4f) {
            currentMix = 0f
            return
        }
        val smooth = smoothCoeff
        val oneMinusSmooth = 1f - smooth
        var mix = currentMix
        var phi = phase
        val step = phaseStep

        for (i in 0 until count) {
            val x = samples[i]
            var a = x
            for (s in pathA) a = s.process(a)
            val q = pathADelay
            pathADelay = a

            var b = x
            for (s in pathB) b = s.process(b)

            // b (I) leads q (Q) by 90 deg -> I*cos(phi) - Q*sin(phi) shifts upward by +shiftHz
            val shifted = (b * cos(phi) - q * sin(phi)).toFloat()
            phi += step
            if (phi >= TWO_PI) phi -= TWO_PI

            mix = mix * smooth + targetMix * oneMinusSmooth
            samples[i] = x * (1f - mix) + shifted * mix
        }

        currentMix = flushDenormal(mix)
        phase = phi
    }

    companion object {
        const val DEFAULT_SHIFT_HZ = 5.0f
        private const val TWO_PI = 2.0 * PI

        private fun flushDenormal(v: Float): Float = if (abs(v) < 1e-15f) 0f else v
    }
}
