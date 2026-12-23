package com.metrolist.music.ui.player

import android.provider.Settings
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.navigation.NavHostController
import com.metrolist.music.LocalPlayerConnection
import com.metrolist.music.R
import com.metrolist.music.constants.MusicVideoPlaybackKey
import com.metrolist.music.constants.MusicVideoQuality
import com.metrolist.music.constants.MusicVideoQualityKey
import com.metrolist.music.photo.FRAME_ICON_BUTTON_BASELINE_DP
import com.metrolist.music.photo.FrameBottomProgressOverlay
import com.metrolist.music.photo.FrameCoverFallback
import com.metrolist.music.photo.FrameIcon
import com.metrolist.music.photo.FrameLyricsOverlay
import com.metrolist.music.photo.FrameLyricsSourcePicker
import com.metrolist.music.photo.FrameOverlayContent
import com.metrolist.music.photo.SharedFrameImmersiveMode
import com.metrolist.music.photo.frameLyricsBottomClearance
import com.metrolist.music.photo.rememberFrameProgressDurationMs
import com.metrolist.music.ui.component.EnumDialog
import com.metrolist.music.ui.component.rememberFrameUiScale
import com.metrolist.music.ui.screens.Screens
import com.metrolist.music.utils.rememberEnumPreference
import com.metrolist.music.utils.rememberPreference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val VIDEO_RENDER_TOKEN_MV_KTV = "mv_ktv"
private const val MV_KTV_CONTROLS_AUTO_HIDE_MS = 5_000L

@Composable
fun MvKtvScreen(navController: NavHostController) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val playerConnection = LocalPlayerConnection.current
    val flowPlayer by playerConnection?.service?.playerFlow?.collectAsState()
        ?: remember { mutableStateOf<ExoPlayer?>(null) }
    val activePlayer = flowPlayer ?: remember(playerConnection) {
        runCatching { playerConnection?.player }.getOrNull()
    }
    val metadata by playerConnection?.mediaMetadata?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf(null) }
    val isPlaying by playerConnection?.isEffectivelyPlaying?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf(false) }
    val error by playerConnection?.error?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf(null) }
    val activeQualityLabel by playerConnection?.service?.currentVideoQualityLabel?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf<String?>(null) }
    val availableVideoQualities by playerConnection?.service?.currentAvailableVideoQualities?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf<List<MusicVideoQuality>>(emptyList()) }

    val musicVideoPlayback by rememberPreference(MusicVideoPlaybackKey, defaultValue = false)
    val (musicVideoQuality, onMusicVideoQualityChange) = rememberEnumPreference(
        MusicVideoQualityKey,
        defaultValue = MusicVideoQuality.P480,
    )
    val selectableQualities = remember(availableVideoQualities) {
        availableVideoQualities.ifEmpty { MusicVideoQuality.entries }
    }
    val effectiveQuality = remember(selectableQualities, musicVideoQuality) {
        selectableQualities.lastOrNull { it.maxHeight <= musicVideoQuality.maxHeight }
            ?: selectableQualities.first()
    }

    var foreground by remember(lifecycle) {
        mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            foreground = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    var showControls by rememberSaveable { mutableStateOf(true) }
    var showLyrics by rememberSaveable { mutableStateOf(true) }
    var showLyricsPicker by rememberSaveable { mutableStateOf(false) }
    var showQualityDialog by rememberSaveable { mutableStateOf(false) }
    var interactionTick by remember { mutableIntStateOf(0) }

    val progressDurationMs = rememberFrameProgressDurationMs()
    var scrubPreviewMs by remember(metadata?.id) { mutableStateOf<Long?>(null) }
    val pickerScope = rememberCoroutineScope()

    val isVideoSong = musicVideoPlayback && metadata?.isVideoSong == true
    val shouldDecodeVideo = isVideoSong && error == null && foreground

    DisposableEffect(shouldDecodeVideo, playerConnection) {
        val service = playerConnection?.service
        if (shouldDecodeVideo && service != null) {
            service.acquireVideoRender(VIDEO_RENDER_TOKEN_MV_KTV)
        }
        onDispose {
            if (shouldDecodeVideo) {
                service?.releaseVideoRender(VIDEO_RENDER_TOKEN_MV_KTV)
            }
        }
    }

    // Clear scrub preview when controls hide or modals open.
    LaunchedEffect(showControls, showLyricsPicker, showQualityDialog, foreground) {
        if (!showControls || showLyricsPicker || showQualityDialog || !foreground) {
            scrubPreviewMs = null
        }
    }

    // Auto-hide controls after 5 seconds of inactivity while playing.
    LaunchedEffect(showControls, isPlaying, showLyricsPicker, showQualityDialog, scrubPreviewMs, interactionTick) {
        if (showControls && isPlaying && !showLyricsPicker && !showQualityDialog && scrubPreviewMs == null) {
            delay(MV_KTV_CONTROLS_AUTO_HIDE_MS)
            showControls = false
        }
    }

    val exit: () -> Unit = {
        if (!navController.popBackStack()) {
            navController.navigate(Screens.Home.route) { launchSingleTop = true }
        }
    }
    BackHandler(enabled = !showLyricsPicker && !showQualityDialog, onBack = exit)

    SharedFrameImmersiveMode(foreground)

    val reducedMotion = remember(context) {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
    val controlsDuration = if (reducedMotion) 0 else 200
    val overlaysHidden = !showLyricsPicker && !showQualityDialog

    var videoFrameVisible by remember(metadata?.id) { mutableStateOf(false) }
    LaunchedEffect(shouldDecodeVideo, activePlayer) {
        if (!shouldDecodeVideo || activePlayer == null) {
            videoFrameVisible = false
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val uiScale = rememberFrameUiScale()
        val tapInteraction = remember { MutableInteractionSource() }
        val toggleLabel = stringResource(R.string.photo_frame_toggle_controls)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = tapInteraction,
                    indication = null,
                    onClickLabel = toggleLabel,
                ) {
                    showControls = !showControls
                    if (showControls) interactionTick++
                },
            contentAlignment = Alignment.Center,
        ) {
            if (shouldDecodeVideo && activePlayer != null) {
                FullscreenMvSurface(
                    player = activePlayer,
                    mediaId = metadata?.id,
                    onVideoFrameVisibilityChanged = { videoFrameVisible = it },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (!videoFrameVisible) {
                FrameCoverFallback(
                    thumbnailUrl = metadata?.thumbnailUrl,
                    scale = ContentScale.Fit,
                )
            }
        }

        val lyricsBottomPadding by animateDpAsState(
            targetValue = frameLyricsBottomClearance(
                showControls = showControls,
                hasProgress = progressDurationMs > 0L && overlaysHidden,
                uiScale = uiScale,
            ),
            animationSpec = tween(controlsDuration),
            label = "MV KTV lyrics bottom clearance",
        )
        if (showLyrics && overlaysHidden) {
            FrameLyricsOverlay(
                textColor = Color.White,
                uiScale = uiScale,
                extraBottomPadding = lyricsBottomPadding,
                previewPositionMs = scrubPreviewMs,
            )
        }
        if (overlaysHidden) {
            FrameBottomProgressOverlay(
                showControls = showControls,
                active = foreground,
                durationMs = progressDurationMs,
                uiScale = uiScale,
                reducedMotion = reducedMotion,
                previewPositionMs = scrubPreviewMs,
                onPreviewPositionChange = { preview ->
                    scrubPreviewMs = preview
                    if (preview != null) interactionTick++
                },
            )
        }

        val overlayTapInteraction = remember { MutableInteractionSource() }
        AnimatedVisibility(
            visible = showControls,
            enter = fadeIn(tween(controlsDuration)),
            exit = fadeOut(tween(controlsDuration)),
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.Black.copy(alpha = 0.82f),
                                Color.Black.copy(alpha = 0.56f),
                                Color.Transparent,
                            ),
                        ),
                    )
                    .clickable(
                        interactionSource = overlayTapInteraction,
                        indication = null,
                        onClickLabel = toggleLabel,
                    ) { showControls = false }
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .verticalScroll(rememberScrollState())
                    .padding(start = 4.dp * uiScale, end = 4.dp * uiScale, top = 4.dp * uiScale, bottom = 0.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp * uiScale),
            ) {
                FrameOverlayContent(
                    uiScale = uiScale,
                    showClock = true,
                    clockActive = foreground,
                    showSongInfo = true,
                    showLyrics = showLyrics,
                    showPhotoNavigation = false,
                    showSettingsButton = false,
                    textColor = Color.White,
                    onSwitchLyrics = { showLyricsPicker = true },
                    onShowLyrics = {
                        interactionTick++
                        showLyrics = true
                    },
                    onUserInteraction = { interactionTick++ },
                    extraControls = {
                        MvKtvTogglePill(
                            text = stringResource(
                                if (showLyrics) R.string.mv_ktv_lyrics_on else R.string.mv_ktv_lyrics_off,
                            ),
                            active = showLyrics,
                            uiScale = uiScale,
                            onClick = {
                                interactionTick++
                                showLyrics = !showLyrics
                            },
                        )
                        if (isVideoSong) {
                            val qualityChipText = activeQualityLabel ?: effectiveQuality.label
                            MvKtvTogglePill(
                                text = qualityChipText,
                                active = false,
                                uiScale = uiScale,
                                onClick = {
                                    interactionTick++
                                    showQualityDialog = true
                                },
                            )
                        }
                        FrameIcon(
                            icon = R.drawable.fullscreen_exit,
                            label = stringResource(R.string.music_video_exit_fullscreen),
                            uiScale = uiScale,
                            textColor = Color.White,
                            onClick = exit,
                        )
                    },
                )
            }
        }
    }

    val lyricsPickerMetadata = if (showLyricsPicker) metadata else null
    lyricsPickerMetadata?.let { currentMeta ->
        FrameLyricsSourcePicker(
            metadata = currentMeta,
            onDismiss = {
                showLyricsPicker = false
                interactionTick++
            },
            onPickLyric = {
                pickerScope.launch(Dispatchers.IO) {
                    runCatching {
                        playerConnection?.database?.query {
                            resetLyricsOffset(currentMeta.id)
                        }
                    }
                }
            },
            showLyrics = showLyrics,
            onToggleShowLyrics = {
                interactionTick++
                showLyrics = !showLyrics
            },
        )
    }

    if (showQualityDialog) {
        EnumDialog(
            onDismiss = {
                showQualityDialog = false
                interactionTick++
            },
            onSelect = { selected ->
                onMusicVideoQualityChange(selected)
                showQualityDialog = false
                interactionTick++
            },
            title = stringResource(R.string.music_video_quality),
            current = effectiveQuality,
            values = selectableQualities,
            valueText = { it.label },
        )
    }
}

@Composable
private fun MvKtvTogglePill(
    text: String,
    active: Boolean,
    uiScale: Float,
    onClick: () -> Unit,
) {
    val pillHeight = (FRAME_ICON_BUTTON_BASELINE_DP * 0.8f).dp * uiScale
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = if (active) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.16f),
        contentColor = if (active) MaterialTheme.colorScheme.onPrimary else Color.White,
        border = if (active) null else BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
        modifier = Modifier
            .padding(horizontal = 3.dp * uiScale)
            .height(pillHeight),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 10.dp * uiScale),
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = MaterialTheme.typography.labelLarge.fontSize * uiScale.coerceAtMost(1.6f),
                ),
                maxLines = 1,
            )
        }
    }
}

/**
 * Fullscreen MV surface backed by a hardware-composited [SurfaceView] so Android's HWC
 * renders decoded H.264 frames directly without an extra GPU texture copy on UIS7862 head units.
 */
@Composable
internal fun FullscreenMvSurface(
    player: ExoPlayer,
    onVideoFrameVisibilityChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    mediaId: String? = null,
) {
    var videoAspect by remember { mutableFloatStateOf(calculateVideoAspect(player.videoSize)) }
    var hasSelectedVideoTrack by remember(player) {
        mutableStateOf(player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO))
    }
    var hasRenderedFrame by remember { mutableStateOf(false) }
    var surfaceViewRef by remember { mutableStateOf<SurfaceView?>(null) }

    val videoShowing = hasRenderedFrame && hasSelectedVideoTrack
    LaunchedEffect(videoShowing, mediaId) { onVideoFrameVisibilityChanged(videoShowing) }
    DisposableEffect(Unit) { onDispose { onVideoFrameVisibilityChanged(false) } }

    DisposableEffect(player) {
        fun syncTrackSelection(tracks: Tracks) {
            val selected = tracks.isTypeSelected(C.TRACK_TYPE_VIDEO)
            hasSelectedVideoTrack = selected
            if (!selected) hasRenderedFrame = false
        }

        videoAspect = calculateVideoAspect(player.videoSize, fallback = videoAspect)
        syncTrackSelection(player.currentTracks)
        if (player.videoSize.width > 0 && player.videoSize.height > 0 && hasSelectedVideoTrack) {
            hasRenderedFrame = true
        }

        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                videoAspect = calculateVideoAspect(videoSize, fallback = videoAspect)
                if (videoSize.width > 0 && videoSize.height > 0 && player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) {
                    hasSelectedVideoTrack = true
                    hasRenderedFrame = true
                }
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
        onDispose {
            player.removeListener(listener)
        }
    }

    DisposableEffect(player, surfaceViewRef) {
        val view = surfaceViewRef
        if (view != null) {
            player.setVideoSurfaceView(view)
        }
        onDispose {
            if (view != null) {
                player.clearVideoSurfaceView(view)
            }
        }
    }

    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        val containerW = maxWidth.value
        val containerH = if (maxHeight == androidx.compose.ui.unit.Dp.Infinity) containerW else maxHeight.value
        val (frameW, frameH) = fitAspectInside(containerW, containerH, videoAspect)

        AndroidView(
            modifier = Modifier.size(frameW.dp, frameH.dp),
            factory = { ctx ->
                SurfaceView(ctx).also { surfaceViewRef = it }
            },
            update = { view ->
                if (surfaceViewRef !== view) surfaceViewRef = view
            },
        )
    }
}
