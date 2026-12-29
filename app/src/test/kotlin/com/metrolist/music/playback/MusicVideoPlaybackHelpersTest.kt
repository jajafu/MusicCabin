package com.metrolist.music.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer
import androidx.media3.exoplayer.source.BaseMediaSource
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.trackselection.FixedTrackSelection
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

    @Test
    fun isVideoTrackError_detectsMergingTrackAlignmentFailuresWithoutMisclassifyingOtherIllegalStates() {
        val alignmentErr = PlaybackException(
            "Source error",
            IllegalStateException("Children enabled at different positions."),
            PlaybackException.ERROR_CODE_UNSPECIFIED,
        )
        val mergeErr = PlaybackException(
            "Source error",
            MergingMediaSource.IllegalMergeException(MergingMediaSource.IllegalMergeException.REASON_PERIOD_COUNT_MISMATCH),
            PlaybackException.ERROR_CODE_UNSPECIFIED,
        )
        val unrelatedErr = PlaybackException(
            "Source error",
            IllegalStateException("Unexpected audio sink state"),
            PlaybackException.ERROR_CODE_UNSPECIFIED,
        )

        assertTrue(isVideoTrackError(alignmentErr, "#video"))
        assertTrue(isVideoTrackError(mergeErr, "#video"))
        assertFalse(isVideoTrackError(unrelatedErr, "#video"))
    }

    @Test
    fun videoTransitionPositionGuard_preservesPositionAcrossTransientZeroAndClears() {
        val guard = VideoTransitionPositionGuard()

        assertEquals(42_500L, guard.resolveAndRemember("songA", 42_500L))
        // Transient 0 position during error/fallback for the same song restores saved position.
        assertEquals(42_500L, guard.resolveAndRemember("songA", 0L))
        // Advancing playback updates saved position.
        assertEquals(61_000L, guard.resolveAndRemember("songA", 61_000L))
        // Different song must never inherit songA's saved position.
        assertEquals(0L, guard.resolveAndRemember("songB", 0L))

        // Explicit clear drops saved position.
        assertEquals(15_000L, guard.resolveAndRemember("songB", 15_000L))
        guard.clear("songA")
        assertEquals(15_000L, guard.resolveAndRemember("songB", 0L))
        guard.clear()
        assertEquals(0L, guard.resolveAndRemember("songB", 0L))
    }

    @Test
    fun musicCabinLoadControl_neverDeadlocksWhenByteCapReachedWithLowBufferedDuration() {
        val loadControl = createMusicCabinLoadControl()
        val playerId = PlayerId("mv-test")
        loadControl.onPrepared(playerId)

        // Schemeless video ID URI (same as MusicCabin's ResolvingDataSource MediaItems), which
        // Media3 1.10+ classifies as local playback internally.
        val item = testMediaItem("qN4ooNx77u0")
        val timeline = SinglePeriodTimeline(
            /* durationUs = */ 341_000_000L,
            /* isSeekable = */ true,
            /* isDynamic = */ false,
            /* useLiveConfiguration = */ false,
            /* manifest = */ null,
            /* mediaItem = */ item,
        )
        val periodUid = timeline.getUidOfPeriod(0)
        val periodId = MediaSource.MediaPeriodId(periodUid)
        val videoGroup = TrackGroup(Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).build())

        loadControl.onTracksSelected(
            LoadControl.Parameters(
                playerId,
                timeline,
                periodId,
                /* playbackPositionUs = */ 0L,
                /* bufferedDurationUs = */ 0L,
                /* playbackSpeed = */ 1f,
                /* playWhenReady = */ true,
                /* rebuffering = */ false,
                /* targetLiveOffsetUs = */ C.TIME_UNSET,
                /* lastRebufferRealtimeMs = */ C.TIME_UNSET,
            ),
            TrackGroupArray(videoGroup),
            arrayOf<ExoTrackSelection?>(FixedTrackSelection(videoGroup, 0)),
        )

        // Exhaust the entire 48 MiB target buffer (simulating a fast 720p/1080p video track
        // filling the allocator while the merged audio track pauses at a chunk boundary).
        val allocator = loadControl.getAllocator(playerId)
        val chunkCount = MUSIC_CABIN_TARGET_BUFFER_BYTES / allocator.individualAllocationLength + 2
        val allocations = List(chunkCount) { allocator.allocate() }

        try {
            val starvedParams = LoadControl.Parameters(
                playerId,
                timeline,
                periodId,
                /* playbackPositionUs = */ 187_655_000L,
                /* bufferedDurationUs = */ 0L,
                /* playbackSpeed = */ 1f,
                /* playWhenReady = */ true,
                /* rebuffering = */ true,
                /* targetLiveOffsetUs = */ C.TIME_UNSET,
                /* lastRebufferRealtimeMs = */ C.TIME_UNSET,
            )
            // Must keep loading so the lagging track in MergingMediaSource can catch up,
            // and must NOT falsely enter STATE_READY with 0 ms buffered.
            assertTrue(loadControl.shouldContinueLoading(starvedParams))
            assertFalse(loadControl.shouldStartPlayback(starvedParams))

            // Once buffered duration exceeds the 15 s minimum floor while at byte cap, stop loading
            // to keep memory bounded on low-RAM head units.
            val healthyParams = LoadControl.Parameters(
                playerId,
                timeline,
                periodId,
                /* playbackPositionUs = */ 187_655_000L,
                /* bufferedDurationUs = */ (MUSIC_CABIN_MIN_BUFFER_MS + 1_000L) * 1_000L,
                /* playbackSpeed = */ 1f,
                /* playWhenReady = */ true,
                /* rebuffering = */ false,
                /* targetLiveOffsetUs = */ C.TIME_UNSET,
                /* lastRebufferRealtimeMs = */ C.TIME_UNSET,
            )
            assertFalse(loadControl.shouldContinueLoading(healthyParams))
            assertTrue(loadControl.shouldStartPlayback(healthyParams))
        } finally {
            allocations.forEach { allocator.release(it) }
            loadControl.onReleased(playerId)
        }
    }

    @Test
    fun musicCabinLoadControl_keepsLongReadAheadForAudioOnlyButShortFloorForVideo() {
        val loadControl = createMusicCabinLoadControl()
        val audioPlayer = PlayerId("audio-test")
        val videoPlayer = PlayerId("video-test")
        loadControl.onPrepared(audioPlayer)
        loadControl.onPrepared(videoPlayer)
        val timeline = SinglePeriodTimeline(
            /* durationUs = */ 341_000_000L,
            /* isSeekable = */ true,
            /* isDynamic = */ false,
            /* useLiveConfiguration = */ false,
            /* manifest = */ null,
            /* mediaItem = */ testMediaItem("qN4ooNx77u0"),
        )
        val periodId = MediaSource.MediaPeriodId(timeline.getUidOfPeriod(0))
        fun params(playerId: PlayerId, bufferedMs: Long) = LoadControl.Parameters(
            playerId,
            timeline,
            periodId,
            /* playbackPositionUs = */ 0L,
            /* bufferedDurationUs = */ bufferedMs * 1_000L,
            /* playbackSpeed = */ 1f,
            /* playWhenReady = */ true,
            /* rebuffering = */ false,
            /* targetLiveOffsetUs = */ C.TIME_UNSET,
            /* lastRebufferRealtimeMs = */ C.TIME_UNSET,
        )
        val videoGroup = TrackGroup(Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).build())

        try {
            loadControl.onTracksSelected(params(audioPlayer, 0L), TrackGroupArray.EMPTY, emptyArray())
            loadControl.onTracksSelected(
                params(videoPlayer, 0L),
                TrackGroupArray(videoGroup),
                arrayOf<ExoTrackSelection?>(FixedTrackSelection(videoGroup, 0)),
            )

            // Audio-only keeps reading ahead until the 50 s maximum.
            assertTrue(loadControl.shouldContinueLoading(params(audioPlayer, 30_000L)))
            assertFalse(loadControl.shouldContinueLoading(params(audioPlayer, MUSIC_CABIN_MAX_BUFFER_MS + 1_000L)))

            // MV only refills once the buffer drops below the 15 s floor.
            assertFalse(loadControl.shouldContinueLoading(params(videoPlayer, 30_000L)))
            assertTrue(loadControl.shouldContinueLoading(params(videoPlayer, MUSIC_CABIN_MIN_BUFFER_MS - 1_000L)))
        } finally {
            loadControl.onReleased(audioPlayer)
            loadControl.onReleased(videoPlayer)
        }
    }
}
