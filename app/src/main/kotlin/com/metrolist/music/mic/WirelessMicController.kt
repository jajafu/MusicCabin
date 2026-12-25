/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.mic

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.metrolist.music.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import timber.log.Timber

enum class WirelessMicError {
    INVALID_HOST,
    WRONG_PAIRING_CODE,
    HOST_FULL,
    TOO_MANY_ATTEMPTS,
    CANNOT_REACH_HOST,
    CONNECTION_FAILED,
    MIC_UNAVAILABLE,
    UDP_FAILED,
    CANNOT_RESOLVE_HOST,
    DISCONNECTED_BY_HOST,
    HOST_TIMEOUT,
    PERMISSION_REQUIRED,
    NO_LAN,
    START_FAILED,
}

enum class WirelessMicClientPhase {
    IDLE,
    CONNECTING,
    LIVE,
    ERROR,
}

data class ConnectedSingerState(
    val micId: String,
    val token: Int,
    val name: String,
    val volume: Float = 1.0f,
    val muted: Boolean = false,
    val senderMuted: Boolean = false,
    val levelDb: Float = -96f,
    val latencyMs: Float = 0f,
    val jitterMs: Float = 0f,
    val lossPct: Float = 0f,
    val weak: Boolean = false,
)

data class WirelessMicHostState(
    val running: Boolean = false,
    val hostAddress: String? = null,
    val qrUrl: String? = null,
    val pairingCode: String = "",
    val masterVolume: Float = 1.0f,
    val noiseGateEnabled: Boolean = true,
    val singers: List<ConnectedSingerState> = emptyList(),
    val error: String? = null,
    val errorCode: WirelessMicError? = null,
)

data class WirelessMicClientState(
    val phase: WirelessMicClientPhase = WirelessMicClientPhase.IDLE,
    val hostAddress: String = "",
    val hostName: String = "",
    val singerName: String = "",
    val muted: Boolean = false,
    val mutedByHost: Boolean = false,
    val gain: Float = 1.0f,
    val levelDb: Float = -96f,
    val latencyMs: Float = 0f,
    val jitterMs: Float = 0f,
    val lossPct: Float = 0f,
    val weak: Boolean = false,
    val error: String? = null,
    val errorCode: WirelessMicError? = null,
)

/**
 * Process-wide controller bridging Wireless Mic Host / Sender foreground services
 * with Phone, Car Head Unit, PhotoFrame, and TV Compose UIs.
 */
object WirelessMicController {
    private const val TAG = "WirelessMicController"

    private val _hostState = MutableStateFlow(WirelessMicHostState())
    val hostState: StateFlow<WirelessMicHostState> = _hostState.asStateFlow()

    private val _clientState = MutableStateFlow(WirelessMicClientState())
    val clientState: StateFlow<WirelessMicClientState> = _clientState.asStateFlow()

    @Volatile
    internal var activeHostEngine: WirelessMicHostEngine? = null

    @Volatile
    internal var activeClientEngine: WirelessMicClientEngine? = null

    fun startHost(context: Context) {
        if (_clientState.value.phase != WirelessMicClientPhase.IDLE) {
            stopClient(context)
        }
        _hostState.update { it.copy(error = null, errorCode = null) }
        val appContext = context.applicationContext
        val intent = Intent(appContext, WirelessMicHostService::class.java).apply {
            action = WirelessMicHostService.ACTION_START
        }
        try {
            ContextCompat.startForegroundService(appContext, intent)
        } catch (e: RuntimeException) {
            Timber.tag(TAG).w(e, "Failed to start WirelessMicHostService")
            _hostState.update {
                it.copy(
                    running = false,
                    error = e.message ?: "Unable to start host",
                    errorCode = WirelessMicError.START_FAILED,
                )
            }
        }
    }

    fun stopHost(context: Context) {
        val appContext = context.applicationContext
        val engine = activeHostEngine
        activeHostEngine = null
        engine?.stop()
        appContext.stopService(Intent(appContext, WirelessMicHostService::class.java))
        _hostState.update {
            it.copy(
                running = false,
                hostAddress = null,
                qrUrl = null,
                singers = emptyList(),
                error = null,
                errorCode = null,
            )
        }
    }

    fun rotatePairingCode() {
        activeHostEngine?.rotatePairingCode()
    }

    fun setHostMasterVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 2.0f)
        _hostState.update { it.copy(masterVolume = clamped) }
        activeHostEngine?.setMasterVolume(clamped)
    }

    fun setHostNoiseGate(enabled: Boolean) {
        _hostState.update { it.copy(noiseGateEnabled = enabled) }
        activeHostEngine?.setNoiseGateEnabled(enabled)
    }

    fun setSingerVolume(token: Int, volume: Float) {
        activeHostEngine?.setSingerVolume(token, volume.coerceIn(0f, 2.0f))
    }

    fun setSingerMuted(token: Int, muted: Boolean) {
        activeHostEngine?.setSingerMuted(token, muted)
    }

    fun kickSinger(token: Int) {
        activeHostEngine?.kickSinger(token)
    }

    fun startClient(
        context: Context,
        hostAddress: String,
        pairingCode: String,
        singerName: String = Build.MODEL.orEmpty().ifBlank { "Phone" },
    ) {
        val appContext = context.applicationContext
        val hasPermission = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPermission) {
            _clientState.update {
                it.copy(
                    phase = WirelessMicClientPhase.ERROR,
                    error = appContext.micContextString(
                        R.string.wireless_mic_permission_required,
                        R.string.wireless_mic_permission_required_zh_tw,
                    ),
                    errorCode = WirelessMicError.PERMISSION_REQUIRED,
                )
            }
            return
        }
        if (_hostState.value.running || activeHostEngine != null) {
            stopHost(context)
        }
        val intent = Intent(appContext, WirelessMicSenderService::class.java).apply {
            action = WirelessMicSenderService.ACTION_START
            putExtra(WirelessMicSenderService.EXTRA_HOST, hostAddress.trim())
            putExtra(WirelessMicSenderService.EXTRA_CODE, pairingCode.trim())
            putExtra(WirelessMicSenderService.EXTRA_NAME, singerName.trim().ifBlank { "Phone" })
        }
        try {
            ContextCompat.startForegroundService(appContext, intent)
        } catch (e: RuntimeException) {
            Timber.tag(TAG).w(e, "Failed to start WirelessMicSenderService")
            _clientState.update {
                it.copy(
                    phase = WirelessMicClientPhase.ERROR,
                    error = e.message ?: "Unable to start microphone",
                    errorCode = WirelessMicError.START_FAILED,
                )
            }
        }
    }

    fun stopClient(context: Context) {
        val appContext = context.applicationContext
        val engine = activeClientEngine
        activeClientEngine = null
        engine?.stop()
        appContext.stopService(Intent(appContext, WirelessMicSenderService::class.java))
        _clientState.update {
            WirelessMicClientState(
                hostAddress = it.hostAddress,
                singerName = it.singerName,
                gain = it.gain,
            )
        }
    }

    fun toggleClientMute() {
        val next = !_clientState.value.muted
        _clientState.update { it.copy(muted = next) }
        activeClientEngine?.setMuted(next)
    }

    fun setClientMuted(muted: Boolean) {
        _clientState.update { it.copy(muted = muted) }
        activeClientEngine?.setMuted(muted)
    }

    fun setClientGain(gain: Float) {
        val clamped = gain.coerceIn(0.25f, 2.5f)
        _clientState.update { it.copy(gain = clamped) }
        activeClientEngine?.setGain(clamped)
    }

    internal fun publishHostState(transform: (WirelessMicHostState) -> WirelessMicHostState) {
        _hostState.update(transform)
    }

    internal fun publishClientState(transform: (WirelessMicClientState) -> WirelessMicClientState) {
        _clientState.update(transform)
    }
}
