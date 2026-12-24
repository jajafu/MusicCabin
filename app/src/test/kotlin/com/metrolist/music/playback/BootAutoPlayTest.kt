/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.playback

import android.content.Intent
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import com.metrolist.music.App
import com.metrolist.music.constants.AutoPlayOnBootKey
import com.metrolist.music.constants.PersistentQueueKey
import com.metrolist.music.playback.alarm.MusicAlarmRescheduleReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BootAutoPlayTest {
    @Test
    fun `boot action filter accepts unlocked boot and quickboot broadcasts only`() {
        assertTrue(MusicAlarmRescheduleReceiver.isBootAutoPlayAction(Intent.ACTION_BOOT_COMPLETED))
        assertTrue(MusicAlarmRescheduleReceiver.isBootAutoPlayAction(MusicAlarmRescheduleReceiver.ACTION_QUICKBOOT_POWERON))
        assertTrue(MusicAlarmRescheduleReceiver.isBootAutoPlayAction(MusicAlarmRescheduleReceiver.ACTION_HTC_QUICKBOOT_POWERON))

        assertFalse(MusicAlarmRescheduleReceiver.isBootAutoPlayAction(Intent.ACTION_LOCKED_BOOT_COMPLETED))
        assertFalse(MusicAlarmRescheduleReceiver.isBootAutoPlayAction(Intent.ACTION_TIME_CHANGED))
        assertFalse(MusicAlarmRescheduleReceiver.isBootAutoPlayAction(Intent.ACTION_TIMEZONE_CHANGED))
        assertFalse(MusicAlarmRescheduleReceiver.isBootAutoPlayAction(Intent.ACTION_MY_PACKAGE_REPLACED))
        assertFalse(MusicAlarmRescheduleReceiver.isBootAutoPlayAction(null))
    }

    @Test
    fun `boot autoplay precondition requires toggle, persistent queue, and queue file`() {
        assertFalse(MusicAlarmRescheduleReceiver.shouldStartBootAutoPlay(emptyPreferences(), queueFileExists = true))
        assertFalse(
            MusicAlarmRescheduleReceiver.shouldStartBootAutoPlay(
                preferencesOf(AutoPlayOnBootKey to false, PersistentQueueKey to true),
                queueFileExists = true,
            ),
        )
        assertFalse(
            MusicAlarmRescheduleReceiver.shouldStartBootAutoPlay(
                preferencesOf(AutoPlayOnBootKey to true, PersistentQueueKey to false),
                queueFileExists = true,
            ),
        )
        assertFalse(
            MusicAlarmRescheduleReceiver.shouldStartBootAutoPlay(
                preferencesOf(AutoPlayOnBootKey to true, PersistentQueueKey to true),
                queueFileExists = false,
            ),
        )
        // PersistentQueueKey defaults to true when absent.
        assertTrue(
            MusicAlarmRescheduleReceiver.shouldStartBootAutoPlay(
                preferencesOf(AutoPlayOnBootKey to true),
                queueFileExists = true,
            ),
        )
        assertTrue(
            MusicAlarmRescheduleReceiver.shouldStartBootAutoPlay(
                preferencesOf(AutoPlayOnBootKey to true, PersistentQueueKey to true),
                queueFileExists = true,
            ),
        )
    }

    @Test
    fun `cold boot consumes once and deduplicates subsequent boot broadcasts`() {
        val controller = BootAutoPlayController()

        assertTrue(controller.onBootIntentReceived())
        assertTrue(controller.consumeForQueueRestore())
        assertFalse(controller.canTriggerDeferredPlay())

        // Second broadcast (e.g. BOOT_COMPLETED after QUICKBOOT_POWERON) must be ignored.
        assertFalse(controller.onBootIntentReceived())
        assertFalse(controller.consumeForQueueRestore())
        assertFalse(controller.canTriggerDeferredPlay())
    }

    @Test
    fun `delayed boot broadcast does not hijack session after UI already bound`() {
        val controller = BootAutoPlayController()

        controller.onUiBound()

        assertFalse(controller.onBootIntentReceived())
        assertFalse(controller.consumeForQueueRestore())
        assertFalse(controller.canTriggerDeferredPlay())
        assertFalse(
            controller.shouldStopIdleBootService(
                isPlaying = false,
                playWhenReady = false,
                mediaItemCount = 0,
            ),
        )
    }

    @Test
    fun `opening UI after boot start does not cancel in-flight boot autoplay unless user pauses`() {
        val controller = BootAutoPlayController()

        assertTrue(controller.onBootIntentReceived())
        controller.onUiBound()
        assertTrue(controller.canTriggerDeferredPlay())

        controller.onUserPlaybackInteraction(userPaused = true)
        assertFalse(controller.canTriggerDeferredPlay())
        assertFalse(controller.consumeForQueueRestore())
    }

    @Test
    fun `external playback action suppresses pending boot autoplay`() {
        val controller = BootAutoPlayController()

        assertTrue(controller.onBootIntentReceived())
        controller.onExternalPlaybackAction()

        assertFalse(controller.canTriggerDeferredPlay())
        assertFalse(controller.consumeForQueueRestore())
    }

    @Test
    fun `idle boot service stops only when no UI bound and nothing playable or playing`() {
        val controller = BootAutoPlayController()
        controller.onBootIntentReceived()
        controller.onQueueRestoreCompleted()

        assertTrue(controller.isQueueRestoreFinished)
        assertTrue(
            controller.shouldStopIdleBootService(
                isPlaying = false,
                playWhenReady = false,
                mediaItemCount = 0,
            ),
        )
        assertFalse(
            controller.shouldStopIdleBootService(
                isPlaying = false,
                playWhenReady = true,
                mediaItemCount = 0,
            ),
        )
        assertFalse(
            controller.shouldStopIdleBootService(
                isPlaying = false,
                playWhenReady = false,
                mediaItemCount = 3,
            ),
        )
        assertFalse(
            controller.shouldStopIdleBootService(
                isPlaying = true,
                playWhenReady = true,
                mediaItemCount = 3,
            ),
        )

        controller.onUiBound()
        assertFalse(
            controller.shouldStopIdleBootService(
                isPlaying = false,
                playWhenReady = false,
                mediaItemCount = 0,
            ),
        )
    }

    @Test
    fun `parseDataSyncId normalizes legacy and composite values`() {
        assertNull(App.parseDataSyncId(null))
        assertEquals("abc", App.parseDataSyncId("abc"))
        assertEquals("primary", App.parseDataSyncId("primary||"))
        assertEquals("secondary", App.parseDataSyncId("primary||secondary"))
    }
}
