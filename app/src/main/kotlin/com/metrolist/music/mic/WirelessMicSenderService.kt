/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.mic

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.metrolist.music.MainActivity
import com.metrolist.music.R
import com.metrolist.music.utils.ForegroundServiceStartExceptionCompat
import timber.log.Timber

/**
 * Foreground microphone service allowing a passenger phone to stay connected as a
 * low-latency wireless microphone even while the screen is locked or switched to lyrics.
 */
class WirelessMicSenderService : Service() {
    @Volatile
    private var engine: WirelessMicClientEngine? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var lastNotificationKey: Pair<String, Boolean>? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopClientInternal()
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_TOGGLE_MUTE -> {
                if (engine == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                WirelessMicController.toggleClientMute()
                val st = WirelessMicController.clientState.value
                postNotificationUpdateIfChanged(st.hostName.ifBlank { st.hostAddress }, st.muted)
                return START_NOT_STICKY
            }
        }

        val hasPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPermission) {
            WirelessMicController.publishClientState {
                it.copy(
                    phase = WirelessMicClientPhase.ERROR,
                    error = micContextString(
                        R.string.wireless_mic_permission_required,
                        R.string.wireless_mic_permission_required_zh_tw,
                    ),
                    errorCode = WirelessMicError.PERMISSION_REQUIRED,
                )
            }
            stopSelf()
            return START_NOT_STICKY
        }

        val host = intent?.getStringExtra(EXTRA_HOST).orEmpty().trim()
        val code = intent?.getStringExtra(EXTRA_CODE).orEmpty().trim()
        val name = intent?.getStringExtra(EXTRA_NAME).orEmpty().trim().ifBlank {
            Build.MODEL.orEmpty().ifBlank { "Phone" }
        }

        val initialLabel = host.ifBlank {
            micContextString(R.string.wireless_mic_connecting, R.string.wireless_mic_connecting_zh_tw)
        }
        if (!startForegroundSafe(initialLabel, muted = false)) {
            WirelessMicController.publishClientState {
                it.copy(
                    phase = WirelessMicClientPhase.ERROR,
                    error = micContextString(R.string.wireless_mic_error_start_failed, R.string.wireless_mic_error_start_failed_zh_tw),
                    errorCode = WirelessMicError.START_FAILED,
                )
            }
            stopSelf()
            return START_NOT_STICKY
        }
        lastNotificationKey = initialLabel to false

        stopClientInternal(stopForeground = false, resetState = false)
        lastNotificationKey = initialLabel to false
        acquireLocks()

        lateinit var clientEngine: WirelessMicClientEngine
        clientEngine = WirelessMicClientEngine(
            hostAddressRaw = host,
            pairingCode = code,
            singerName = name,
            initialGain = WirelessMicController.clientState.value.gain,
            onStateChanged = { state ->
                if (engine !== clientEngine) return@WirelessMicClientEngine
                WirelessMicController.publishClientState { state }
                if (state.phase == WirelessMicClientPhase.LIVE) {
                    postNotificationUpdateIfChanged(state.hostName.ifBlank { state.hostAddress }, state.muted)
                }
            },
            onStopped = {
                mainHandler.post {
                    if (engine === clientEngine) {
                        engine = null
                        if (WirelessMicController.activeClientEngine === clientEngine) {
                            WirelessMicController.activeClientEngine = null
                        }
                        releaseLocks()
                        stopSelf()
                    }
                }
            },
        )
        engine = clientEngine
        WirelessMicController.activeClientEngine = clientEngine
        clientEngine.start()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopClientInternal()
        super.onDestroy()
    }

    private fun stopClientInternal(
        stopForeground: Boolean = true,
        resetState: Boolean = stopForeground,
    ) {
        val current = engine
        engine = null
        lastNotificationKey = null
        mainHandler.removeCallbacksAndMessages(null)
        if (WirelessMicController.activeClientEngine === current) {
            WirelessMicController.activeClientEngine = null
        }
        current?.stop()
        if (resetState && current != null) {
            WirelessMicController.publishClientState { st ->
                if (st.phase == WirelessMicClientPhase.ERROR) {
                    st
                } else {
                    WirelessMicClientState(
                        hostAddress = st.hostAddress,
                        singerName = st.singerName,
                        gain = st.gain,
                    )
                }
            }
        }
        if (stopForeground) {
            releaseLocks()
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        }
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

    private fun postNotificationUpdateIfChanged(hostLabel: String, muted: Boolean) {
        val key = hostLabel to muted
        if (key == lastNotificationKey) return
        lastNotificationKey = key
        mainHandler.post {
            if (engine != null && lastNotificationKey == key) {
                updateNotification(hostLabel, muted)
            }
        }
    }

    private fun startForegroundSafe(contentText: String, muted: Boolean): Boolean {
        val notification = buildNotification(contentText, muted)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (e: SecurityException) {
            Timber.tag(TAG).w(e, "Cannot start WirelessMicSenderService in foreground")
            false
        } catch (e: RuntimeException) {
            if (ForegroundServiceStartExceptionCompat.isStartNotAllowed(e)) {
                Timber.tag(TAG).w(e, "Foreground start not allowed for WirelessMicSenderService")
                false
            } else {
                throw e
            }
        }
    }

    private fun updateNotification(hostLabel: String, muted: Boolean) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val status = if (muted) {
            "$hostLabel · ${micContextString(R.string.wireless_mic_muted, R.string.wireless_mic_muted_zh_tw)}"
        } else {
            hostLabel
        }
        runCatching { manager.notify(NOTIFICATION_ID, buildNotification(status, muted)) }
    }

    private fun buildNotification(contentText: String, muted: Boolean): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val muteIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, WirelessMicSenderService::class.java).apply { action = ACTION_TOGGLE_MUTE },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, WirelessMicSenderService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(if (muted) R.drawable.mic_off else R.drawable.mic)
            .setContentTitle(micContextString(R.string.wireless_mic_sender_title, R.string.wireless_mic_sender_title_zh_tw))
            .setContentText(contentText)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setSilent(true)
            .addAction(
                if (muted) R.drawable.mic else R.drawable.mic_off,
                if (muted) {
                    micContextString(R.string.wireless_mic_unmute, R.string.wireless_mic_unmute_zh_tw)
                } else {
                    micContextString(R.string.wireless_mic_mute, R.string.wireless_mic_mute_zh_tw)
                },
                muteIntent,
            )
            .addAction(
                R.drawable.close,
                micContextString(R.string.wireless_mic_disconnect, R.string.wireless_mic_disconnect_zh_tw),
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
        private const val TAG = "WirelessMicSenderService"
        private const val CHANNEL_ID = "wireless_mic_sender_channel"
        private const val NOTIFICATION_ID = 73102
        const val ACTION_START = "com.metrolist.music.mic.SENDER_START"
        const val ACTION_STOP = "com.metrolist.music.mic.SENDER_STOP"
        const val ACTION_TOGGLE_MUTE = "com.metrolist.music.mic.SENDER_TOGGLE_MUTE"
        const val EXTRA_HOST = "host"
        const val EXTRA_CODE = "code"
        const val EXTRA_NAME = "name"
    }
}
