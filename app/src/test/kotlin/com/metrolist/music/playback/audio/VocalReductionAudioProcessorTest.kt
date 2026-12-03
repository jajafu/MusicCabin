package com.metrolist.music.playback.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class VocalReductionAudioProcessorTest {

    private val sampleRate = 48_000

    @Test
    fun `centre panned tone above the crossover is cancelled`() {
        val processor = stereoProcessor(enabled = true)
        val input = stereoSine(frequencyHz = 1_000.0, frames = sampleRate / 2, invertRight = false)
        val inRms = rms(input)
        val outRms = rms(drain(processor, input))

        // 3rd-order 200 Hz Butterworth rejects 1 kHz by >40 dB in the low-pass path.
        assertTrue("expected outRms=$outRms to be far below inRms=$inRms", outRms < 0.05 * inRms)
    }

    @Test
    fun `side tone above the crossover survives`() {
        val processor = stereoProcessor(enabled = true)
        val input = stereoSine(frequencyHz = 1_000.0, frames = sampleRate / 2, invertRight = true)
        val inRms = rms(input)
        val outRms = rms(drain(processor, input))

        assertTrue("expected outRms=$outRms to stay near inRms=$inRms", outRms > 0.9 * inRms)
    }

    @Test
    fun `centre panned bass below the crossover is preserved at original amplitude`() {
        val processor = stereoProcessor(enabled = true)
        val input = stereoSine(frequencyHz = 60.0, frames = sampleRate / 2, invertRight = false)
        val inRms = rms(input)
        val output = drain(processor, input)
        val outRms = rms(output)

        // Two-sided on purpose: a wrong OUTPUT_SCALE (bass doubled or halved)
        // must fail this test, not only a missing low-pass.
        assertEquals("expected outRms=$outRms to stay near inRms=$inRms", inRms, outRms, 0.1 * inRms)

        // Both output channels always carry the same sample in steady-state wet mode.
        while (output.hasRemaining()) {
            val left = output.getShort()
            val right = output.getShort()
            assertEquals(left.toInt(), right.toInt())
        }
    }

    @Test
    fun `hard panned left and right tones at crossover stay flat and symmetric`() {
        val leftProcessor = stereoProcessor(enabled = true)
        val rightProcessor = stereoProcessor(enabled = true)
        val frames = sampleRate // 1 second so steady-state dominates
        val leftInput = hardPannedSine(frequencyHz = VocalReductionAudioProcessor.CROSSOVER_HZ, frames = frames, leftChannel = true)
        val rightInput = hardPannedSine(frequencyHz = VocalReductionAudioProcessor.CROSSOVER_HZ, frames = frames, leftChannel = false)

        val inRms = rms(leftInput)
        // Skip first 50 ms of filter startup transient before measuring steady-state magnitude.
        val skipBytes = (sampleRate / 20) * 4
        val leftOut = drain(leftProcessor, leftInput).apply { position(skipBytes) }
        val rightOut = drain(rightProcessor, rightInput).apply { position(skipBytes) }

        val leftOutRms = rms(leftOut)
        val rightOutRms = rms(rightOut)
        // For hard-panned input (one channel = A*sin, other = 0), interleaved inRms = A/2.
        // With |H_LP3 ± H_HP3| = 1.0, both output channels carry 0.5*A*sin, so outRms = inRms / sqrt(2).
        val expectedRms = inRms / sqrt(2.0)

        assertEquals("hard-left at 200 Hz must not notch", expectedRms, leftOutRms, 0.03 * inRms)
        assertEquals("hard-right at 200 Hz must not boost", expectedRms, rightOutRms, 0.03 * inRms)
        assertEquals("hard-left and hard-right must be symmetric", leftOutRms, rightOutRms, 0.01 * inRms)
    }

    @Test
    fun `mono input marks processor inactive and reports mono channel count`() {
        var reportedChannels = -1
        val processor = VocalReductionAudioProcessor { reportedChannels = it }
        val outputFormat = processor.configure(AudioProcessor.AudioFormat(sampleRate, 1, C.ENCODING_PCM_16BIT))
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        processor.setEnabled(true)

        assertEquals(AudioProcessor.AudioFormat.NOT_SET, outputFormat)
        assertFalse("mono input should mark processor inactive for zero-copy bypass", processor.isActive)
        assertEquals(1, reportedChannels)
        assertEquals(1, processor.inputChannelCount)
    }

    @Test
    fun `disabled processor passes through untouched`() {
        val processor = stereoProcessor(enabled = false)
        val input = stereoSine(frequencyHz = 1_000.0, frames = sampleRate / 4, invertRight = false)
        val inRms = rms(input)
        val outRms = rms(drain(processor, input))

        assertEquals(inRms, outRms, 1e-9)
    }

    @Test
    fun `flush drops filter state so silence stays silent`() {
        val processor = stereoProcessor(enabled = true)
        processor.queueInput(stereoSine(frequencyHz = 1_000.0, frames = sampleRate / 2, invertRight = false))
        processor.getOutput()
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)

        val silence = ByteBuffer
            .allocateDirect(480 * 4)
            .order(ByteOrder.LITTLE_ENDIAN)
        val output = drain(processor, silence)

        assertEquals(480 * 2, output.remaining() / 2)
        while (output.hasRemaining()) {
            assertEquals(0, output.getShort().toInt())
        }
    }

    @Test
    fun `re-enabling after ramp-out drops stale filter history`() {
        val processor = stereoProcessor(enabled = true)
        processor.queueInput(stereoSine(frequencyHz = 1_000.0, frames = sampleRate / 2, invertRight = false))
        processor.getOutput()

        // Disable and drain past the 25 ms fade-out ramp, then pass an idle dry buffer
        // so the processor transitions into passthrough and marks filter history stale.
        processor.setEnabled(false)
        val fadeOutSilence = ByteBuffer
            .allocateDirect((sampleRate / 20) * 4) // 50 ms > 25 ms ramp
            .order(ByteOrder.LITTLE_ENDIAN)
        drain(processor, fadeOutSilence)

        val idleSilence = ByteBuffer
            .allocateDirect(480 * 4)
            .order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(480 * 2, drain(processor, idleSilence).remaining() / 2)

        // Re-enabling must not let pre-disable filter state ring into the new session.
        processor.setEnabled(true)
        val silenceAfterReEnable = ByteBuffer
            .allocateDirect(480 * 4)
            .order(ByteOrder.LITTLE_ENDIAN)
        val output = drain(processor, silenceAfterReEnable)

        assertEquals(480 * 2, output.remaining() / 2)
        while (output.hasRemaining()) {
            assertEquals(0, output.getShort().toInt())
        }
    }

    @Test
    fun `toggling mid-playback crossfades smoothly without step discontinuity`() {
        val processor = stereoProcessor(enabled = false)
        // Continuous 1 kHz centre-panned tone across 3 consecutive chunks.
        val chunkFrames = sampleRate / 10 // 100 ms per chunk
        val chunk1 = stereoSine(frequencyHz = 1_000.0, frames = chunkFrames, invertRight = false, startFrame = 0)
        val out1 = copyShorts(drain(processor, chunk1))

        // Toggle ON mid-stream.
        processor.setEnabled(true)
        val chunk2 = stereoSine(frequencyHz = 1_000.0, frames = chunkFrames, invertRight = false, startFrame = chunkFrames)
        val out2 = copyShorts(drain(processor, chunk2))

        // Boundary step between last sample of chunk1 and first sample of chunk2 must stay small
        // (1 kHz sine at 48 kHz with 0.5 amplitude has max natural per-sample delta ~2140).
        val enableBoundaryDeltaL = abs(out2[0].toInt() - out1[out1.size - 2].toInt())
        val enableBoundaryDeltaR = abs(out2[1].toInt() - out1[out1.size - 1].toInt())
        assertTrue("expected smooth enable boundary L delta=$enableBoundaryDeltaL", enableBoundaryDeltaL < 2_600)
        assertTrue("expected smooth enable boundary R delta=$enableBoundaryDeltaR", enableBoundaryDeltaR < 2_600)

        // Tail of chunk2 (after the 25 ms ramp) should be fully cancelled.
        val tailStart = (chunkFrames / 2) * 2
        val tailRms = rmsShorts(out2, tailStart, out2.size)
        val dryRms = rmsShorts(out1, 0, out1.size)
        assertTrue("expected tailRms=$tailRms to be cancelled vs dryRms=$dryRms", tailRms < 0.05 * dryRms)

        // Toggle OFF mid-stream.
        processor.setEnabled(false)
        val chunk3 = stereoSine(frequencyHz = 1_000.0, frames = chunkFrames, invertRight = false, startFrame = chunkFrames * 2)
        val out3 = copyShorts(drain(processor, chunk3))

        val disableBoundaryDeltaL = abs(out3[0].toInt() - out2[out2.size - 2].toInt())
        val disableBoundaryDeltaR = abs(out3[1].toInt() - out2[out2.size - 1].toInt())
        assertTrue("expected smooth disable boundary L delta=$disableBoundaryDeltaL", disableBoundaryDeltaL < 1_000)
        assertTrue("expected smooth disable boundary R delta=$disableBoundaryDeltaR", disableBoundaryDeltaR < 1_000)

        // Tail of chunk3 should return to original dry RMS.
        val recoveredRms = rmsShorts(out3, tailStart, out3.size)
        assertEquals(dryRms, recoveredRms, 0.05 * dryRms)
    }

    @Test
    fun `invalid audio formats are rejected without corrupting state`() {
        val processor = stereoProcessor(enabled = true)

        val invalidFormats = listOf(
            AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_FLOAT),
            AudioProcessor.AudioFormat(sampleRate, 6, C.ENCODING_PCM_16BIT),
            AudioProcessor.AudioFormat(0, 2, C.ENCODING_PCM_16BIT),
            AudioProcessor.AudioFormat(300, 2, C.ENCODING_PCM_16BIT), // Nyquist <= 200 Hz crossover
        )
        for (format in invalidFormats) {
            var thrown: AudioProcessor.UnhandledAudioFormatException? = null
            try {
                processor.configure(format)
            } catch (e: AudioProcessor.UnhandledAudioFormatException) {
                thrown = e
            }
            if (thrown == null) {
                fail("expected UnhandledAudioFormatException for $format")
            }
        }

        // Prior valid stereo configuration must remain intact.
        assertEquals(2, processor.inputChannelCount)
        assertTrue(processor.isActive)
        val input = stereoSine(frequencyHz = 1_000.0, frames = 480, invertRight = false)
        assertEquals(480 * 4, drain(processor, input).remaining())
    }

    @Test
    fun `full scale peaks are soft clipped without integer wraparound`() {
        val processor = stereoProcessor(enabled = true)
        val frames = 1_024
        val input = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.LITTLE_ENDIAN).apply {
            repeat(frames) {
                // Constant max-positive stereo DC (+1.0 on L and R) exercises full-scale output.
                putShort(Short.MAX_VALUE)
                putShort(Short.MAX_VALUE)
            }
            flip()
        }
        val output = drain(processor, input)
        // Skip first few samples of filter rise; steady-state output must stay positive and never wrap negative.
        output.position(256 * 4)
        while (output.hasRemaining()) {
            val sample = output.getShort().toInt()
            assertTrue("expected non-negative sample without wraparound, got $sample", sample > 28_000)
        }
    }

    @Test
    fun `queue end of stream reports ended once drained`() {
        val processor = stereoProcessor(enabled = true)
        processor.queueInput(stereoSine(frequencyHz = 1_000.0, frames = 480, invertRight = false))
        processor.getOutput()

        processor.queueEndOfStream()
        assertTrue(processor.isEnded)
    }

    @Test
    fun `reset clears channel count and notifies listener`() {
        val events = mutableListOf<Int>()
        val processor = VocalReductionAudioProcessor { events.add(it) }
        processor.configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_16BIT))
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        processor.reset()

        assertEquals(listOf(2, 0), events)
        assertEquals(0, processor.inputChannelCount)
    }

    private fun stereoProcessor(enabled: Boolean): VocalReductionAudioProcessor =
        VocalReductionAudioProcessor().apply {
            setEnabled(enabled)
            configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_16BIT))
            flush(AudioProcessor.StreamMetadata.DEFAULT)
        }

    private fun drain(
        processor: VocalReductionAudioProcessor,
        input: ByteBuffer,
    ): ByteBuffer {
        processor.queueInput(input)
        return processor.getOutput()
    }

    /** Interleaved stereo sine with amplitude 0.5; the right channel is inverted for side content. */
    private fun stereoSine(
        frequencyHz: Double,
        frames: Int,
        invertRight: Boolean,
        startFrame: Int = 0,
    ): ByteBuffer =
        ByteBuffer.allocateDirect(frames * 4)
            .order(ByteOrder.LITTLE_ENDIAN)
            .apply {
                repeat(frames) { i ->
                    val value = (sin(2.0 * PI * frequencyHz * (startFrame + i) / sampleRate) * 0.5 * 32767.0).toInt().toShort()
                    val right = if (invertRight) (-value.toInt()).toShort() else value
                    putShort(value)
                    putShort(right)
                }
                flip()
            }

    /** Interleaved stereo sine present only on either left or right channel. */
    private fun hardPannedSine(
        frequencyHz: Double,
        frames: Int,
        leftChannel: Boolean,
    ): ByteBuffer =
        ByteBuffer.allocateDirect(frames * 4)
            .order(ByteOrder.LITTLE_ENDIAN)
            .apply {
                repeat(frames) { i ->
                    val value = (sin(2.0 * PI * frequencyHz * i / sampleRate) * 0.5 * 32767.0).toInt().toShort()
                    if (leftChannel) {
                        putShort(value)
                        putShort(0)
                    } else {
                        putShort(0)
                        putShort(value)
                    }
                }
                flip()
            }

    private fun copyShorts(buffer: ByteBuffer): ShortArray {
        val view = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        return ShortArray(view.remaining() / 2) { view.getShort() }
    }

    private fun rmsShorts(samples: ShortArray, start: Int, end: Int): Double {
        var sumSquares = 0.0
        var count = 0
        for (i in start until end) {
            val value = samples[i].toDouble() / 32768.0
            sumSquares += value * value
            count++
        }
        return if (count == 0) 0.0 else sqrt(sumSquares / count)
    }

    /** Non-consuming RMS: reads a copy, restoring the byte order that duplicate() drops. */
    private fun rms(buffer: ByteBuffer): Double {
        val view = buffer.duplicate()
        view.order(buffer.order())
        var sumSquares = 0.0
        var count = 0
        while (view.hasRemaining()) {
            val value = view.getShort().toDouble() / 32768.0
            sumSquares += value * value
            count++
        }
        return if (count == 0) 0.0 else sqrt(sumSquares / count)
    }
}
