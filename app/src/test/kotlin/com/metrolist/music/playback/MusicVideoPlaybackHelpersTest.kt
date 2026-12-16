package com.metrolist.music.playback

import android.net.Uri
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer
import androidx.media3.exoplayer.source.BaseMediaSource
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.Allocator
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@UnstableApi
class MusicVideoPlaybackHelpersTest {
    private class StubMediaSource(
        private var item: MediaItem,
    ) : BaseMediaSource() {
        override fun getMediaItem(): MediaItem = item
        override fun canUpdateMediaItem(mediaItem: MediaItem): Boolean = true
        override fun updateMediaItem(mediaItem: MediaItem) {
            item = mediaItem
        }
        override fun prepareSourceInternal(mediaTransferListener: TransferListener?) = Unit
        override fun maybeThrowSourceInfoRefreshError() = Unit
        override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long): MediaPeriod =
            throw UnsupportedOperationException()
        override fun releasePeriod(mediaPeriod: MediaPeriod) = Unit
        override fun releaseSourceInternal() = Unit
    }

    private fun testMediaItem(id: String = "video123"): MediaItem =
        MediaItem.Builder().setMediaId(id).setUri(id).setCustomCacheKey(id).build()

    @Test
    fun canUpdateMediaItem_returnsFalseWhenVideoAttachmentStateChanges() {
        val item = testMediaItem()
        var desired = AttachedVideoState(attached = true, qualityName = "P480")
        val source = MusicVideoAwareMediaSource(
            mediaSource = StubMediaSource(item),
            builtVideoState = AttachedVideoState(attached = true, qualityName = "P480"),
            desiredVideoStateProvider = { desired },
        )

        // Same video state -> in-place update allowed.
        assertTrue(source.canUpdateMediaItem(item))

        // Fallback to audio-only -> MUST reject in-place update so ExoPlayer recreates audio-only source.
        desired = AttachedVideoState(attached = false)
        assertFalse(source.canUpdateMediaItem(item))

        // Resolution change (480p -> 720p) -> MUST reject in-place update so ExoPlayer recreates for 720p.
        desired = AttachedVideoState(attached = true, qualityName = "P720")
        assertFalse(source.canUpdateMediaItem(item))
    }

    @Test
    fun canUpdateMediaItem_forcesRebuildWhenUpgradingAudioOnlyToVideo() {
        val item = testMediaItem()
        var desired = AttachedVideoState(attached = false)
        val audioOnlySource = MusicVideoAwareMediaSource(
            mediaSource = StubMediaSource(item),
            builtVideoState = AttachedVideoState(attached = false),
            desiredVideoStateProvider = { desired },
        )

        assertTrue(audioOnlySource.canUpdateMediaItem(item))

        // Foreground surface activates -> upgrade to MergingMediaSource.
        desired = AttachedVideoState(attached = true, qualityName = "P480")
        assertFalse(audioOnlySource.canUpdateMediaItem(item))
    }

    @Test
    fun canUpdateMediaItem_preservesInPlaceUpdateWhenRebuildIsNotExplicitlyRequested() {
        val item = testMediaItem()
        var allowRebuild = false
        val source = MusicVideoAwareMediaSource(
            mediaSource = StubMediaSource(item),
            builtVideoState = AttachedVideoState(attached = true, qualityName = "P480"),
            desiredVideoStateProvider = { AttachedVideoState(attached = false) },
            shouldAllowRebuildProvider = { allowRebuild },
        )

        // Unrelated metadata update (e.g. PlayerConnection.refreshMediaMetadata) must NOT rebuild.
        assertTrue(source.canUpdateMediaItem(item))

        // Explicit MV transition sets allowRebuild = true -> forces rebuild.
        allowRebuild = true
        assertFalse(source.canUpdateMediaItem(item))
    }

    @Test
    fun videoCacheKey_roundTripsMediaIdAndQuality() {
        val encoded = buildVideoCacheKey("abc123", "#video", "P720")
        assertEquals("abc123#video:P720", encoded)
        assertEquals("abc123" to "P720", parseVideoCacheKey(encoded, "#video"))

        val legacy = buildVideoCacheKey("abc123", "#video", null)
        assertEquals("abc123#video", legacy)
        assertEquals("abc123" to null, parseVideoCacheKey(legacy, "#video"))
        assertEquals("abc123" to null, parseVideoCacheKey("abc123", "#video"))
    }

    @Test
    fun keyedLockPool_isolatesDistinctKeysCleansUpAndSupportsBoundedWait() {
        val pool = KeyedLockPool()
        val holderLocked = CountDownLatch(1)
        val releaseHolder = CountDownLatch(1)
        val otherKeySucceeded = AtomicBoolean(false)
        val sameKeyAcquired = AtomicBoolean(true)

        val holder = Thread {
            pool.withLock("songA") {
                holderLocked.countDown()
                releaseHolder.await(5, TimeUnit.SECONDS)
            }
        }
        holder.start()
        assertTrue(holderLocked.await(2, TimeUnit.SECONDS))

        // Distinct song must not wait for songA.
        val distinct = Thread {
            pool.withTryLock("songB", timeoutMs = 200L) { acquired ->
                otherKeySucceeded.set(acquired)
            }
        }
        distinct.start()
        distinct.join(2_000L)
        assertTrue(otherKeySucceeded.get())

        // Same song times out cleanly on bounded wait instead of blocking indefinitely.
        pool.withTryLock("songA", timeoutMs = 50L) { acquired ->
            sameKeyAcquired.set(acquired)
        }
        assertFalse(sameKeyAcquired.get())

        releaseHolder.countDown()
        holder.join(2_000L)
        assertEquals(0, pool.activeKeyCount())
    }

    @Test
    fun isVideoTrackError_distinguishesVideoErrorsFromAudioErrors() {
        val suffix = "#video"
        val videoDataSpec = DataSpec.Builder().setUri(Uri.EMPTY).setKey("abc$suffix").build()
        val qualityVideoDataSpec = DataSpec.Builder().setUri(Uri.EMPTY).setKey("abc$suffix:P720").build()
        val audioDataSpec = DataSpec.Builder().setUri(Uri.EMPTY).setKey("abc").build()

        val video403 = PlaybackException(
            "Source error",
            HttpDataSource.InvalidResponseCodeException(403, "Forbidden", null, emptyMap(), videoDataSpec, ByteArray(0)),
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        )
        val qualityVideo403 = PlaybackException(
            "Source error",
            HttpDataSource.InvalidResponseCodeException(403, "Forbidden", null, emptyMap(), qualityVideoDataSpec, ByteArray(0)),
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        )
        val audio403 = PlaybackException(
            "Source error",
            HttpDataSource.InvalidResponseCodeException(403, "Forbidden", null, emptyMap(), audioDataSpec, ByteArray(0)),
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        )
        val videoUnavailable = PlaybackException(
            "Source error",
            VideoStreamUnavailableException("MV video stream unavailable"),
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        )
        val genericAudioIo = PlaybackException(
            "Source error",
            IOException("socket reset"),
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        )

        assertTrue(isVideoTrackError(video403, suffix))
        assertTrue(isVideoTrackError(qualityVideo403, suffix))
        assertTrue(isVideoTrackError(videoUnavailable, suffix))
        assertFalse(isVideoTrackError(audio403, suffix))
        assertFalse(isVideoTrackError(genericAudioIo, suffix))
    }

    @Test
    fun isVideoTrackError_checksDecoderInitMimeType() {
        val videoInitErr = MediaCodecRenderer.DecoderInitializationException(
            Format.Builder().setSampleMimeType("video/avc").build(),
            null,
            false,
            -49999,
        )
        val audioInitErr = MediaCodecRenderer.DecoderInitializationException(
            Format.Builder().setSampleMimeType("audio/opus").build(),
            null,
            false,
            -49999,
        )
        assertTrue(isVideoTrackError(videoInitErr, "#video"))
        assertFalse(isVideoTrackError(audioInitErr, "#video"))
    }
}
