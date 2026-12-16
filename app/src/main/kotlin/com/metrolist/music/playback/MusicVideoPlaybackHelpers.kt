package com.metrolist.music.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.mediacodec.MediaCodecDecoderException
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.WrappingMediaSource
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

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
 * Returns true only when [error] clearly originates from the adaptive MV video track
 * (video DataSource unavailable, HTTP error on a `#video` or `#video:<quality>` DataSpec key,
 * or video MediaCodec initialization/decoding failure) so expired audio URLs are never
 * misclassified as MV errors.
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
