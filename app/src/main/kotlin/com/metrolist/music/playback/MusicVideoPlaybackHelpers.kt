package com.metrolist.music.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.mediacodec.MediaCodecDecoderException
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.source.WrappingMediaSource
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

internal const val MUSIC_CABIN_MIN_BUFFER_MS = 15_000
internal const val MUSIC_CABIN_MAX_BUFFER_MS = 50_000
internal const val MUSIC_CABIN_BUFFER_FOR_PLAYBACK_MS = 750
internal const val MUSIC_CABIN_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 2_000
internal const val MUSIC_CABIN_TARGET_BUFFER_BYTES = 48 * 1024 * 1024

/**
 * Builds the player's [DefaultLoadControl] tuned for both audio-only and merged adaptive MV
 * (`MergingMediaSource`) playback.
 *
 * MusicCabin stores bare YouTube video IDs (no URL scheme) as `MediaItem.localConfiguration.uri`
 * and resolves HTTPS URLs lazily via `ResolvingDataSource`. Media3 1.10+ classifies schemeless
 * URIs as local playback, shrinking its default video buffer budget to 18.75 MiB. With
 * `prioritizeTimeOverSizeThresholds = false`, a fast 720p/1080p video track can fill that byte
 * cap while the merged audio track pauses at a chunk boundary, deadlocking `shouldContinueLoading`
 * and thrashing `STATE_BUFFERING` ↔ `STATE_READY` indefinitely.
 *
 * Prioritizing the 15 s minimum time threshold guarantees the lagging track is never starved by
 * the byte cap, while the explicit 48 MiB target still bounds RAM usage between 15 s and 50 s
 * on low-memory car head units.
 *
 * These video thresholds apply only while a video track is selected. Audio-only playback keeps
 * loading up to [MUSIC_CABIN_MAX_BUFFER_MS], matching the previous 50 s / 50 s configuration so
 * songs keep a long read-ahead buffer through tunnels and weak signal areas.
 */
@UnstableApi
internal fun createMusicCabinLoadControl(): LoadControl =
    MusicCabinLoadControl(
        DefaultLoadControl
            .Builder()
            .setBufferDurationsMs(
                MUSIC_CABIN_MIN_BUFFER_MS,
                MUSIC_CABIN_MAX_BUFFER_MS,
                MUSIC_CABIN_BUFFER_FOR_PLAYBACK_MS,
                MUSIC_CABIN_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
            )
            .setTargetBufferBytes(MUSIC_CABIN_TARGET_BUFFER_BYTES)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build(),
    )

@UnstableApi
internal class MusicCabinLoadControl(
    private val delegate: DefaultLoadControl,
) : LoadControl {
    private val videoSelectedPlayers = ConcurrentHashMap.newKeySet<PlayerId>()

    override fun onTracksSelected(
        parameters: LoadControl.Parameters,
        trackGroups: TrackGroupArray,
        trackSelections: Array<out ExoTrackSelection?>,
    ) {
        if (trackSelections.any { it?.trackGroup?.type == C.TRACK_TYPE_VIDEO }) {
            videoSelectedPlayers.add(parameters.playerId)
        } else {
            videoSelectedPlayers.remove(parameters.playerId)
        }
        delegate.onTracksSelected(parameters, trackGroups, trackSelections)
    }

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        val continueLoading = delegate.shouldContinueLoading(parameters)
        if (continueLoading || parameters.playerId in videoSelectedPlayers) return continueLoading
        // Audio-only: keep the previous 50 s read-ahead instead of the 15 s MV refill floor.
        return parameters.bufferedDurationUs < MUSIC_CABIN_MAX_BUFFER_MS * 1_000L &&
            delegate.getAllocator(parameters.playerId).totalBytesAllocated < MUSIC_CABIN_TARGET_BUFFER_BYTES
    }

    override fun onPrepared(playerId: PlayerId) = delegate.onPrepared(playerId)

    override fun onStopped(playerId: PlayerId) {
        videoSelectedPlayers.remove(playerId)
        delegate.onStopped(playerId)
    }

    override fun onReleased(playerId: PlayerId) {
        videoSelectedPlayers.remove(playerId)
        delegate.onReleased(playerId)
    }

    override fun getAllocator(playerId: PlayerId): Allocator = delegate.getAllocator(playerId)

    override fun getBackBufferDurationUs(playerId: PlayerId): Long = delegate.getBackBufferDurationUs(playerId)

    override fun retainBackBufferFromKeyframe(playerId: PlayerId): Boolean =
        delegate.retainBackBufferFromKeyframe(playerId)

    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean =
        delegate.shouldStartPlayback(parameters)

    override fun shouldContinuePreloading(
        playerId: PlayerId,
        timeline: Timeline,
        mediaPeriodId: MediaSource.MediaPeriodId,
        bufferedDurationUs: Long,
    ): Boolean = delegate.shouldContinuePreloading(playerId, timeline, mediaPeriodId, bufferedDurationUs)
}
/**
 * Thrown exclusively by the adaptive MV video ResolvingDataSource so [isVideoTrackError]
 * can distinguish video-track resolution failures from audio-track I/O errors.
 */
internal class VideoStreamUnavailableException(
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

/**
 * Describes the video attachment state of a prepared [MediaSource] (whether an adaptive video
 * track was merged and for which quality tier).
 */
internal data class AttachedVideoState(
    val attached: Boolean,
    val qualityName: String? = null,
)

/**
 * Encodes the built quality tier into the adaptive video track's DataSpec cache key so the
 * video DataSource always resolves the exact quality tier the [MediaSource] was built with.
 */
internal fun buildVideoCacheKey(
    mediaId: String,
    videoCacheKeySuffix: String,
    qualityName: String?,
): String =
    if (qualityName.isNullOrBlank()) {
        "$mediaId$videoCacheKeySuffix"
    } else {
        "$mediaId$videoCacheKeySuffix:$qualityName"
    }

/**
 * Extracts `(mediaId, qualityName)` from a video DataSpec cache key produced by [buildVideoCacheKey].
 */
internal fun parseVideoCacheKey(
    key: String,
    videoCacheKeySuffix: String,
): Pair<String, String?> {
    val suffixIndex = key.indexOf(videoCacheKeySuffix)
    if (suffixIndex < 0) return key to null
    val mediaId = key.substring(0, suffixIndex)
    val remainder = key.substring(suffixIndex + videoCacheKeySuffix.length)
    val qualityName =
        if (remainder.startsWith(":")) {
            remainder.substring(1).takeIf { it.isNotBlank() }
        } else {
            null
        }
    return mediaId to qualityName
}

/**
 * Per-key reference-counted lock pool that eliminates both hash collisions across different songs
 * and unbounded lock-map growth. Supports bounded wait via [withTryLock] so an audio loader is
 * never blocked indefinitely if a video resolution takes too long on fallback clients.
 */
internal class KeyedLockPool {
    private class Entry {
        val lock = ReentrantLock()
        var refCount = 0
    }

    private val guard = Any()
    private val entries = HashMap<String, Entry>()

    private fun acquireEntry(key: String): Entry =
        synchronized(guard) {
            val entry = entries.getOrPut(key) { Entry() }
            entry.refCount++
            entry
        }

    private fun releaseEntry(key: String, entry: Entry) {
        synchronized(guard) {
            entry.refCount--
            if (entry.refCount <= 0 && entries[key] === entry) {
                entries.remove(key)
            }
        }
    }

    fun <T> withLock(key: String, block: () -> T): T {
        val entry = acquireEntry(key)
        try {
            entry.lock.lock()
            try {
                return block()
            } finally {
                entry.lock.unlock()
            }
        } finally {
            releaseEntry(key, entry)
        }
    }

    fun <T> withTryLock(key: String, timeoutMs: Long, block: (acquired: Boolean) -> T): T {
        val entry = acquireEntry(key)
        try {
            val acquired =
                try {
                    entry.lock.tryLock(timeoutMs, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    false
                }
            try {
                return block(acquired)
            } finally {
                if (acquired) {
                    entry.lock.unlock()
                }
            }
        } finally {
            releaseEntry(key, entry)
        }
    }

    internal fun activeKeyCount(): Int = synchronized(guard) { entries.size }
}

/**
 * Wraps a song's [MediaSource] (either audio-only or a [androidx.media3.exoplayer.source.MergingMediaSource])
 * and forces ExoPlayer's `replaceMediaItem` to recreate the source via `createMediaSource()`
 * ONLY when an explicit video-state rebuild is requested ([shouldAllowRebuildProvider]) and the
 * desired video attachment state differs from [builtVideoState]. Unrelated metadata updates (such
 * as `PlayerConnection.refreshMediaMetadata`) therefore stay in-place without rebuffering.
 */
@UnstableApi
internal class MusicVideoAwareMediaSource(
    mediaSource: MediaSource,
    val builtVideoState: AttachedVideoState,
    private val desiredVideoStateProvider: (MediaItem) -> AttachedVideoState,
    private val shouldAllowRebuildProvider: (MediaItem) -> Boolean = { true },
) : WrappingMediaSource(mediaSource) {
    override fun canUpdateMediaItem(mediaItem: MediaItem): Boolean {
        if (shouldAllowRebuildProvider(mediaItem) && desiredVideoStateProvider(mediaItem) != builtVideoState) {
            return false
        }
        return super.canUpdateMediaItem(mediaItem)
    }
}

/**
 * Remembers the pre-transition playback position across MV source rebuilds, retries, and
 * audio-only fallbacks so a transient error occurring before `STATE_READY` (when ExoPlayer
 * may temporarily report position 0) does not restart the song from the beginning.
 */
internal class VideoTransitionPositionGuard {
    private var mediaId: String? = null
    private var savedPositionMs: Long = 0L

    @Synchronized
    fun resolveAndRemember(
        targetMediaId: String,
        currentPositionMs: Long,
    ): Long {
        val safeCurrent = currentPositionMs.coerceAtLeast(0L)
        val resolved =
            when {
                safeCurrent > 0L -> safeCurrent
                mediaId == targetMediaId && savedPositionMs > 0L -> savedPositionMs
                else -> 0L
            }
        mediaId = targetMediaId
        savedPositionMs = resolved
        return resolved
    }

    @Synchronized
    fun clear(targetMediaId: String? = null) {
        if (targetMediaId == null || mediaId == targetMediaId) {
            mediaId = null
            savedPositionMs = 0L
        }
    }
}

/**
 * Returns true only when [error] clearly originates from the adaptive MV video track
 * (video DataSource unavailable, HTTP error on a `#video` or `#video:<quality>` DataSpec key,
 * video MediaCodec initialization/decoding failure, or `MergingMediaSource`/`MergingMediaPeriod`
 * track-alignment failure when re-enabling the video child track) so expired audio URLs are
 * never misclassified as MV errors.
 */
@UnstableApi
internal fun isVideoTrackError(
    error: Throwable?,
    videoCacheKeySuffix: String,
): Boolean {
    var current = error
    var depth = 0
    while (current != null && depth < 16) {
        when (current) {
            is VideoStreamUnavailableException -> return true
            is MergingMediaSource.IllegalMergeException -> return true
            is IllegalStateException -> {
                if (current.message?.contains("Children enabled at different positions", ignoreCase = true) == true) {
                    return true
                }
            }
            is HttpDataSource.HttpDataSourceException -> {
                val key = current.dataSpec.key
                return key != null &&
                    (key.endsWith(videoCacheKeySuffix) || key.contains("$videoCacheKeySuffix:"))
            }
            is MediaCodecRenderer.DecoderInitializationException -> {
                return current.mimeType?.startsWith("video/", ignoreCase = true) == true
            }
            is MediaCodecDecoderException -> {
                val codecMime = current.codecInfo?.mimeType
                if (codecMime != null) {
                    return codecMime.startsWith("video/", ignoreCase = true)
                }
                if (current.message?.contains("video/", ignoreCase = true) == true) {
                    return true
                }
            }
        }
        val next = current.cause
        if (next === current) break
        current = next
        depth++
    }
    return false
}
