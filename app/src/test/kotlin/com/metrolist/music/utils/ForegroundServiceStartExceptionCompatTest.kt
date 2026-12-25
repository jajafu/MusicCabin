/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.utils

import androidx.media3.common.Player
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundServiceStartExceptionCompatTest {
    private val exceptionClassName =
        "android.app.ForegroundServiceStartNotAllowedException"

    @Test
    fun `API 31 recognizes foreground service start denial`() {
        assertTrue(
            ForegroundServiceStartExceptionCompat.isStartNotAllowed(
                sdkInt = 31,
                exceptionClassName = exceptionClassName,
            ),
        )
    }

    @Test
    fun `API 30 does not inspect API 31 exception`() {
        assertFalse(
            ForegroundServiceStartExceptionCompat.isStartNotAllowed(
                sdkInt = 30,
                exceptionClassName = exceptionClassName,
            ),
        )
    }

    @Test
    fun `unrelated illegal state exception is not treated as start denial`() {
        assertFalse(
            ForegroundServiceStartExceptionCompat.isStartNotAllowed(
                sdkInt = 31,
                exceptionClassName = IllegalStateException::class.java.name,
            ),
        )
    }

    @Test
    fun `onCreate continues when foreground promotion is denied during background bind`() {
        assertFalse(
            ForegroundServiceStartExceptionCompat.shouldAbortOnCreate(
                ForegroundStartResult.PROMOTED,
            ),
        )
        assertFalse(
            ForegroundServiceStartExceptionCompat.shouldAbortOnCreate(
                ForegroundStartResult.DENIED,
            ),
        )
        assertTrue(
            ForegroundServiceStartExceptionCompat.shouldAbortOnCreate(
                ForegroundStartResult.FAILED,
            ),
        )
    }

    @Test
    fun `playback stays alive when foreground restart is denied while playing or buffering`() {
        assertTrue(
            ForegroundServiceStartExceptionCompat.shouldKeepPlaybackAliveOnStartDenied(
                isPlaying = true,
                playWhenReady = true,
                playbackState = Player.STATE_READY,
            ),
        )
        assertTrue(
            ForegroundServiceStartExceptionCompat.shouldKeepPlaybackAliveOnStartDenied(
                isPlaying = false,
                playWhenReady = true,
                playbackState = Player.STATE_BUFFERING,
            ),
        )
        assertTrue(
            ForegroundServiceStartExceptionCompat.shouldKeepPlaybackAliveOnStartDenied(
                isPlaying = false,
                playWhenReady = true,
                playbackState = Player.STATE_READY,
            ),
        )
    }

    @Test
    fun `idle paused or ended player stops when foreground restart is denied`() {
        assertFalse(
            ForegroundServiceStartExceptionCompat.shouldKeepPlaybackAliveOnStartDenied(
                isPlaying = false,
                playWhenReady = false,
                playbackState = Player.STATE_READY,
            ),
        )
        assertFalse(
            ForegroundServiceStartExceptionCompat.shouldKeepPlaybackAliveOnStartDenied(
                isPlaying = false,
                playWhenReady = true,
                playbackState = Player.STATE_ENDED,
            ),
        )
        assertFalse(
            ForegroundServiceStartExceptionCompat.shouldKeepPlaybackAliveOnStartDenied(
                isPlaying = false,
                playWhenReady = true,
                playbackState = Player.STATE_IDLE,
            ),
        )
    }
}
