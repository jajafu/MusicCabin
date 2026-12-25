/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 *
 * Adaptive jitter buffer for wireless microphone audio streams, adapted from
 * KeyUp's `crates/kara-audio/src/external.rs` (MIT OR Apache-2.0).
 */

package com.metrolist.music.mic

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong

internal data class JitterBufferStats(
    val latencyMs: Float,
    val jitterMs: Float,
    val concealedMs: Double,
    val latePackets: Long,
)

/**
 * Thread-safe adaptive jitter buffer for a single wireless microphone stream.
 *
 * The network thread calls [push] as UDP packets arrive (potentially out of order or delayed).
 * The mixer thread calls [read] at a steady 10 ms cadence to pull mono float samples resampled
 * to [outputSampleRate].
 */
internal class WirelessMicJitterBuffer(
    private val outputSampleRate: Int = WirelessMicConstants.TARGET_SAMPLE_RATE,
    private val minDelayMs: Double = 20.0,
    private val maxDelayMs: Double = WirelessMicConstants.MAX_JITTER_MS,
) {
    private data class Slot(val slotId: Long, var earliestMs: Double, var latestMs: Double)

    private val lock = Any()

    // Ring buffer of 400 ms at outputSampleRate (ample for 150 ms max jitter + resync headroom).
    private val capacity: Int = (outputSampleRate * 0.45).toInt()
    private val ring = FloatArray(capacity)
    private val valid = BooleanArray(capacity)

    private var sourceSampleRate: Int = outputSampleRate
    private var initialized = false
    private var hasPlayedAudio = false
    private var readCursor: Long = 0L
    private var highestWritten: Long = 0L
    private var lastSample: Float = 0f

    // Sliding 8 s lateness tracker (80 slots of 100 ms each), matching KeyUp external.rs.
    private val slots = ArrayDeque<Slot>()
    private var currentJitterMs: Double = 0.0
    private var latestCaptureOffsetMs: Double = Double.NaN
    private var lastArrivalMs: Double = 0.0

    private var totalConcealedMs: Double = 0.0
    private var latePacketCount: Long = 0L
    private var consecutivePartialLate: Int = 0
    private var estimatedLatencyMs: Float = minDelayMs.toFloat()

    // Simple smooth noise gate envelope for the mixer thread.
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
            if (sampleRate != sourceSampleRate) {
                resetLocked(sampleRate)
            }
            lastArrivalMs = arrivalHostMs

            val packetDurationMs = sampleCount * 1000.0 / sampleRate
            val sample0ArrivalMs = arrivalHostMs - (sampleIndex.toDouble() * 1000.0 / sampleRate)
            if (captureAtHostMs.isFinite()) {
                latestCaptureOffsetMs = arrivalHostMs - captureAtHostMs
            }

            updateJitterWindowLocked(arrivalHostMs, sample0ArrivalMs)

            // Convert source sample index to output sample rate index without boundary rounding gaps.
            val ratio = outputSampleRate.toDouble() / sampleRate.toDouble()
            val outStart = (sampleIndex * ratio).roundToLong()
            val outEnd = ((sampleIndex + sampleCount) * ratio).roundToLong()
            val outCount = max(1, (outEnd - outStart).toInt())

            val targetBufferSamples = ((minDelayMs + currentJitterMs).coerceIn(minDelayMs, maxDelayMs) * outputSampleRate / 1000.0).roundToLong()

            if (!initialized) {
                readCursor = outStart - targetBufferSamples
                highestWritten = outStart + outCount
                hasPlayedAudio = false
                consecutivePartialLate = 0
                initialized = true
            } else {
                val gapAhead = outStart - readCursor
                val isNewLiveStreamPacket = outEnd > highestWritten
                if (gapAhead > capacity - outCount || (isNewLiveStreamPacket && gapAhead < -capacity)) {
                    // Live stream jumped beyond ring capacity (e.g. long stall): snap cleanly,
                    // while ignoring severely delayed old out-of-order packets.
                    valid.fill(false)
                    readCursor = outStart - targetBufferSamples
                    highestWritten = outStart + outCount
                    hasPlayedAudio = false
                    consecutivePartialLate = 0
                    slots.clear()
                } else if (isNewLiveStreamPacket && outEnd <= readCursor) {
                    // readCursor overtook the live stream (sender capture stall, clock drift, or
                    // jitter spike beyond current buffer). Re-anchor behind this packet using the
                    // current adaptive target delay instead of dropping all future audio.
                    latePacketCount++
                    valid.fill(false)
                    readCursor = outStart - targetBufferSamples
                    highestWritten = outStart + outCount
                    consecutivePartialLate = 0
                } else if (isNewLiveStreamPacket && outStart < readCursor) {
                    // Sustained partial negative overlap on live packets: rebuild target cushion.
                    if (++consecutivePartialLate >= 2) {
                        valid.fill(false)
                        readCursor = outStart - targetBufferSamples
                        highestWritten = outStart + outCount
                        consecutivePartialLate = 0
                    }
                } else {
                    consecutivePartialLate = 0
                }
            }

            if (outStart + outCount <= readCursor) {
                latePacketCount++
                return
            }

            var lastWrittenExclusive = highestWritten
            for (i in 0 until outCount) {
                val targetIndex = outStart + i
                if (targetIndex < readCursor) continue
                if (targetIndex - readCursor >= capacity) break
                val srcPos = if (sampleRate == outputSampleRate) {
                    i.toDouble()
                } else {
                    (i.toDouble() / ratio).coerceIn(0.0, (sampleCount - 1).toDouble())
                }
                val lo = srcPos.toInt()
                val hi = min(lo + 1, sampleCount - 1)
                val frac = (srcPos - lo).toFloat()
                val sample = ((samples[lo] * (1f - frac)) + (samples[hi] * frac)) / 32768f

                val slotIdx = floorMod(targetIndex, capacity)
                ring[slotIdx] = sample
                valid[slotIdx] = true
                if (targetIndex + 1 > lastWrittenExclusive) {
                    lastWrittenExclusive = targetIndex + 1
                }
            }
            highestWritten = lastWrittenExclusive

            val bufferedMs = ((highestWritten - readCursor).coerceAtLeast(0L) * 1000.0 / outputSampleRate)
            // latestCaptureOffsetMs = arrivalHostMs - captureAtHostMs already includes packetDurationMs,
            // and bufferedMs (highestWritten - readCursor) also spans this packet, so subtract packetDurationMs
            // once to avoid double-counting a frame duration.
            val networkOneWay = if (latestCaptureOffsetMs.isFinite() && latestCaptureOffsetMs in 0.0..400.0) {
                (latestCaptureOffsetMs - packetDurationMs).coerceAtLeast(0.0)
            } else {
                0.0
            }
            estimatedLatencyMs = (networkOneWay + bufferedMs).toFloat().coerceIn(0f, 1000f)
        }
    }

    /**
     * Reads [count] mono float samples into [out].
     * Applies optional lightweight noise gate when [noiseGateEnabled] is true.
     * Returns true if any non-concealed audio was available.
     */
    fun read(
        out: FloatArray,
        count: Int,
        noiseGateEnabled: Boolean = false,
        gateThresholdDb: Float = -46f,
    ): Boolean {
        var hadRealAudio = false
        synchronized(lock) {
            if (!initialized) {
                out.fill(0f, 0, count)
                return false
            }

            // Gently trim excess buffer if drift or burst pushed queued audio above target + 35 ms.
            val targetDelayMs = (minDelayMs + currentJitterMs + 10.0).coerceIn(minDelayMs, maxDelayMs)
            val maxBufferedSamples = ((targetDelayMs + 35.0) * outputSampleRate / 1000.0).roundToLong()
            val queued = highestWritten - readCursor
            if (queued > maxBufferedSamples) {
                val skip = (queued - ((targetDelayMs * outputSampleRate / 1000.0).roundToLong())).coerceAtMost(queued)
                for (s in 0 until skip) {
                    valid[floorMod(readCursor + s, capacity)] = false
                }
                readCursor += skip
            }

            var missingSamples = 0
            for (i in 0 until count) {
                val idx = floorMod(readCursor, capacity)
                if (valid[idx]) {
                    val sample = ring[idx]
                    valid[idx] = false
                    out[i] = sample
                    lastSample = sample
                    hadRealAudio = true
                    hasPlayedAudio = true
                } else {
                    // Smooth fade-to-zero packet loss concealment avoids harsh clicks.
                    lastSample *= 0.96f
                    out[i] = lastSample
                    // Do not count initial pre-roll silence before the first real sample as packet loss.
                    if (hasPlayedAudio) {
                        missingSamples++
                    }
                }
                readCursor++
            }
            if (missingSamples > 0) {
                totalConcealedMs += (missingSamples * 1000.0) / outputSampleRate
            }
        }

        if (!noiseGateEnabled) {
            gateGain = 1f
            gateEnvelope = 0f
        } else if (hadRealAudio) {
            applyNoiseGate(out, count, gateThresholdDb)
        } else {
            // Preserve gate attenuation across brief concealment so road noise does not burst through.
            for (i in 0 until count) {
                out[i] *= gateGain
            }
        }
        return hadRealAudio
    }

    fun stats(): JitterBufferStats = synchronized(lock) {
        JitterBufferStats(
            latencyMs = estimatedLatencyMs,
            jitterMs = currentJitterMs.toFloat(),
            concealedMs = totalConcealedMs,
            latePackets = latePacketCount,
        )
    }

    fun lastArrivalMs(): Double = synchronized(lock) { lastArrivalMs }

    private fun updateJitterWindowLocked(arrivalMs: Double, sample0ArrivalMs: Double) {
        val slotId = (arrivalMs / 100.0).toLong()
        val last = slots.lastOrNull()
        if (last != null && last.slotId == slotId) {
            if (sample0ArrivalMs < last.earliestMs) last.earliestMs = sample0ArrivalMs
            if (sample0ArrivalMs > last.latestMs) last.latestMs = sample0ArrivalMs
        } else {
            slots.addLast(Slot(slotId, sample0ArrivalMs, sample0ArrivalMs))
        }
        while (slots.size > 80 || (slots.isNotEmpty() && slotId - slots.first().slotId >= 80)) {
            slots.removeFirst()
        }
        var earliest = Double.POSITIVE_INFINITY
        var latest = Double.NEGATIVE_INFINITY
        for (slot in slots) {
            if (slot.earliestMs < earliest) earliest = slot.earliestMs
            if (slot.latestMs > latest) latest = slot.latestMs
        }
        currentJitterMs = if (latest >= earliest) {
            (latest - earliest).coerceIn(0.0, maxDelayMs)
        } else {
            0.0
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
            val targetGain = if (env >= threshold) 1f else 0.06f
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

    private fun resetLocked(newRate: Int) {
        sourceSampleRate = newRate
        initialized = false
        hasPlayedAudio = false
        readCursor = 0L
        highestWritten = 0L
        lastSample = 0f
        valid.fill(false)
        slots.clear()
        currentJitterMs = 0.0
        consecutivePartialLate = 0
        latestCaptureOffsetMs = Double.NaN
    }

    private fun floorMod(value: Long, mod: Int): Int {
        val r = (value % mod).toInt()
        return if (r < 0) r + mod else r
    }
}
