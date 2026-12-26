package com.metrolist.music.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.exoplayer.ExoPlayer
import androidx.navigation.NavHostController
import coil3.imageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Precision
import coil3.size.Scale
import com.metrolist.music.photo.FrameSlideDisplay
import com.metrolist.music.photo.coilFrameOrientation
import com.metrolist.music.LocalPlayerConnection
import com.metrolist.music.LocalListenTogetherManager
import com.metrolist.music.R
import com.metrolist.music.constants.MusicVideoQuality
import com.metrolist.music.constants.MusicVideoQualityKey
import com.metrolist.music.listentogether.RoomRole
import com.metrolist.music.photo.FrameBottomProgressOverlay
import com.metrolist.music.photo.FrameLyricsOverlay
import com.metrolist.music.photo.FrameLyricsSourcePicker
import com.metrolist.music.photo.FrameCoverFallback
import com.metrolist.music.photo.FrameOverlayContent
import com.metrolist.music.photo.FramePlaybackCommand
import com.metrolist.music.photo.FramePlaybackState
import com.metrolist.music.photo.MediaStorePhotoBrowser
import com.metrolist.music.photo.PhotoFramePlayback
import com.metrolist.music.photo.SharedFrameImmersiveMode
import com.metrolist.music.photo.frameLyricsBottomClearance
import com.metrolist.music.photo.rememberFrameProgressDurationMs
import com.metrolist.music.photo.rememberPhotoFrameMvMode
import com.metrolist.music.ui.component.EnumDialog
import com.metrolist.music.ui.component.rememberFrameUiScale
import com.metrolist.music.ui.player.FullscreenMvSurface
import com.metrolist.music.utils.rememberEnumPreference
import com.metrolist.music.viewmodels.PhotoFrameViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private const val VIDEO_RENDER_TOKEN_PHONE_FRAME = "phone_photo_frame"

@Composable
fun PhotoFrameScreen(navController: NavHostController, viewModel: PhotoFrameViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state by viewModel.state.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val actionError by viewModel.error.collectAsStateWithLifecycle()
    val transfer by viewModel.transfer.collectAsStateWithLifecycle()
    val generation by viewModel.generation.collectAsStateWithLifecycle()
    var foreground by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showMediaBrowser by rememberSaveable { mutableStateOf(false) }
    var showControls by rememberSaveable { mutableStateOf(true) }
    var showLyricsPicker by rememberSaveable { mutableStateOf(false) }
    val (mvModeLoaded, mvMode, setMvMode) = rememberPhotoFrameMvMode()
    var showQualityDialog by rememberSaveable { mutableStateOf(false) }
    val (musicVideoQuality, onMusicVideoQualityChange) = rememberEnumPreference(
        MusicVideoQualityKey,
        defaultValue = MusicVideoQuality.P480,
    )
    val frameMetadata = LocalPlayerConnection.current?.mediaMetadata?.collectAsStateWithLifecycle()?.value
    val framePlayerConnection = LocalPlayerConnection.current
    val flowPlayer by framePlayerConnection?.service?.playerFlow?.collectAsState()
        ?: remember { mutableStateOf<ExoPlayer?>(null) }
    val activePlayer = flowPlayer ?: remember(framePlayerConnection) {
        runCatching { framePlayerConnection?.player }.getOrNull()
    }
    val playerError by framePlayerConnection?.error?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf(null) }
    val activeQualityLabel by framePlayerConnection?.service?.currentVideoQualityLabel?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf<String?>(null) }
    val availableVideoQualities by framePlayerConnection?.service?.currentAvailableVideoQualities?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf<List<MusicVideoQuality>>(emptyList()) }
    val selectableQualities = remember(availableVideoQualities) {
        availableVideoQualities.ifEmpty { MusicVideoQuality.entries }
    }
    val effectiveQuality = remember(selectableQualities, musicVideoQuality) {
        selectableQualities.lastOrNull { it.maxHeight <= musicVideoQuality.maxHeight }
            ?: selectableQualities.first()
    }
    val isVideoSong = frameMetadata?.isVideoSong == true
    val shouldDecodeVideo = mvMode && isVideoSong && playerError == null && foreground
    var videoFrameVisible by remember(frameMetadata?.id, mvMode) { mutableStateOf(false) }
    LaunchedEffect(shouldDecodeVideo, activePlayer) {
        if (!shouldDecodeVideo || activePlayer == null) {
            videoFrameVisible = false
        }
    }
    LaunchedEffect(mvMode, isVideoSong) {
        if (!mvMode || !isVideoSong) {
            showQualityDialog = false
        }
    }
    val frameService = framePlayerConnection?.service
    DisposableEffect(mvMode, foreground, frameService) {
        val active = mvMode && foreground
        if (active && frameService != null) {
            frameService.acquireFrameMvMode(VIDEO_RENDER_TOKEN_PHONE_FRAME)
            frameService.acquireVideoRender(VIDEO_RENDER_TOKEN_PHONE_FRAME)
        }
        onDispose {
            if (active && frameService != null) {
                frameService.releaseVideoRender(VIDEO_RENDER_TOKEN_PHONE_FRAME)
                frameService.releaseFrameMvMode(VIDEO_RENDER_TOKEN_PHONE_FRAME)
            }
        }
    }
    val progressDurationMs = rememberFrameProgressDurationMs()
    var scrubPreviewMs by remember(frameMetadata?.id) { mutableStateOf<Long?>(null) }
    val pickerScope = rememberCoroutineScope()
    LaunchedEffect(showControls, showSettings, showMediaBrowser, showLyricsPicker, showQualityDialog, foreground) {
        if (!showControls || showSettings || showMediaBrowser || showLyricsPicker || showQualityDialog || !foreground) {
            scrubPreviewMs = null
        }
    }
    val exit: () -> Unit = {
        if (!navController.popBackStack()) navController.navigate(Screens.Home.route) { launchSingleTop = true }
    }
    BackHandler(enabled = !showSettings && !showMediaBrowser && !showLyricsPicker && !showQualityDialog, onBack = exit)

    DisposableEffect(lifecycle, viewModel) {
        // Rotation recreates the activity but retains the ViewModel; skip teardown
        // then so the shuffle order and current photo survive and only the layout changes.
        fun isConfigChange(): Boolean = context.findActivity()?.isChangingConfigurations == true
        val observer = LifecycleEventObserver { _, _ ->
            foreground = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            if (foreground) {
                viewModel.initialize()
            } else if (!isConfigChange()) {
                viewModel.cancelOperation()
            }
        }
        lifecycle.addObserver(observer)
        if (foreground) viewModel.initialize()
        onDispose {
            lifecycle.removeObserver(observer)
            if (!isConfigChange()) viewModel.cancelOperation()
        }
    }
    // The photo receiver (photo transfer + song requests) runs for as long as
    // this frame screen is in the foreground; leaving the screen stops it and
    // the settings panel no longer controls the lifecycle.
    LaunchedEffect(foreground) {
        if (foreground) viewModel.startReceiver() else viewModel.stopReceiver()
    }
    DisposableEffect(Unit) {
        onDispose { viewModel.stopReceiver() }
    }
    DisposableEffect(framePlayerConnection) {
        viewModel.attachPlayer(framePlayerConnection)
        onDispose { viewModel.attachPlayer(null) }
    }
    val listenTogether = LocalListenTogetherManager.current
    LaunchedEffect(listenTogether) {
        listenTogether?.role?.collect { role ->
            viewModel.attachGuestRole(role == RoomRole.GUEST)
        }
    }
    SharedFrameImmersiveMode(foreground)

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        // Bound decoding even on a 4K display; never decode at the photo's original size.
        val factor = (1920f / maxOf(constraints.maxWidth, constraints.maxHeight).coerceAtLeast(1)).coerceAtMost(1f)
        val width = (constraints.maxWidth * factor).toInt().coerceAtLeast(1)
        val height = (constraints.maxHeight * factor).toInt().coerceAtLeast(1)
        val uris = remember(state.photos) { state.photos.map { it.uri } }
        // ViewModel-retained: rotation reuses the shuffle order and resumes at the current photo.
        val session = viewModel.playbackSession(uris, generation)
        val isLandscape = constraints.maxWidth > constraints.maxHeight
        val landscapeNow by rememberUpdatedState(isLandscape)
        // Scale clock, song info, icons and padding with the short edge so a
        // 720dp head unit renders larger than a 360dp phone.
        val uiScale = rememberFrameUiScale()
        // Decode size follows the latest layout without restarting playback:
        // rotation (activity recreation) re-decodes the current photo at the new
        // size, while a plain resize applies the new size to later photos.
        val decodeSize by rememberUpdatedState(width to height)
        val reducedMotion = remember(context) {
            runCatching {
                Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
            }.getOrDefault(false)
        }
        // Keep the current slide visible while settings or pickers are open so closing
        // them never flashes black; release bitmaps only when leaving the foreground or clearing photos.
        var slides by remember(session, foreground) {
            mutableStateOf(FramePlaybackState<coil3.Image>())
        }
        val fade = remember { Animatable(0f) }

        LaunchedEffect(session, state.settings.intervalSeconds, foreground, showSettings, showMediaBrowser, showLyricsPicker, mvModeLoaded, mvMode) {
            if (!mvModeLoaded || mvMode || !foreground || uris.isEmpty()) {
                slides = FramePlaybackState()
                return@LaunchedEffect
            }
            if (showSettings || showMediaBrowser || showLyricsPicker) return@LaunchedEffect
            val playback = PhotoFramePlayback<coil3.Image>(
                load = { uri ->
                    val photoUri = uri.toUri()
                    require(photoUri.scheme == "content" || photoUri.scheme == "file")
                    val (decodeWidth, decodeHeight) = decodeSize
                    val request = ImageRequest.Builder(context)
                        .data(photoUri)
                        .size(decodeWidth, decodeHeight)
                        .scale(Scale.FIT)
                        .precision(Precision.EXACT)
                        .memoryCachePolicy(CachePolicy.DISABLED)
                        .diskCachePolicy(CachePolicy.DISABLED)
                        .networkCachePolicy(CachePolicy.DISABLED)
                        .build()
                    (context.imageLoader.execute(request) as? SuccessResult)?.image
                },
                onUnreadable = viewModel::markUnreadable,
                unavailableUris = viewModel::unavailableUris,
            )
            playback.play(
                session,
                state.settings.intervalSeconds * 1000L,
                isLandscape = { landscapeNow },
                orientationOf = ::coilFrameOrientation,
            ) { slides = it }
            // Keep image ownership within this effect, including single-photo/empty states.
            kotlinx.coroutines.awaitCancellation()
        }
        LaunchedEffect(slides.incoming) {
            fade.snapTo(0f)
            if (slides.incoming != null) {
                if (reducedMotion) fade.snapTo(1f) else fade.animateTo(1f, tween(350))
            }
        }

        val scale = if (state.settings.crop) ContentScale.Crop else ContentScale.Fit
        // No photo to show (nothing imported or every photo unreadable):
        // fall back to the current song's cover instead of a black screen.
        val showCoverFallback = uris.isEmpty() || slides.exhausted
        val toggleLabel = stringResource(R.string.photo_frame_toggle_controls)
        val photoTapInteraction = remember { MutableInteractionSource() }
        Box(
            Modifier.fillMaxSize().clickable(
                interactionSource = photoTapInteraction,
                indication = null,
                onClickLabel = toggleLabel,
            ) { showControls = !showControls },
            contentAlignment = Alignment.Center,
        ) {
            if (mvMode) {
                if (shouldDecodeVideo && activePlayer != null) {
                    FullscreenMvSurface(
                        player = activePlayer,
                        mediaId = frameMetadata?.id,
                        onVideoFrameVisibilityChanged = { videoFrameVisible = it },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (!videoFrameVisible) {
                    FrameCoverFallback(frameMetadata?.thumbnailUrl, ContentScale.Fit)
                }
            } else if (mvModeLoaded) {
                if (showCoverFallback) FrameCoverFallback(frameMetadata?.thumbnailUrl, scale)
                FrameSlideDisplay(slides.current, isLandscape, scale)
                slides.incoming?.let { incoming ->
                    FrameSlideDisplay(incoming, isLandscape, scale, Modifier.graphicsLayer { alpha = fade.value })
                }
                if (uris.isEmpty() && frameMetadata == null && !busy) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = Color.White.copy(alpha = 0.08f),
                        modifier = Modifier.align(Alignment.Center).padding(horizontal = 32.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                painterResource(R.drawable.insert_photo),
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.85f),
                                modifier = Modifier.size(40.dp),
                            )
                            Text(
                                text = stringResource(R.string.photo_frame_empty),
                                color = Color.White,
                                style = MaterialTheme.typography.bodyLarge,
                                textAlign = TextAlign.Center,
                            )
                            Button(
                                onClick = { showSettings = true },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Icon(painterResource(R.drawable.settings), null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.photo_frame_settings))
                            }
                        }
                    }
                }
            }
        }
        val overlayOverlaysHidden = !showSettings && !showMediaBrowser && !showLyricsPicker && !showQualityDialog
        val controlsDuration = if (reducedMotion) 0 else 200
        val lyricsBottomPadding by animateDpAsState(
            targetValue = frameLyricsBottomClearance(
                showControls = showControls,
                hasProgress = progressDurationMs > 0L && overlayOverlaysHidden,
                uiScale = uiScale,
            ),
            animationSpec = tween(controlsDuration),
            label = "Frame lyrics bottom clearance",
        )
        if (state.settings.showLyrics && !showSettings && !showMediaBrowser) {
            FrameLyricsOverlay(
                uiScale = uiScale,
                extraBottomPadding = lyricsBottomPadding,
                previewPositionMs = scrubPreviewMs,
            )
        }
        if (overlayOverlaysHidden) {
            FrameBottomProgressOverlay(
                showControls = showControls,
                active = foreground,
                durationMs = progressDurationMs,
                uiScale = uiScale,
                reducedMotion = reducedMotion,
                previewPositionMs = scrubPreviewMs,
                onPreviewPositionChange = { scrubPreviewMs = it },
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
                Modifier.fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.82f), Color.Black.copy(alpha = 0.58f), Color.Transparent)))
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
                    showClock = state.settings.showClock,
                    clockActive = foreground,
                    showSongInfo = state.settings.showSongInfo,
                    showLyrics = state.settings.showLyrics,
                    canPreviousPhoto = !mvMode && uris.size > 1,
                    canNextPhoto = !mvMode && uris.size > 1,
                    textColor = Color.White,
                    onSettings = { showSettings = true },
                    onPreviousPhoto = { session.request(FramePlaybackCommand.PREVIOUS) },
                    onNextPhoto = { session.request(FramePlaybackCommand.NEXT) },
                    onSwitchLyrics = { showLyricsPicker = true },
                    onShowLyrics = {
                        val current = viewModel.state.value.settings
                        viewModel.updateSettings(current.copy(showLyrics = true))
                    },
                    showMvModeToggle = true,
                    mvMode = mvMode,
                    musicVideoQuality = effectiveQuality,
                    activeQualityLabel = activeQualityLabel,
                    onToggleMvMode = {
                        val next = !mvMode
                        setMvMode(next)
                        if (!next) showQualityDialog = false
                    },
                    onOpenQualityPicker = { showQualityDialog = true },
                )
                if (mvModeLoaded && !mvMode) {
                    val error = actionError ?: state.error
                    if (error != null) Text(stringResource(frameErrorMessage(error)), color = Color.White, style = MaterialTheme.typography.bodySmall)
                    else if (slides.exhausted) Text(stringResource(R.string.photo_frame_unreadable), color = Color.White)
                }
            }
        }
    }
    val lyricsPickerMetadata = if (showLyricsPicker) frameMetadata else null
    lyricsPickerMetadata?.let { metadata ->
        FrameLyricsSourcePicker(
            metadata = metadata,
            onDismiss = { showLyricsPicker = false },
            onPickLyric = {
                // New lyrics replace the old timing, so the previous per-song
                // offset no longer applies. Atomic reset for the picked track.
                pickerScope.launch(Dispatchers.IO) {
                    runCatching {
                        framePlayerConnection?.database?.query {
                            resetLyricsOffset(metadata.id)
                        }
                    }
                }
            },
            onHideLyrics = {
                val current = viewModel.state.value.settings
                viewModel.updateSettings(current.copy(showLyrics = false))
            },
        )
    }
    if (showQualityDialog) {
        EnumDialog(
            onDismiss = { showQualityDialog = false },
            onSelect = { selected ->
                onMusicVideoQualityChange(selected)
                showQualityDialog = false
            },
            title = stringResource(R.string.music_video_quality),
            current = effectiveQuality,
            values = selectableQualities,
            valueText = { it.label },
        )
    }
    if (showMediaBrowser) {
        MediaStorePhotoBrowser(
            onDismiss = { showMediaBrowser = false },
            onPhotosSelected = { uris ->
                showMediaBrowser = false
                viewModel.addPhotos(uris)
            },
        )
    } else if (showSettings) {
        PhotoFrameSettingsPanel(
            state = state,
            busy = busy,
            error = actionError ?: state.error,
            transfer = transfer,
            onDismiss = { showSettings = false; viewModel.dismissError() },
            onBrowsePhotos = { showMediaBrowser = true },
            onRescan = viewModel::rescan,
            onRemove = viewModel::removeSource,
            onClear = viewModel::clear,
            onClearReceived = viewModel::clearReceived,
            onCancelScan = viewModel::cancelOperation,
            onSettings = viewModel::updateSettings,
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
