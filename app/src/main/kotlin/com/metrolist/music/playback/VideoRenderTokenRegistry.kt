package com.metrolist.music.playback

/**
 * Tracks active foreground UI surfaces rendering video frames (e.g. player thumbnail vs.
 * fullscreen MV KTV). Keeping a token set instead of a single boolean prevents an outgoing
 * screen's onDispose from briefly turning off the video track while the incoming screen is
 * already active.
 */
internal class VideoRenderTokenRegistry {
    private val activeTokens = linkedSetOf<String>()

    @Synchronized
    fun acquire(token: String): Boolean {
        activeTokens.add(token)
        return activeTokens.isNotEmpty()
    }

    @Synchronized
    fun release(token: String): Boolean {
        activeTokens.remove(token)
        return activeTokens.isNotEmpty()
    }

    @Synchronized
    fun setLegacyActive(active: Boolean): Boolean =
        if (active) acquire(LEGACY_TOKEN) else release(LEGACY_TOKEN)

    @Synchronized
    fun isActive(): Boolean = activeTokens.isNotEmpty()

    companion object {
        private const val LEGACY_TOKEN = "legacy"
    }
}
