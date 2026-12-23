package com.metrolist.music.utils

import com.metrolist.innertube.models.response.PlayerResponse
import com.metrolist.music.constants.MusicVideoQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YTPlayerUtilsVideoFormatTest {
    private fun format(
        itag: Int,
        mimeType: String,
        width: Int?,
        height: Int?,
        fps: Int? = 30,
        bitrate: Int = 1_000_000,
        url: String? = "https://example.com/$itag",
    ) = PlayerResponse.StreamingData.Format(
        itag = itag,
        url = url,
        mimeType = mimeType,
        bitrate = bitrate,
        width = width,
        height = height,
        contentLength = 1_000_000,
        quality = "hd360",
        fps = fps,
        qualityLabel = height?.let { "${it}p" },
        averageBitrate = bitrate,
        audioQuality = null,
        approxDurationMs = "200000",
        audioSampleRate = null,
        audioChannels = null,
        loudnessDb = null,
        lastModified = null,
        signatureCipher = null,
        cipher = null,
        audioTrack = null,
    )

    @Test
    fun selectAdaptiveVideoFormat_ignoresAudioOnlyAndUnresolvedFormats() {
        val formats = listOf(
            format(itag = 140, mimeType = "audio/mp4", width = null, height = null),
            format(itag = 18, mimeType = "video/mp4", width = null, height = null),
        )

        assertNull(YTPlayerUtils.selectAdaptiveVideoFormat(formats, MusicVideoQuality.P480))
        assertNull(YTPlayerUtils.selectAdaptiveVideoFormat(emptyList(), MusicVideoQuality.P480))
    }

    @Test
    fun selectAdaptiveVideoFormat_respectsTargetQualityAndPrefersH264OverVp9AndAv1() {
        val adaptiveFormats = listOf(
            format(itag = 399, mimeType = """video/mp4; codecs="av01.0.08M.08"""", width = 1920, height = 1080, bitrate = 2_500_000),
            format(itag = 248, mimeType = """video/webm; codecs="vp09.00.40.08"""", width = 1920, height = 1080, bitrate = 2_600_000),
            format(itag = 137, mimeType = """video/mp4; codecs="avc1.640028"""", width = 1920, height = 1080, bitrate = 2_400_000),
            format(itag = 398, mimeType = """video/mp4; codecs="av01.0.05M.08"""", width = 1280, height = 720, bitrate = 1_500_000),
            format(itag = 247, mimeType = """video/webm; codecs="vp09.00.31.08"""", width = 1280, height = 720, bitrate = 1_600_000),
            format(itag = 136, mimeType = """video/mp4; codecs="avc1.64001F"""", width = 1280, height = 720, bitrate = 1_400_000),
            format(itag = 397, mimeType = """video/mp4; codecs="av01.0.04M.08"""", width = 854, height = 480, bitrate = 800_000),
            format(itag = 244, mimeType = """video/webm; codecs="vp09.00.30.08"""", width = 854, height = 480, bitrate = 850_000),
            format(itag = 135, mimeType = """video/mp4; codecs="avc1.4D401F"""", width = 854, height = 480, bitrate = 750_000),
            format(itag = 140, mimeType = """audio/mp4; codecs="mp4a.40.2"""", width = null, height = null, bitrate = 128_000),
        )

        assertEquals(135, YTPlayerUtils.selectAdaptiveVideoFormat(adaptiveFormats, MusicVideoQuality.P480)?.itag)
        assertEquals(136, YTPlayerUtils.selectAdaptiveVideoFormat(adaptiveFormats, MusicVideoQuality.P720)?.itag)
        assertEquals(137, YTPlayerUtils.selectAdaptiveVideoFormat(adaptiveFormats, MusicVideoQuality.P1080)?.itag)
    }

    @Test
    fun selectAdaptiveVideoFormat_prefers30fpsOver60fpsAtSameResolution() {
        val adaptiveFormats = listOf(
            format(itag = 299, mimeType = """video/mp4; codecs="avc1.64002a"""", width = 1920, height = 1080, fps = 60, bitrate = 4_500_000),
            format(itag = 137, mimeType = """video/mp4; codecs="avc1.640028"""", width = 1920, height = 1080, fps = 30, bitrate = 2_400_000),
        )

        assertEquals(137, YTPlayerUtils.selectAdaptiveVideoFormat(adaptiveFormats, MusicVideoQuality.P1080)?.itag)
    }

    @Test
    fun selectAdaptiveVideoFormat_fallsBackDownwardWhenExactTargetHeightIsMissing() {
        val adaptiveFormats = listOf(
            format(itag = 137, mimeType = """video/mp4; codecs="avc1.640028"""", width = 1920, height = 1080),
            format(itag = 136, mimeType = """video/mp4; codecs="avc1.64001F"""", width = 1280, height = 720),
            format(itag = 134, mimeType = """video/mp4; codecs="avc1.4D401E"""", width = 640, height = 360),
        )

        assertEquals(134, YTPlayerUtils.selectAdaptiveVideoFormat(adaptiveFormats, MusicVideoQuality.P480)?.itag)
    }

    @Test
    fun selectAdaptiveVideoFormat_avoidsAv1EvenWhenAv1MatchesTargetCloser() {
        val adaptiveFormats = listOf(
            format(itag = 397, mimeType = """video/mp4; codecs="av01.0.04M.08"""", width = 854, height = 480),
            format(itag = 134, mimeType = """video/mp4; codecs="avc1.4D401E"""", width = 640, height = 360),
        )

        assertEquals(134, YTPlayerUtils.selectAdaptiveVideoFormat(adaptiveFormats, MusicVideoQuality.P480)?.itag)
    }

    @Test
    fun selectAdaptiveVideoFormat_handlesVerticalVideoByShortEdge() {
        val adaptiveFormats = listOf(
            format(itag = 137, mimeType = """video/mp4; codecs="avc1.640028"""", width = 1080, height = 1920),
            format(itag = 136, mimeType = """video/mp4; codecs="avc1.64001F"""", width = 720, height = 1280),
            format(itag = 135, mimeType = """video/mp4; codecs="avc1.4D401F"""", width = 480, height = 854),
        )

        assertEquals(136, YTPlayerUtils.selectAdaptiveVideoFormat(adaptiveFormats, MusicVideoQuality.P720)?.itag)
    }

    @Test
    fun availableVideoQualities_omitsUnavailableHigherTiers() {
        val sdOnly = listOf(
            format(itag = 135, mimeType = """video/mp4; codecs="avc1.4D401F"""", width = 854, height = 480),
            format(itag = 134, mimeType = """video/mp4; codecs="avc1.4D401E"""", width = 640, height = 360),
        )
        assertEquals(listOf(MusicVideoQuality.P480), YTPlayerUtils.availableVideoQualities(sdOnly))

        val hd720Max = sdOnly + format(
            itag = 136,
            mimeType = """video/mp4; codecs="avc1.64001F"""",
            width = 1280,
            height = 720,
        )
        assertEquals(
            listOf(MusicVideoQuality.P480, MusicVideoQuality.P720),
            YTPlayerUtils.availableVideoQualities(hd720Max),
        )

        val fullHd = hd720Max + format(
            itag = 137,
            mimeType = """video/mp4; codecs="avc1.640028"""",
            width = 1920,
            height = 1080,
        )
        assertEquals(
            listOf(MusicVideoQuality.P480, MusicVideoQuality.P720, MusicVideoQuality.P1080),
            YTPlayerUtils.availableVideoQualities(fullHd),
        )

        val hdOnlyNoSd = listOf(
            format(itag = 136, mimeType = """video/mp4; codecs="avc1.64001F"""", width = 1280, height = 720),
            format(itag = 137, mimeType = """video/mp4; codecs="avc1.640028"""", width = 1920, height = 1080),
        )
        assertEquals(
            listOf(MusicVideoQuality.P720, MusicVideoQuality.P1080),
            YTPlayerUtils.availableVideoQualities(hdOnlyNoSd),
        )

        val uhdOnly = listOf(
            format(
                itag = 271,
                mimeType = """video/webm; codecs="vp9"""",
                width = 2560,
                height = 1440,
            ),
        )
        assertEquals(
            listOf(MusicVideoQuality.P1080),
            YTPlayerUtils.availableVideoQualities(uhdOnly),
        )

        assertEquals(emptyList<MusicVideoQuality>(), YTPlayerUtils.availableVideoQualities(emptyList()))
    }
}
