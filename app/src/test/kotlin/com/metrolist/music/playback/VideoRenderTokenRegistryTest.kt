package com.metrolist.music.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoRenderTokenRegistryTest {
    @Test
    fun handoffBetweenThumbnailAndFullscreenKeepsVideoRenderActive() {
        val registry = VideoRenderTokenRegistry()
        assertFalse(registry.isActive())

        assertTrue(registry.acquire("thumbnail"))
        assertTrue(registry.acquire("mv_ktv"))
        // Outgoing Thumbnail disposes while MvKtvScreen is already active.
        assertTrue(registry.release("thumbnail"))
        assertTrue(registry.isActive())

        // Leaving MvKtvScreen turns rendering off once no surface holds a token.
        assertFalse(registry.release("mv_ktv"))
        assertFalse(registry.isActive())
    }

    @Test
    fun duplicateAcquireAndUnknownReleaseAreIdempotent() {
        val registry = VideoRenderTokenRegistry()
        assertFalse(registry.release("nonexistent"))
        assertTrue(registry.acquire("thumbnail"))
        assertTrue(registry.acquire("thumbnail"))
        assertFalse(registry.release("thumbnail"))
    }
}
