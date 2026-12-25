/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal class PlaybackAudioFocusState(
    private val nowMsProvider: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    enum class Mode {
        NONE,
        FULL,
        DUCKED,
        TRANSIENT_LOSS,
    }

    var mode: Mode = Mode.NONE
        private set

    private var resumeOnFocusGain = false
    private var duckedAtMs: Long? = null

    val canPlayAudio: Boolean
        get() = mode == Mode.FULL || mode == Mode.DUCKED

    val hasFullAudioFocus: Boolean
        get() = mode == Mode.FULL

    val isDucked: Boolean
        get() = mode == Mode.DUCKED

    val volumeMultiplier: Float
        get() = if (mode == Mode.DUCKED) DUCK_VOLUME_MULTIPLIER else 1f

    val duckElapsedMs: Long?
        get() =
            if (mode == Mode.DUCKED) {
                duckedAtMs?.let { (nowMsProvider() - it).coerceAtLeast(0L) }
            } else {
                null
            }

    fun shouldRecoverFromDuck(
        force: Boolean,
        gracePeriodMs: Long = DEFAULT_DUCK_AUTO_RECOVERY_GRACE_MS,
    ): Boolean {
        if (mode != Mode.DUCKED) return false
        if (force) return true
        return (duckElapsedMs ?: 0L) >= gracePeriodMs
    }

    fun onFocusGain(): Boolean {
        val shouldResume = resumeOnFocusGain
        mode = Mode.FULL
        resumeOnFocusGain = false
        duckedAtMs = null
        return shouldResume
    }

    fun onFocusRequestGranted() {
        mode = Mode.FULL
        resumeOnFocusGain = false
        duckedAtMs = null
    }

    fun onDuck() {
        mode = Mode.DUCKED
        duckedAtMs = nowMsProvider()
    }

    fun onTransientLoss(wasPlaying: Boolean) {
        mode = Mode.TRANSIENT_LOSS
        resumeOnFocusGain = resumeOnFocusGain || wasPlaying
        duckedAtMs = null
    }

    fun onPermanentLoss() {
        mode = Mode.NONE
        resumeOnFocusGain = false
        duckedAtMs = null
    }

    fun onAbandoned() {
        mode = Mode.NONE
        resumeOnFocusGain = false
        duckedAtMs = null
    }

    companion object {
        // Explicit software ducking multiplier (matching Media3's default 0.2f).
        // Paired with setWillPauseWhenDucked(true) on AudioFocusRequest so Android 8+
        // PlaybackActivityMonitor does not stack a second framework VolumeShaper duck on top.
        const val DUCK_VOLUME_MULTIPLIER = 0.2f
        const val DEFAULT_DUCK_AUTO_RECOVERY_GRACE_MS = 15_000L
        const val DEFAULT_DUCK_WATCHDOG_TIMEOUT_MS = 18_000L
    }
}

internal class DuckFocusWatchdog(
    private val scope: CoroutineScope,
    private val timeoutMs: Long = PlaybackAudioFocusState.DEFAULT_DUCK_WATCHDOG_TIMEOUT_MS,
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
    private val onTimeout: () -> Unit,
) {
    private var watchdogJob: Job? = null

    val isScheduled: Boolean
        get() = watchdogJob?.isActive == true

    fun start() {
        watchdogJob?.cancel()
        watchdogJob =
            scope.launch {
                delayFn(timeoutMs)
                watchdogJob = null
                onTimeout()
            }
    }

    fun cancel() {
        watchdogJob?.cancel()
        watchdogJob = null
    }
}
