/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.playback.audio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-wide vocal reduction state.
 *
 * Session-scoped on purpose: enabling applies to the current playback right
 * away and leaving any photo frame screen ends the session via [endSession],
 * so the state is intentionally not persisted across app restarts. The main
 * app, the TV activity and [com.metrolist.music.playback.MusicService] all
 * run in the same process, so this single instance is shared by every UI
 * that shows the toggle.
 */
object VocalReductionController {
    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _monoInput = MutableStateFlow(false)
    val monoInput: StateFlow<Boolean> = _monoInput.asStateFlow()

    fun setEnabled(enabled: Boolean) {
        _enabled.value = enabled
    }

    fun toggle(): Boolean {
        val next = !_enabled.value
        _enabled.value = next
        return next
    }

    fun setMonoInput(mono: Boolean) {
        _monoInput.value = mono
    }

    /**
     * End the vocal reduction session. Every frame screen calls this once on
     * the exit path that owns it (view model cleared for navigation-scoped
     * frames, composable disposed for the TV frame, or service task clear), so
     * the semantics stay in one place.
     */
    fun endSession() {
        _enabled.value = false
    }
}
