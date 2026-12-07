package com.metrolist.music.playback

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoCacheHitLengthTest {
    @Test
    fun boundedRequest_usesExactRequestedLength() {
        assertEquals(
            65_536L,
            resolveVideoCacheHitLength(
                position = 0L,
                requestedLength = 65_536L,
                cachedContentLength = C.LENGTH_UNSET.toLong(),
            ),
        )
    }

    @Test
    fun unboundedRequest_withKnownContentLength_usesRemainingBytes() {
        assertEquals(
            8_000_000L,
            resolveVideoCacheHitLength(
                position = 2_000_000L,
                requestedLength = C.LENGTH_UNSET.toLong(),
                cachedContentLength = 10_000_000L,
            ),
        )
    }

    @Test
    fun unboundedRequest_withoutKnownContentLength_returnsNull() {
        assertNull(
            resolveVideoCacheHitLength(
                position = 0L,
                requestedLength = C.LENGTH_UNSET.toLong(),
                cachedContentLength = C.LENGTH_UNSET.toLong(),
            ),
        )
    }

    @Test
    fun invalidPositionOrZeroLength_returnsNull() {
        assertNull(resolveVideoCacheHitLength(-1L, 1024L, 2048L))
        assertNull(resolveVideoCacheHitLength(0L, 0L, 2048L))
        assertNull(resolveVideoCacheHitLength(2048L, C.LENGTH_UNSET.toLong(), 2048L))
    }
}
