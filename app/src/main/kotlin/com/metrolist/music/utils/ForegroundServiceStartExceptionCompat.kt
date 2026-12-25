/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.utils

import android.os.Build
import androidx.media3.common.Player

internal enum class ForegroundStartResult {
    PROMOTED,
    DENIED,
    FAILED,
}

internal object ForegroundServiceStartExceptionCompat {
    private const val START_NOT_ALLOWED_EXCEPTION_CLASS =
        "android.app.ForegroundServiceStartNotAllowedException"

    fun isStartNotAllowed(error: Throwable): Boolean =
        isStartNotAllowed(
            sdkInt = Build.VERSION.SDK_INT,
            exceptionClassName = error.javaClass.name,
        )

    internal fun isStartNotAllowed(
        sdkInt: Int,
        exceptionClassName: String,
    ): Boolean =
        sdkInt >= Build.VERSION_CODES.S &&
            exceptionClassName == START_NOT_ALLOWED_EXCEPTION_CLASS

    /**
     * When [MusicService.onCreate] is cold-started via [android.app.Service.onBind] (for example,
     * from [com.metrolist.music.voice.VoiceControlReceiver] or a MediaBrowser), Android 12+ denies
     * [android.app.Service.startForeground] with [android.app.ForegroundServiceStartNotAllowedException].
     * Continuing initialization lets the MediaSession serve bound clients without failing.
     */
    internal fun shouldAbortOnCreate(result: ForegroundStartResult): Boolean =
        result == ForegroundStartResult.FAILED

    /**
     * Keep playback alive when Media3's foreground promotion is denied while playback is active or
     * actively starting/buffering (such as a cold-start voice playback command), while still
     * stopping an idle, paused, or ended service.
     */
    internal fun shouldKeepPlaybackAliveOnStartDenied(
        isPlaying: Boolean,
        playWhenReady: Boolean,
        playbackState: Int,
    ): Boolean =
        isPlaying ||
            (playWhenReady && (playbackState == Player.STATE_BUFFERING || playbackState == Player.STATE_READY))
}
