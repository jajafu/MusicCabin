package com.metrolist.music.playback.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import androidx.core.content.ContextCompat
import androidx.datastore.preferences.core.Preferences
import com.metrolist.music.constants.AutoPlayOnBootKey
import com.metrolist.music.constants.PersistentQueueKey
import com.metrolist.music.playback.MusicService
import com.metrolist.music.utils.dataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import timber.log.Timber

class MusicAlarmRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        when (action) {
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_BOOT_COMPLETED,
            ACTION_QUICKBOOT_POWERON,
            ACTION_HTC_QUICKBOOT_POWERON,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                val pendingResult = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        try {
                            MusicAlarmScheduler.scheduleFromPreferences(context)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Timber.tag("MusicAlarm").w(e, "Could not reschedule alarms on $action")
                        }
                        // Only post-unlock boot broadcasts may auto-play: locked boot cannot read the
                        // credential-encrypted queue yet, and time/package broadcasts are not boots.
                        if (isBootAutoPlayAction(action)) {
                            startBootAutoPlay(context)
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
        }
    }

    private suspend fun startBootAutoPlay(context: Context) {
        try {
            val isUserUnlocked = context.getSystemService(UserManager::class.java)?.isUserUnlocked != false
            if (!isUserUnlocked) {
                Timber.tag("BootAutoPlay").d("Skipping boot auto-play while user storage is still locked")
                return
            }
            val prefs = context.dataStore.data.first()
            val queueFileExists = context.filesDir.resolve(MusicService.PERSISTENT_QUEUE_FILE).exists()
            if (!shouldStartBootAutoPlay(prefs, queueFileExists)) return
            val serviceIntent = Intent(context, MusicService::class.java)
                .setAction(MusicService.ACTION_BOOT_AUTOPLAY)
            ContextCompat.startForegroundService(context, serviceIntent)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Newer Android versions may deny a mediaPlayback foreground service from a
            // boot receiver; failing to auto-play must never crash the boot broadcast.
            Timber.tag("BootAutoPlay").w(e, "Could not start playback service on boot")
        }
    }

    companion object {
        const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
        const val ACTION_HTC_QUICKBOOT_POWERON = "com.htc.intent.action.QUICKBOOT_POWERON"

        internal fun isBootAutoPlayAction(action: String?): Boolean =
            action == Intent.ACTION_BOOT_COMPLETED ||
                action == ACTION_QUICKBOOT_POWERON ||
                action == ACTION_HTC_QUICKBOOT_POWERON

        internal fun shouldStartBootAutoPlay(
            prefs: Preferences,
            queueFileExists: Boolean,
        ): Boolean {
            if (prefs[AutoPlayOnBootKey] != true) return false
            if (prefs[PersistentQueueKey] == false) return false
            return queueFileExists
        }
    }
}
