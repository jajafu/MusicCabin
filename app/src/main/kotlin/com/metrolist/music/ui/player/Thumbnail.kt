/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.ui.player

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.metrolist.music.LocalPlayerConnection
import com.metrolist.music.R
import com.metrolist.music.constants.CropAlbumArtKey
import com.metrolist.music.constants.HidePlayerThumbnailKey
import com.metrolist.music.constants.MusicVideoPlaybackKey
import com.metrolist.music.constants.PlayerBackgroundStyle
import com.metrolist.music.constants.PlayerBackgroundStyleKey
import com.metrolist.music.constants.PlayerHorizontalPadding
import com.metrolist.music.constants.SeekExtraSeconds
import com.metrolist.music.constants.SwipeThumbnailKey
import com.metrolist.music.constants.ThumbnailCornerRadius
import com.metrolist.music.tv.isAndroidTv
import com.metrolist.music.ui.component.CastButton
import com.metrolist.music.utils.rememberEnumPreference
import com.metrolist.music.utils.rememberPreference
import kotlinx.coroutines.delay

private const val VIDEO_RENDER_TOKEN_THUMBNAIL = "thumbnail"

@Immutable
data class ThumbnailDimensions(
    val itemWidth: Dp,
    val thumbnailSize: Dp,
    val cornerRadius: Dp,
)

@Immutable
data class CarouselMediaItem(
    val windowIndex: Int,
    val mediaItem: MediaItem,
)

@Immutable
data class MediaItemsData(
    val items: List<CarouselMediaItem>,
    val currentIndex: Int,
    val currentWindowIndex: Int,
)

internal fun calculateVideoAspect(videoSize: VideoSize, fallback: Float = 16f / 9f): Float {
    val width = videoSize.width * videoSize.pixelWidthHeightRatio
    return if (width > 0f && videoSize.height > 0) width / videoSize.height else fallback
}

private fun scaleAspect(containerW: Float, containerH: Float, aspect: Float, crop: Boolean): Pair<Float, Float> {
    if (containerW <= 0f || containerH <= 0f || !aspect.isFinite() || aspect <= 0f) return 0f to 0f
    val fitByHeight = (containerW / containerH > aspect) xor crop
    return if (fitByHeight) (containerH * aspect) to containerH else containerW to (containerW / aspect)
}

internal fun fitAspectInside(containerWidth: Float, containerHeight: Float, aspectRatio: Float): Pair<Float, Float> =
    scaleAspect(containerWidth, containerHeight, aspectRatio, crop = false)

internal fun fillAspectCrop(containerWidth: Float, containerHeight: Float, aspectRatio: Float): Pair<Float, Float> =
    scaleAspect(containerWidth, containerHeight, aspectRatio, crop = true)

internal fun buildThumbnailCarouselKey(windowIndex: Int, mediaId: String, fallbackHash: Int): String =
    "${windowIndex}_${mediaId.ifEmpty { "unknown_$fallbackHash" }}"

@Stable
private fun calculateThumbnailDimensions(
    containerWidth: Dp,
    containerHeight: Dp = containerWidth,
    isLandscape: Boolean = false,
): ThumbnailDimensions {
    val base = if (isLandscape) minOf(containerWidth, containerHeight) else containerWidth
    return ThumbnailDimensions(
        itemWidth = containerWidth,
        thumbnailSize = (base - PlayerHorizontalPadding * 2).coerceAtLeast(0.dp),
        cornerRadius = ThumbnailCornerRadius * 2,
    )
}

@Stable
private fun getMediaItems(player: Player?, swipeThumbnail: Boolean): MediaItemsData {
    if (player == null) return MediaItemsData(emptyList(), -1, C.INDEX_UNSET)
    val timeline = player.currentTimeline
    val currentIndex = player.currentMediaItemIndex
    val shuffle = player.shuffleModeEnabled

    fun itemAt(index: Int): CarouselMediaItem? =
        if (index == C.INDEX_UNSET) null
        else runCatching { CarouselMediaItem(index, player.getMediaItemAt(index)) }.getOrNull()

    val currentItem = runCatching { player.currentMediaItem?.let { CarouselMediaItem(currentIndex, it) } }.getOrNull()
    val canQueryNeighbors = swipeThumbnail && !timeline.isEmpty && currentIndex != C.INDEX_UNSET
    val prevItem = if (canQueryNeighbors) itemAt(timeline.getPreviousWindowIndex(currentIndex, Player.REPEAT_MODE_OFF, shuffle)) else null
    val nextItem = if (canQueryNeighbors) itemAt(timeline.getNextWindowIndex(currentIndex, Player.REPEAT_MODE_OFF, shuffle)) else null

    val items = listOfNotNull(prevItem, currentItem, nextItem).distinctBy { it.windowIndex }
    return MediaItemsData(items, items.indexOfFirst { it.windowIndex == currentIndex }, currentIndex)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Thumbnail(
    modifier: Modifier = Modifier,
    isPlayerExpanded: () -> Boolean = { true },
    isLandscape: Boolean = false,
    isListenTogetherGuest: Boolean = false,
    onOpenFullscreenVideo: () -> Unit = {},
) {
    val playerConnection = LocalPlayerConnection.current ?: return
    val context = LocalContext.current
    val layoutDirection = LocalLayoutDirection.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val flowPlayer by playerConnection.service.playerFlow.collectAsState()
    val activePlayer = flowPlayer ?: remember(playerConnection) { runCatching { playerConnection.player }.getOrNull() }

    val mediaMetadata by playerConnection.mediaMetadata.collectAsState()
    val error by playerConnection.error.collectAsState()
    val isPlaying by playerConnection.isPlaying.collectAsState()
    val queueTitle by playerConnection.queueTitle.collectAsStateWithLifecycle()
    val queueWindows by playerConnection.queueWindows.collectAsStateWithLifecycle()
    val currentMediaItemIndex by playerConnection.currentMediaItemIndex.collectAsStateWithLifecycle()
    val shuffleModeEnabled by playerConnection.shuffleModeEnabled.collectAsStateWithLifecycle()
    val canSkipPrevious by playerConnection.canSkipPrevious.collectAsStateWithLifecycle()
    val canSkipNext by playerConnection.canSkipNext.collectAsStateWithLifecycle()

    val swipeThumbnailPref by rememberPreference(SwipeThumbnailKey, true)
    val swipeThumbnail = swipeThumbnailPref && !isListenTogetherGuest
    val hidePlayerThumbnail by rememberPreference(HidePlayerThumbnailKey, false)
    val cropAlbumArt by rememberPreference(CropAlbumArtKey, false)
    val musicVideoPlayback by rememberPreference(MusicVideoPlaybackKey, false)
    val isTv = remember(context) { isAndroidTv(context) }
    val isVideoSong = musicVideoPlayback && !isTv && mediaMetadata?.isVideoSong == true
    var videoSurfaceEnabled by rememberSaveable(mediaMetadata?.id) { mutableStateOf(true) }
    var videoCropEnabled by rememberSaveable { mutableStateOf(false) }
    val isExpanded by remember(isPlayerExpanded) {
        derivedStateOf { isPlayerExpanded() }
    }
    val showVideoSurface = isVideoSong && videoSurfaceEnabled && !hidePlayerThumbnail && isExpanded
    val playerBackground by rememberEnumPreference(PlayerBackgroundStyleKey, PlayerBackgroundStyle.DEFAULT)

    var isLifecycleStarted by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            isLifecycleStarted = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val shouldDecodeVideo = showVideoSurface && error == null && isLifecycleStarted
    LaunchedEffect(shouldDecodeVideo, playerConnection) {
        if (shouldDecodeVideo) {
            playerConnection.service.acquireVideoRender(VIDEO_RENDER_TOKEN_THUMBNAIL)
        } else {
            playerConnection.service.releaseVideoRender(VIDEO_RENDER_TOKEN_THUMBNAIL)
        }
    }
    DisposableEffect(playerConnection) {
        onDispose { playerConnection.service.releaseVideoRender(VIDEO_RENDER_TOKEN_THUMBNAIL) }
    }

    val textBackgroundColor = if (playerBackground == PlayerBackgroundStyle.DEFAULT) {
        MaterialTheme.colorScheme.onBackground
    } else {
        Color.White
    }
    val thumbnailLazyGridState = rememberLazyGridState()

    val mediaItemsData by remember(activePlayer, currentMediaItemIndex, shuffleModeEnabled, queueWindows, swipeThumbnail, mediaMetadata) {
        derivedStateOf { getMediaItems(activePlayer, swipeThumbnail) }
    }
    val mediaItems = mediaItemsData.items
    val currentMediaIndex = mediaItemsData.currentIndex

    val thumbnailSnapLayoutInfoProvider = remember(thumbnailLazyGridState) {
        ThumbnailSnapLayoutInfoProvider(
            lazyGridState = thumbnailLazyGridState,
            positionInLayout = { layoutSize, itemSize -> layoutSize / 2f - itemSize / 2f },
            velocityThreshold = 500f,
        )
    }

    val currentItem by remember { derivedStateOf { thumbnailLazyGridState.firstVisibleItemIndex } }
    val itemScrollOffset by remember { derivedStateOf { thumbnailLazyGridState.firstVisibleItemScrollOffset } }

    LaunchedEffect(itemScrollOffset) {
        if (!thumbnailLazyGridState.isScrollInProgress || !swipeThumbnail || itemScrollOffset != 0 || currentMediaIndex < 0) return@LaunchedEffect
        if (currentItem > currentMediaIndex && canSkipNext) {
            playerConnection.seekToNext()
        } else if (currentItem < currentMediaIndex && canSkipPrevious) {
            playerConnection.seekToPreviousMediaItem()
        }
    }

    LaunchedEffect(mediaMetadata, canSkipPrevious, canSkipNext) {
        val index = maxOf(0, currentMediaIndex)
        if (index in mediaItems.indices) {
            try {
                thumbnailLazyGridState.animateScrollToItem(index)
            } catch (_: Exception) {
                thumbnailLazyGridState.scrollToItem(index)
            }
        }
    }

    LaunchedEffect(currentMediaItemIndex) {
        val index = mediaItemsData.currentIndex
        if (index >= 0 && index != currentItem) thumbnailLazyGridState.scrollToItem(index)
    }

    var showSeekEffect by remember { mutableStateOf(false) }
    var seekDirection by remember { mutableStateOf("") }

    Box(modifier = modifier) {
        AnimatedVisibility(
            visible = error != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.padding(32.dp).align(Alignment.Center),
        ) {
            error?.let { PlaybackError(error = it, retry = { activePlayer?.prepare() }) }
        }

        AnimatedVisibility(
            visible = error == null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize().then(if (!isLandscape) Modifier.statusBarsPadding() else Modifier),
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = if (isLandscape) Arrangement.Center else Arrangement.Top,
            ) {
                if (!isLandscape) {
                    ThumbnailHeader(queueTitle, mediaMetadata?.album?.title, textBackgroundColor)
                }

                BoxWithConstraints(
                    contentAlignment = Alignment.Center,
                    modifier = if (isLandscape) Modifier.weight(1f, false) else Modifier.fillMaxSize(),
                ) {
                    val dimensions = remember(maxWidth, maxHeight, isLandscape) {
                        calculateThumbnailDimensions(maxWidth, maxHeight, isLandscape)
                    }
                    val onSeekCallback = remember {
                        { direction: String, show: Boolean ->
                            seekDirection = direction
                            showSeekEffect = show
                        }
                    }
                    val isScrollEnabled by remember(swipeThumbnail) {
                        derivedStateOf { swipeThumbnail && isPlayerExpanded() }
                    }

                    LazyHorizontalGrid(
                        state = thumbnailLazyGridState,
                        rows = GridCells.Fixed(1),
                        flingBehavior = rememberSnapFlingBehavior(thumbnailSnapLayoutInfoProvider),
                        userScrollEnabled = isScrollEnabled,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(
                            items = mediaItems,
                            key = { buildThumbnailCarouselKey(it.windowIndex, it.mediaItem.mediaId, it.mediaItem.hashCode()) },
                        ) { carouselItem ->
                            val isCurrentItem = carouselItem.windowIndex == mediaItemsData.currentWindowIndex
                            ThumbnailItem(
                                carouselItem = carouselItem,
                                dimensions = dimensions,
                                hidePlayerThumbnail = hidePlayerThumbnail,
                                cropAlbumArt = cropAlbumArt,
                                textBackgroundColor = textBackgroundColor,
                                layoutDirection = layoutDirection,
                                onSeek = onSeekCallback,
                                activePlayer = activePlayer,
                                isPlaying = isPlaying,
                                context = context,
                                isLandscape = isLandscape,
                                isListenTogetherGuest = isListenTogetherGuest,
                                isCurrentItem = isCurrentItem,
                                currentMediaId = mediaMetadata?.id,
                                currentMediaThumbnail = mediaMetadata?.thumbnailUrl,
                                isVideoSong = isVideoSong,
                                showVideoSurface = showVideoSurface,
                                videoCropEnabled = videoCropEnabled,
                                onToggleVideoSurface = { videoSurfaceEnabled = !videoSurfaceEnabled },
                                onToggleVideoCrop = { videoCropEnabled = !videoCropEnabled },
                                onOpenFullscreenVideo = onOpenFullscreenVideo,
                            )
                        }
                    }
                }
            }
        }

        LaunchedEffect(showSeekEffect) {
            if (showSeekEffect) {
                delay(1000)
                showSeekEffect = false
            }
        }

        AnimatedVisibility(
            visible = showSeekEffect,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Text(
                text = seekDirection,
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
                    .padding(8.dp),
            )
        }
    }
}

@Composable
private fun ThumbnailHeader(
    queueTitle: String?,
    albumTitle: String?,
    textColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.fillMaxWidth().padding(horizontal = 64.dp, vertical = 8.dp),
    ) {
        Text(
            text = stringResource(R.string.now_playing),
            style = MaterialTheme.typography.titleMedium,
            color = textColor,
        )
        val playingFrom = queueTitle ?: albumTitle
        if (!playingFrom.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = playingFrom,
                style = MaterialTheme.typography.titleMedium,
                color = textColor.copy(alpha = 0.8f),
                maxLines = 1,
                modifier = Modifier.basicMarquee(),
            )
        }
    }
}

@Composable
private fun ThumbnailItem(
    carouselItem: CarouselMediaItem,
    dimensions: ThumbnailDimensions,
    hidePlayerThumbnail: Boolean,
    cropAlbumArt: Boolean,
    textBackgroundColor: Color,
    layoutDirection: LayoutDirection,
    onSeek: (String, Boolean) -> Unit,
    activePlayer: ExoPlayer?,
    isPlaying: Boolean,
    context: android.content.Context,
    isLandscape: Boolean,
    isListenTogetherGuest: Boolean,
    isCurrentItem: Boolean,
    currentMediaId: String?,
    currentMediaThumbnail: String?,
    isVideoSong: Boolean,
    showVideoSurface: Boolean,
    videoCropEnabled: Boolean,
    onToggleVideoSurface: () -> Unit,
    onToggleVideoCrop: () -> Unit,
    onOpenFullscreenVideo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val item = carouselItem.mediaItem
    val incrementalSeekSkipEnabled by rememberPreference(SeekExtraSeconds, defaultValue = false)
    var skipMultiplier by remember { mutableIntStateOf(1) }
    var lastTapTime by remember { mutableLongStateOf(0L) }
    val isCurrentVideoItem = isVideoSong && isCurrentItem && !hidePlayerThumbnail
    val videoPlayer = if (showVideoSurface && isCurrentItem) activePlayer else null
    var videoFrameVisible by remember(carouselItem.windowIndex, item.mediaId) { mutableStateOf(false) }
    LaunchedEffect(videoPlayer) {
        if (videoPlayer == null) videoFrameVisible = false
    }
    val showVideoFrame = videoPlayer != null && videoFrameVisible

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .width(dimensions.itemWidth)
            .fillMaxSize()
            .then(
                if (isLandscape) Modifier.padding(start = 16.dp, end = 8.dp)
                else Modifier.padding(horizontal = PlayerHorizontalPadding)
            )
            .pointerInput(isListenTogetherGuest, layoutDirection, activePlayer) {
                detectTapGestures(
                    onDoubleTap = { offset ->
                        if (isListenTogetherGuest) return@detectTapGestures
                        val player = activePlayer ?: return@detectTapGestures
                        val now = System.currentTimeMillis()
                        skipMultiplier = if (incrementalSeekSkipEnabled && now - lastTapTime < 1000) skipMultiplier + 1 else 1
                        lastTapTime = now

                        val skipAmount = 5000 * skipMultiplier
                        val isLeftSide = (layoutDirection == LayoutDirection.Ltr && offset.x < size.width / 2) ||
                            (layoutDirection == LayoutDirection.Rtl && offset.x > size.width / 2)
                        val pos = player.currentPosition
                        val dur = player.duration
                        if (isLeftSide) {
                            player.seekTo((pos - skipAmount).coerceAtLeast(0))
                            onSeek(context.getString(R.string.seek_backward_dynamic, skipAmount / 1000), true)
                        } else {
                            player.seekTo(if (dur > 0) (pos + skipAmount).coerceAtMost(dur) else pos + skipAmount)
                            onSeek(context.getString(R.string.seek_forward_dynamic, skipAmount / 1000), true)
                        }
                    }
                )
            },
    ) {
        val mediaOverlay: @Composable BoxScope.(Boolean) -> Unit = { isOnVideoFrame ->
            if (isCurrentVideoItem) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
                ) {
                    VideoOverlayIconButton(
                        iconRes = if (videoPlayer != null) R.drawable.music_note else R.drawable.slow_motion_video,
                        contentDescription = stringResource(
                            if (videoPlayer != null) R.string.music_video_audio_only else R.string.music_video_show_video
                        ),
                        onClick = onToggleVideoSurface,
                    )
                    if (isOnVideoFrame) {
                        VideoOverlayIconButton(
                            iconRes = if (videoCropEnabled) R.drawable.fit_screen else R.drawable.crop,
                            contentDescription = stringResource(
                                if (videoCropEnabled) R.string.music_video_fit else R.string.music_video_crop
                            ),
                            onClick = onToggleVideoCrop,
                        )
                        VideoOverlayIconButton(
                            iconRes = R.drawable.fullscreen,
                            contentDescription = stringResource(R.string.music_video_fullscreen),
                            onClick = onOpenFullscreenVideo,
                        )
                    }
                }
            }
            CastButton(
                modifier = Modifier.align(Alignment.TopEnd).padding(10.dp),
                tintColor = if (isOnVideoFrame) Color.White else textBackgroundColor,
            )
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = if (isLandscape) Modifier.fillMaxSize() else Modifier.size(dimensions.thumbnailSize),
        ) {
            if (hidePlayerThumbnail) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(dimensions.cornerRadius))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.small_icon),
                        contentDescription = stringResource(R.string.hide_player_thumbnail),
                        tint = textBackgroundColor.copy(alpha = 0.7f),
                        modifier = Modifier.size(120.dp),
                    )
                    CastButton(
                        modifier = Modifier.align(Alignment.TopEnd).padding(10.dp),
                        tintColor = textBackgroundColor,
                    )
                }
            } else {
                val artworkUri = if (item.mediaId == currentMediaId && !currentMediaThumbnail.isNullOrBlank()) {
                    currentMediaThumbnail
                } else {
                    item.mediaMetadata.artworkUri?.toString()
                }
                if (!showVideoFrame) {
                    ThumbnailImage(
                        artworkUri = artworkUri,
                        cropArtwork = cropAlbumArt,
                        cornerRadius = dimensions.cornerRadius,
                        overlay = { mediaOverlay(false) },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (videoPlayer != null) {
                    VideoSurface(
                        player = videoPlayer,
                        cropVideo = videoCropEnabled,
                        keepScreenOn = isPlaying,
                        cornerRadius = dimensions.cornerRadius,
                        onVideoFrameVisibilityChanged = { videoFrameVisible = it },
                        overlay = { if (showVideoFrame) mediaOverlay(true) },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

@Composable
private fun VideoOverlayIconButton(
    iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.58f), CircleShape)
            .border(1.dp, Color.White.copy(alpha = 0.30f), CircleShape),
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(22.dp),
        )
    }
}

/**
 * Renders player video into a TextureView while keeping Surface ownership on the TextureView
 * listener so ExoPlayer swaps (crossfade / AudioTrackPlaybackParams) rebind cleanly without
 * releasing a live Surface.
 */
@Composable
private fun VideoSurface(
    player: ExoPlayer,
    cropVideo: Boolean,
    keepScreenOn: Boolean,
    cornerRadius: Dp,
    onVideoFrameVisibilityChanged: (Boolean) -> Unit,
    overlay: @Composable BoxScope.() -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentPlayer by rememberUpdatedState(player)
    val onVisibilityChanged by rememberUpdatedState(onVideoFrameVisibilityChanged)

    var videoAspect by remember { mutableFloatStateOf(calculateVideoAspect(player.videoSize)) }
    var attachedSurface by remember { mutableStateOf<Surface?>(null) }
    var hasSelectedVideoTrack by remember(player) {
        mutableStateOf(player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO))
    }
    var hasRenderedFrame by remember { mutableStateOf(false) }

    val videoShowing = hasRenderedFrame && hasSelectedVideoTrack
    LaunchedEffect(videoShowing) { onVisibilityChanged(videoShowing) }
    DisposableEffect(Unit) { onDispose { onVisibilityChanged(false) } }

    DisposableEffect(player) {
        fun syncTrackSelection(tracks: Tracks) {
            val selected = tracks.isTypeSelected(C.TRACK_TYPE_VIDEO)
            hasSelectedVideoTrack = selected
            if (!selected) hasRenderedFrame = false
        }

        videoAspect = calculateVideoAspect(player.videoSize, fallback = videoAspect)
        syncTrackSelection(player.currentTracks)

        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                videoAspect = calculateVideoAspect(videoSize, fallback = videoAspect)
            }

            override fun onTracksChanged(tracks: Tracks) = syncTrackSelection(tracks)

            override fun onRenderedFirstFrame() {
                if (player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) {
                    hasSelectedVideoTrack = true
                    hasRenderedFrame = true
                }
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    DisposableEffect(player, attachedSurface) {
        val surface = attachedSurface
        if (surface != null && surface.isValid) player.setVideoSurface(surface)
        onDispose { surface?.let(player::clearVideoSurface) }
    }

    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        val containerW = maxWidth.value
        val containerH = if (maxHeight == Dp.Infinity) containerW else maxHeight.value
        val (frameW, frameH) = if (cropVideo) containerW to containerH else fitAspectInside(containerW, containerH, videoAspect)
        val (surfaceW, surfaceH) = if (cropVideo) fillAspectCrop(containerW, containerH, videoAspect) else frameW to frameH

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(frameW.dp, frameH.dp)
                .clip(RoundedCornerShape(cornerRadius))
                .then(if (videoShowing) Modifier.background(Color.Black) else Modifier),
        ) {
            AndroidView(
                modifier = Modifier.requiredSize(surfaceW.dp, surfaceH.dp),
                factory = { context ->
                    TextureView(context).apply {
                        isOpaque = false
                        this.keepScreenOn = keepScreenOn
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                                attachedSurface?.release()
                                attachedSurface = Surface(st)
                            }

                            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) = Unit

                            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                val oldSurface = attachedSurface
                                attachedSurface = null
                                oldSurface?.let {
                                    currentPlayer.clearVideoSurface(it)
                                    it.release()
                                }
                                return true
                            }

                            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
                                if (!hasRenderedFrame && currentPlayer.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) {
                                    hasSelectedVideoTrack = true
                                    hasRenderedFrame = true
                                }
                            }
                        }
                    }
                },
                update = { it.keepScreenOn = keepScreenOn },
            )
            overlay()
        }
    }
}

@Composable
private fun ThumbnailImage(
    artworkUri: String?,
    cropArtwork: Boolean,
    cornerRadius: Dp,
    overlay: @Composable BoxScope.() -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val imageRequest = remember(context, artworkUri) {
        ImageRequest.Builder(context)
            .data(artworkUri)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .networkCachePolicy(CachePolicy.ENABLED)
            .build()
    }
    var imageAspect by remember(artworkUri) { mutableStateOf<Float?>(null) }

    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        val containerW = maxWidth.value
        val containerH = if (maxHeight == Dp.Infinity) containerW else maxHeight.value
        val loadedAspect = imageAspect
        val frameModifier = when {
            cropArtwork -> Modifier.fillMaxSize()
            loadedAspect != null -> {
                val (w, h) = fitAspectInside(containerW, containerH, loadedAspect)
                Modifier.size(w.dp, h.dp)
            }
            else -> Modifier.size(minOf(containerW, containerH).dp)
        }

        Box(
            modifier = frameModifier
                .clip(RoundedCornerShape(cornerRadius))
                .then(if (loadedAspect == null) Modifier.background(MaterialTheme.colorScheme.surfaceVariant) else Modifier),
        ) {
            AsyncImage(
                model = imageRequest,
                contentDescription = null,
                contentScale = if (cropArtwork) ContentScale.Crop else ContentScale.Fit,
                onSuccess = { state ->
                    val image = state.result.image
                    if (image.width > 0 && image.height > 0) {
                        imageAspect = image.width.toFloat() / image.height.toFloat()
                    }
                },
                onError = { imageAspect = null },
                modifier = Modifier.fillMaxSize(),
            )
            overlay()
        }
    }
}
