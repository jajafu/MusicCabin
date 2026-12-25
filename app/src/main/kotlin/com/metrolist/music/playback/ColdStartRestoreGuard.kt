/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.playback

/**
 * Coordinates cold-start restoration of persisted queue and player state so
 * background control entries (such as voice control broadcasts) are never
 * hijacked or overwritten by delayed disk restore work.
 */
internal class ColdStartRestoreGuard {
    private var uiStarted = false
    private var queueReplaced = false
    private var restoredQueueApplied = false
    private var volumeModified = false

    @Synchronized
    fun onUiStarted() {
        uiStarted = true
    }

    @Synchronized
    fun onQueueReplaced() {
        queueReplaced = true
    }

    @Synchronized
    fun onRestoredQueueApplied() {
        if (!queueReplaced) {
            restoredQueueApplied = true
        }
    }

    @Synchronized
    fun onVolumeModified() {
        volumeModified = true
    }

    @Synchronized
    fun shouldRestorePersistedQueue(currentMediaItemCount: Int): Boolean =
        !queueReplaced && currentMediaItemCount == 0

    @Synchronized
    fun shouldAutoPlayOnLaunch(autoPlayOnLaunchSetting: Boolean): Boolean =
        autoPlayOnLaunchSetting && uiStarted && !queueReplaced

    @Synchronized
    fun shouldRestorePlayerStateVolume(): Boolean = !volumeModified

    @Synchronized
    fun shouldRestorePlayerStatePosition(): Boolean = !queueReplaced && restoredQueueApplied
}
