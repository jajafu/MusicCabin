/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.playback

/**
 * Coordinates one-shot background auto-play triggered by device boot broadcasts.
 *
 * Prevents duplicate boot broadcasts (such as QUICKBOOT_POWERON followed by BOOT_COMPLETED) from
 * firing playback twice, and stops a delayed boot broadcast from overriding a session the user
 * already opened or paused.
 */
internal class BootAutoPlayController {
    @Volatile
    private var requested = false

    @Volatile
    private var consumed = false

    @Volatile
    private var suppressed = false

    @Volatile
    private var uiBound = false

    @Volatile
    private var queueRestoreFinished = false

    val isQueueRestoreFinished: Boolean
        get() = queueRestoreFinished

    @Synchronized
    fun onBootIntentReceived(): Boolean {
        if (consumed || suppressed) return false
        requested = true
        return true
    }

    @Synchronized
    fun onUiBound() {
        uiBound = true
        // If the user opened the app before any boot broadcast arrived, do not let a delayed
        // boot broadcast hijack or resume the user's session.
        if (!requested) {
            suppressed = true
        }
    }

    @Synchronized
    fun onUserPlaybackInteraction(userPaused: Boolean) {
        if (userPaused) {
            suppressed = true
        } else if (requested) {
            consumed = true
        }
    }

    @Synchronized
    fun onExternalPlaybackAction() {
        suppressed = true
    }

    @Synchronized
    fun consumeForQueueRestore(): Boolean {
        if (!requested || consumed || suppressed) return false
        consumed = true
        return true
    }

    @Synchronized
    fun canTriggerDeferredPlay(): Boolean = requested && !consumed && !suppressed

    @Synchronized
    fun markConsumed() {
        consumed = true
    }

    @Synchronized
    fun onQueueRestoreCompleted() {
        queueRestoreFinished = true
    }

    @Synchronized
    fun shouldStopIdleBootService(
        isPlaying: Boolean,
        playWhenReady: Boolean,
        mediaItemCount: Int,
    ): Boolean = !uiBound && !isPlaying && !playWhenReady && mediaItemCount == 0
}
