/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ColdStartRestoreGuardTest {
    @Test
    fun `normal app launch allows queue restore, launch autoplay, volume, and position restore`() {
        val guard = ColdStartRestoreGuard()
        guard.onUiStarted()

        assertTrue(guard.shouldRestorePersistedQueue(currentMediaItemCount = 0))
        assertTrue(guard.shouldAutoPlayOnLaunch(autoPlayOnLaunchSetting = true))
        guard.onRestoredQueueApplied()
        assertTrue(guard.shouldRestorePlayerStateVolume())
        assertTrue(guard.shouldRestorePlayerStatePosition())
    }

    @Test
    fun `background voice bind does not trigger launch autoplay`() {
        val guard = ColdStartRestoreGuard()

        assertTrue(guard.shouldRestorePersistedQueue(currentMediaItemCount = 0))
        assertFalse(guard.shouldAutoPlayOnLaunch(autoPlayOnLaunchSetting = true))
    }

    @Test
    fun `external queue replacement blocks persisted queue and delayed position seek`() {
        val guard = ColdStartRestoreGuard()
        guard.onRestoredQueueApplied()
        guard.onQueueReplaced()

        assertFalse(guard.shouldRestorePersistedQueue(currentMediaItemCount = 0))
        assertFalse(guard.shouldAutoPlayOnLaunch(autoPlayOnLaunchSetting = true))
        assertFalse(guard.shouldRestorePlayerStatePosition())
    }

    @Test
    fun `delayed position restore is skipped when queue was never restored`() {
        val guard = ColdStartRestoreGuard()

        assertFalse(guard.shouldRestorePlayerStatePosition())
    }

    @Test
    fun `external queue replacement before restore keeps persisted restore and position seek blocked`() {
        val guard = ColdStartRestoreGuard()
        guard.onQueueReplaced()
        guard.onRestoredQueueApplied()

        assertFalse(guard.shouldRestorePersistedQueue(currentMediaItemCount = 0))
        assertFalse(guard.shouldAutoPlayOnLaunch(autoPlayOnLaunchSetting = true))
        assertFalse(guard.shouldRestorePlayerStatePosition())
    }

    @Test
    fun `explicit volume change prevents delayed player state from reverting volume`() {
        val guard = ColdStartRestoreGuard()
        guard.onVolumeModified()

        assertFalse(guard.shouldRestorePlayerStateVolume())
    }
}
