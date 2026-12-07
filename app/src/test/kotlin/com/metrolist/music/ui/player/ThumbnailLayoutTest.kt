package com.metrolist.music.ui.player

import androidx.media3.common.VideoSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ThumbnailLayoutTest {
    @Test
    fun calculateVideoAspect_usesPixelWidthHeightRatio() {
        val standard4x3 = VideoSize(640, 480)
        assertEquals(4f / 3f, calculateVideoAspect(standard4x3), 0.001f)

        val anamorphic = VideoSize(720, 480, 1.2121f)
        assertEquals((720f * 1.2121f) / 480f, calculateVideoAspect(anamorphic), 0.001f)
    }

    @Test
    fun calculateVideoAspect_fallsBackWhenVideoSizeIsUnknown() {
        assertEquals(16f / 9f, calculateVideoAspect(VideoSize.UNKNOWN), 0.001f)
        assertEquals(4f / 3f, calculateVideoAspect(VideoSize(0, 360), fallback = 4f / 3f), 0.001f)
    }

    @Test
    fun fitAspectInside_hugsVideoAspectWithoutOvershoot() {
        // 16:9 video inside 400x400 square container -> 400x225
        val (w1, h1) = fitAspectInside(400f, 400f, 16f / 9f)
        assertEquals(400f, w1, 0.01f)
        assertEquals(225f, h1, 0.01f)

        // 4:3 video inside 600x300 wide container -> 400x300
        val (w2, h2) = fitAspectInside(600f, 300f, 4f / 3f)
        assertEquals(400f, w2, 0.01f)
        assertEquals(300f, h2, 0.01f)

        // Guard invalid inputs
        assertEquals(0f to 0f, fitAspectInside(0f, 300f, 16f / 9f))
        assertEquals(0f to 0f, fitAspectInside(400f, 300f, Float.NaN))
    }

    @Test
    fun fillAspectCrop_coversContainerWhilePreservingAspect() {
        // 16:9 video filling 400x400 square container -> 711.11x400
        val (w1, h1) = fillAspectCrop(400f, 400f, 16f / 9f)
        assertEquals(400f * (16f / 9f), w1, 0.01f)
        assertEquals(400f, h1, 0.01f)

        // 4:3 video filling 600x300 wide container -> 600x450
        val (w2, h2) = fillAspectCrop(600f, 300f, 4f / 3f)
        assertEquals(600f, w2, 0.01f)
        assertEquals(450f, h2, 0.01f)
    }

    @Test
    fun buildThumbnailCarouselKey_disambiguatesDuplicateAdjacentSongs() {
        val prevKey = buildThumbnailCarouselKey(windowIndex = 2, mediaId = "same_id", fallbackHash = 1)
        val currKey = buildThumbnailCarouselKey(windowIndex = 3, mediaId = "same_id", fallbackHash = 1)
        assertNotEquals(prevKey, currKey)
        assertEquals("2_same_id", prevKey)
        assertEquals("3_same_id", currKey)
    }

    @Test
    fun buildThumbnailCarouselKey_handlesEmptyMediaId() {
        val key = buildThumbnailCarouselKey(windowIndex = 0, mediaId = "", fallbackHash = 42)
        assertEquals("0_unknown_42", key)
    }
}
