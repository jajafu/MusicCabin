/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.mic

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.metrolist.music.MainActivity
import com.metrolist.music.R
import com.metrolist.music.utils.ForegroundServiceStartExceptionCompat
import timber.log.Timber
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger

/**
 * Foreground service keeping the wireless microphone receiver and low-latency AudioTrack mixer
 * active while MusicCabin runs on a car head unit, phone, tablet, or TV.
 */
class WirelessMicHostService : Service() {
    private val lifecycleLock = Any()
    @Volatile
    private var engine: WirelessMicHostEngine? = null
    @Volatile
    private var starting = false
    private val startGeneration = AtomicInteger(0)
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var lastNotificationText: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopHostInternal()
            stopSelf()
            return START_NOT_STICKY
        }

        val existingText = lastNotificationText
        val notifText = if (engine?.isRunning == true && existingText != null) {
            existingText
        } else {
            micContextString(R.string.wireless_mic_host_starting, R.string.wireless_mic_host_starting_zh_tw)
        }
        if (!startForegroundSafe(notifText)) {
            WirelessMicController.publishHostState {
                it.copy(
                    running = false,
                    error = micContextString(R.string.wireless_mic_error_start_failed, R.string.wireless_mic_error_start_failed_zh_tw),
                    errorCode = WirelessMicError.START_FAILED,
                )
            }
            stopSelf()
            return START_NOT_STICKY
        }
        lastNotificationText = notifText

        val gen = synchronized(lifecycleLock) {
            val existing = engine
            if (existing?.isRunning == true || starting) {
                return START_NOT_STICKY
            }
            if (existing != null) {
                engine = null
                if (WirelessMicController.activeHostEngine === existing) {
                    WirelessMicController.activeHostEngine = null
                }
            }
            starting = true
            startGeneration.incrementAndGet()
        }
        acquireLocks()

        Thread({
            try {
                // Wait briefly for any prior async stop() to release UDP 38750 / AudioTrack
                // so rapid OFF -> ON toggling does not collide with BindException.
                WirelessMicHostEngine.awaitPendingCleanup()
                if (startGeneration.get() != gen) return@Thread

                val lanAddr = WirelessMicNetUtils.findLanIpv4Address(this@WirelessMicHostService)
                if (startGeneration.get() != gen) return@Thread
                if (lanAddr == null) {
                    WirelessMicController.publishHostState {
                        it.copy(
                            running = false,
                            hostAddress = null,
                            qrUrl = null,
                            singers = emptyList(),
                            error = micContextString(R.string.wireless_mic_no_lan, R.string.wireless_mic_no_lan_zh_tw),
                            errorCode = WirelessMicError.NO_LAN,
                        )
                    }
                    mainHandler.post {
                        if (startGeneration.get() == gen) {
                            stopHostInternal(resetState = false)
                            stopSelf()
                        }
                    }
                    return@Thread
                }

                lateinit var hostEngine: WirelessMicHostEngine
                hostEngine = WirelessMicHostEngine(
                    bindAddress = InetAddress.getByName("0.0.0.0"),
                    advertisedIp = lanAddr.hostAddress ?: "127.0.0.1",
                    hostName = WirelessMicHostEngine.defaultHostName(),
                    audioOutputFactory = { AndroidMicAudioOutput(this@WirelessMicHostService) },
                    onStateChanged = { state ->
                        if (startGeneration.get() != gen) return@WirelessMicHostEngine
                        if (engine !== hostEngine && state.running) return@WirelessMicHostEngine
                        WirelessMicController.publishHostState { prev ->
                            state.copy(musicVolume = prev.musicVolume)
                        }
                        if (state.running) {
                            val summary = if (state.singers.isEmpty()) {
                                "${state.hostAddress.orEmpty()} · ${state.pairingCode}"
                            } else {
                                "${state.singers.size}/${WirelessMicConstants.MAX_SINGERS} · ${state.hostAddress.orEmpty()}"
                            }
                            postNotificationUpdateIfChanged(summary)
                        }
                    },
                )
                val registered = synchronized(lifecycleLock) {
                    if (startGeneration.get() != gen) {
                        false
                    } else {
                        engine = hostEngine
                        WirelessMicController.activeHostEngine = hostEngine
                        true
                    }
                }
                if (!registered) return@Thread

                val current = WirelessMicController.hostState.value
                hostEngine.setMasterVolume(current.masterVolume)
                hostEngine.setNoiseGateEnabled(current.noiseGateEnabled)
                hostEngine.setFeedbackGuardEnabled(current.feedbackGuardEnabled)
                hostEngine.setFrequencyShiftEnabled(current.frequencyShiftEnabled)
                hostEngine.setVocalPreset(current.vocalPreset)
                hostEngine.setKtvEffect(current.ktvEffect)
                hostEngine.setKtvIntensity(current.ktvIntensity)

                val started = hostEngine.start()
                val stillCurrent = synchronized(lifecycleLock) {
                    if (startGeneration.get() != gen) {
                        if (engine === hostEngine) engine = null
                        if (WirelessMicController.activeHostEngine === hostEngine) {
                            WirelessMicController.activeHostEngine = null
                        }
                        false
                    } else {
                        starting = false
                        true
                    }
                }
                if (!stillCurrent) {
                    hostEngine.stop()
                    return@Thread
                }
                if (!started.running) {
                    mainHandler.post {
                        if (startGeneration.get() == gen) {
                            stopHostInternal(resetState = false)
                            stopSelf()
                        }
                    }
                }
            } catch (t: Throwable) {
                Timber.tag(TAG).e(t, "Unexpected error starting WirelessMicHostService")
                val stillCurrent = synchronized(lifecycleLock) {
                    if (startGeneration.get() == gen) {
                        starting = false
                        true
                    } else {
                        false
                    }
                }
                if (stillCurrent) {
                    WirelessMicController.publishHostState {
                        it.copy(
                            running = false,
                            hostAddress = null,
                            qrUrl = null,
                            singers = emptyList(),
                            error = t.message ?: micContextString(
                                R.string.wireless_mic_error_start_failed,
                                R.string.wireless_mic_error_start_failed_zh_tw,
                            ),
                            errorCode = WirelessMicError.START_FAILED,
                        )
                    }
                    mainHandler.post {
                        if (startGeneration.get() == gen) {
                            stopHostInternal(resetState = false)
                            stopSelf()
                        }
                    }
                }
            }
        }, "WirelessMic-HostStart").apply { isDaemon = true }.start()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopHostInternal()
        super.onDestroy()
    }

    private fun stopHostInternal(resetState: Boolean = true) {
        val current = synchronized(lifecycleLock) {
            startGeneration.incrementAndGet()
            starting = false
            val existing = engine
            engine = null
            if (WirelessMicController.activeHostEngine === existing) {
                WirelessMicController.activeHostEngine = null
            }
            existing
        }
        lastNotificationText = null
        mainHandler.removeCallbacksAndMessages(null)
        current?.stop()
        if (resetState) {
            WirelessMicController.publishHostState { st ->
                if (!st.running && st.errorCode != null) {
                    st
                } else {
                    st.copy(
                        running = false,
                        hostAddress = null,
                        qrUrl = null,
                        singers = emptyList(),
                        error = null,
                        errorCode = null,
                    )
                }
            }
        }
        releaseLocks()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        runCatching {
            if (wakeLock == null) {
                val pm = getSystemService(PowerManager::class.java)
                wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$TAG:WakeLock")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        }
        runCatching {
            if (wifiLock == null) {
                val wm = applicationContext.getSystemService(WifiManager::class.java)
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm?.createWifiLock(mode, "$TAG:WifiLock")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        }
    }

    private fun releaseLocks() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
        runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
        wifiLock = null
    }

    private fun postNotificationUpdateIfChanged(contentText: String) {
        if (contentText == lastNotificationText) return
        lastNotificationText = contentText
        mainHandler.post {
            if (engine != null && lastNotificationText == contentText) {
                updateNotification(contentText)
            }
        }
    }

    private fun startForegroundSafe(contentText: String): Boolean {
        val notification = buildNotification(contentText)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (e: SecurityException) {
            Timber.tag(TAG).w(e, "Cannot start WirelessMicHostService in foreground")
            false
        } catch (e: RuntimeException) {
            if (ForegroundServiceStartExceptionCompat.isStartNotAllowed(e)) {
                Timber.tag(TAG).w(e, "Foreground start not allowed for WirelessMicHostService")
                false
            } else {
                throw e
            }
        }
    }

    private fun updateNotification(contentText: String) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        runCatching { manager.notify(NOTIFICATION_ID, buildNotification(contentText)) }
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, WirelessMicHostService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.mic)
            .setContentTitle(micContextString(R.string.wireless_mic_title, R.string.wireless_mic_title_zh_tw))
            .setContentText(contentText)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setSilent(true)
            .addAction(
                R.drawable.close,
                micContextString(R.string.wireless_mic_stop, R.string.wireless_mic_stop_zh_tw),
                stopIntent,
            )
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                micContextString(R.string.wireless_mic_title, R.string.wireless_mic_title_zh_tw),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    companion object {
        private const val TAG = "WirelessMicHostService"
        private const val CHANNEL_ID = "wireless_mic_channel"
        private const val NOTIFICATION_ID = 73101
        const val ACTION_START = "com.metrolist.music.mic.HOST_START"
        const val ACTION_STOP = "com.metrolist.music.mic.HOST_STOP"
    }
}
