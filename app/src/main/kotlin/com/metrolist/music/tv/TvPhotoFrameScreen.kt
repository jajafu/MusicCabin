package com.metrolist.music.tv

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.text.format.DateFormat
import android.view.KeyEvent as AndroidKeyEvent
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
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
import coil3.imageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Precision
import coil3.size.Scale
import com.metrolist.music.photo.FrameSlideDisplay
import com.metrolist.music.photo.FrameCoverFallback
import com.metrolist.music.photo.coilFrameOrientation
import com.metrolist.music.LocalListenTogetherManager
import com.metrolist.music.LocalPlayerConnection
import com.metrolist.music.R
import com.metrolist.music.listentogether.RoomRole
import com.metrolist.music.photo.FRAME_CONTROL_ICON_LIFT_DP
import com.metrolist.music.photo.FRAME_ICON_BASELINE_DP
import com.metrolist.music.photo.FRAME_ICON_BUTTON_BASELINE_DP
import com.metrolist.music.photo.FRAME_ICON_SPACING_DP
import com.metrolist.music.photo.FRAME_ROW_SPACING_DP
import com.metrolist.music.photo.FRAME_TEXT_BASELINE_SCALE
import com.metrolist.music.photo.FrameLyricsOverlay
import com.metrolist.music.photo.FrameLyricsSourcePicker
import com.metrolist.music.photo.FramePhotoOrientation
import com.metrolist.music.photo.FramePhotoReceiver
import com.metrolist.music.photo.cachedOrientation
import com.metrolist.music.photo.FramePlaybackCommand
import com.metrolist.music.photo.FramePlaybackState
import com.metrolist.music.photo.FramePlaybackSession
import com.metrolist.music.photo.MediaStorePhotoBrowser
import com.metrolist.music.photo.PhotoFramePlayback
import com.metrolist.music.photo.TvFrameBottomProgressOverlay
import com.metrolist.music.photo.TvFrameSeekRequest
import com.metrolist.music.photo.frameLyricsBottomClearance
import com.metrolist.music.photo.rememberFrameProgressDurationMs
import com.metrolist.music.playback.audio.VocalReductionController
import com.metrolist.music.ui.component.AutoResizeText
import com.metrolist.music.ui.component.FontSizeRange
import com.metrolist.music.ui.component.rememberFrameUiScale
import com.metrolist.music.ui.screens.frameErrorMessage
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun TvPhotoFrameScreen(onExit: () -> Unit, viewModel: TvPhotoFrameViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state by viewModel.state.collectAsStateWithLifecycle()
    val displayError by viewModel.displayError.collectAsStateWithLifecycle()
    val generation by viewModel.generation.collectAsStateWithLifecycle()
    val source by viewModel.source.collectAsStateWithLifecycle()
    var foreground by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showMediaBrowser by rememberSaveable { mutableStateOf(false) }
    var showControls by rememberSaveable { mutableStateOf(true) }
    var showLyricsPicker by rememberSaveable { mutableStateOf(false) }
    val frameMetadata = LocalPlayerConnection.current?.mediaMetadata?.collectAsStateWithLifecycle()?.value
    val framePlayerConnection = LocalPlayerConnection.current
    val progressDurationMs = rememberFrameProgressDurationMs()
    val hasProgress = progressDurationMs > 0L
    var scrubPreviewMs by remember(frameMetadata?.id) { mutableStateOf<Long?>(null) }
    val pickerScope = rememberCoroutineScope()
    val frameFocus = remember { FocusRequester() }
    val topControlsFocus = remember { FocusRequester() }
    val progressFocus = remember { FocusRequester() }
    var pendingProgressFocus by remember { mutableStateOf(false) }
    var progressFocused by remember { mutableStateOf(false) }
    var externalSeekId by remember { mutableStateOf(0) }
    var externalSeekRequest by remember { mutableStateOf<TvFrameSeekRequest?>(null) }
    var revealKeyCode by remember { mutableStateOf<Int?>(null) }
    val role = LocalListenTogetherManager.current?.role?.collectAsStateWithLifecycle()?.value
    val canSeekMediaKey = hasProgress && role != RoomRole.GUEST
    BackHandler(enabled = !showSettings && !showMediaBrowser && !showLyricsPicker) {
        when {
            scrubPreviewMs != null -> scrubPreviewMs = null
            showControls -> onExit()
            else -> showControls = true
        }
    }
    LaunchedEffect(showControls, showSettings, showMediaBrowser, showLyricsPicker, foreground) {
        if (!showControls || showSettings || showMediaBrowser || showLyricsPicker || !foreground) {
            scrubPreviewMs = null
            progressFocused = false
        }
    }
    LaunchedEffect(showControls) {
        if (!showControls) {
            withFrameNanos { }
            frameFocus.requestFocus()
        }
    }
    LaunchedEffect(showControls, pendingProgressFocus, hasProgress) {
        if (showControls && pendingProgressFocus && hasProgress) {
            withFrameNanos { }
            runCatching { progressFocus.requestFocus() }
            pendingProgressFocus = false
        }
    }

    DisposableEffect(lifecycle, viewModel) {
        val observer = LifecycleEventObserver { _, _ ->
            foreground = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            if (foreground) viewModel.initialize() else viewModel.cancelOperation()
        }
        lifecycle.addObserver(observer)
        if (foreground) viewModel.initialize()
        onDispose {
            lifecycle.removeObserver(observer)
            viewModel.cancelOperation()
        }
    }
    // The photo receiver (photo transfer + song requests) runs for as long as
    // this frame screen is in the foreground; leaving the screen stops it and
    // the settings panel no longer controls the lifecycle.
    LaunchedEffect(foreground) {
        if (foreground) viewModel.startReceiver() else viewModel.stopReceiver()
    }
    // Leaving the screen does not always stop the owner's lifecycle first (the
    // TV frame page is swapped out directly), so stop the receiver on dispose.
    DisposableEffect(Unit) {
        onDispose {
            // The TV frame's view model is activity-scoped, so onCleared does not
            // fire on page switch: end the vocal reduction session here instead,
            // except during activity recreation for configuration changes.
            if (context.findActivity()?.isChangingConfigurations != true) {
                VocalReductionController.endSession()
            }
            viewModel.stopReceiver()
        }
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
    FrameImmersiveMode(foreground)

    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color.Black)
            .focusRequester(frameFocus)
            .onPreviewKeyEvent { event ->
                val keyCode = event.nativeKeyEvent.keyCode
                if (keyCode == revealKeyCode) {
                    if (event.type == KeyEventType.KeyUp) revealKeyCode = null
                    true
                } else if (event.type == KeyEventType.KeyDown && keyCode == AndroidKeyEvent.KEYCODE_MENU) {
                    revealKeyCode = keyCode
                    showControls = !showControls
                    true
                } else if (
                    !showSettings && !showMediaBrowser && !showLyricsPicker && !progressFocused &&
                    canSeekMediaKey &&
                    (keyCode == AndroidKeyEvent.KEYCODE_MEDIA_FAST_FORWARD || keyCode == AndroidKeyEvent.KEYCODE_MEDIA_REWIND)
                ) {
                    if (event.type == KeyEventType.KeyDown) {
                        if (!showControls) showControls = true
                        pendingProgressFocus = true
                        val direction = if (keyCode == AndroidKeyEvent.KEYCODE_MEDIA_FAST_FORWARD) 1 else -1
                        externalSeekId++
                        externalSeekRequest = TvFrameSeekRequest(
                            id = externalSeekId,
                            direction = direction,
                            repeatCount = event.nativeKeyEvent.repeatCount,
                        )
                    }
                    true
                } else if (!showControls && event.type == KeyEventType.KeyDown && isFrameRevealKey(keyCode)) {
                    revealKeyCode = keyCode
                    showControls = true
                    true
                } else false
            }.focusable(),
    ) {
        // Bound decoding even on a 4K display; never decode at the photo's original size.
        val factor = (1920f / maxOf(constraints.maxWidth, constraints.maxHeight).coerceAtLeast(1)).coerceAtMost(1f)
        val width = (constraints.maxWidth * factor).toInt().coerceAtLeast(1)
        val height = (constraints.maxHeight * factor).toInt().coerceAtLeast(1)
        val isLandscape = constraints.maxWidth > constraints.maxHeight
        // One pass over the catalog: the filtered URIs for playback plus the
        // screen-matching candidates, from which one random photo is pinned
        // first so every start opens on a different photo while the opening
        // slide still needs no trial decodes. The pick is remembered by
        // candidate content, so playback-state churn (e.g. a photo marked
        // unreadable) keeps the opening slide and the running session stable.
        // Bounds are only a hint and the decoded bitmap still governs pairing,
        // with a graceful fallback when stale.
        val (uris, pinnedCandidates) = remember(state.photos, state.sources, source, isLandscape) {
            val want = if (isLandscape) FramePhotoOrientation.LANDSCAPE else FramePhotoOrientation.PORTRAIT
            val orientationBySource = state.sources.associate { it.uri to it.cachedOrientation() }
            val filtered = state.photos.filter { photo ->
                val imported = FramePhotoReceiver.isImportedUri(context, photo.uri)
                if (source == TvPhotoFrameViewModel.Source.TRANSFER) imported else !imported
            }
            filtered.map { it.uri } to
                filtered.filter { orientationBySource[it.sourceUri] == want }.map { it.uri }
        }
        val preferredFirst = remember(uris, generation) { pinnedCandidates.randomOrNull() }
        val session = remember(uris, generation, preferredFirst) { FramePlaybackSession(uris, preferredFirst = preferredFirst) }
        val landscapeNow by rememberUpdatedState(isLandscape)
        // TV screens are large; scale overlay text and icons with the short edge.
        val uiScale = rememberFrameUiScale()
        // A cancelled decode can finish cleanup after its replacement has started.
        // Give each effect its own frame state so old cleanup cannot erase new images.
        var slides by remember(session, width, height, state.settings.intervalSeconds, foreground, showSettings, showMediaBrowser) {
            mutableStateOf(FramePlaybackState<coil3.Image>())
        }
        val fade = remember { Animatable(0f) }

        LaunchedEffect(session, width, height, state.settings.intervalSeconds, foreground, showSettings, showMediaBrowser) {
            if (uris.isEmpty() || !foreground || showSettings || showMediaBrowser) return@LaunchedEffect
            val playback = PhotoFramePlayback<coil3.Image>(
                load = { uri ->
                    val photoUri = uri.toUri()
                    require(photoUri.scheme == "content" || photoUri.scheme == "file")
                    val request = ImageRequest.Builder(context)
                        .data(photoUri)
                        .size(width, height)
                        .scale(Scale.FIT)
                        .precision(Precision.EXACT)
                        .memoryCachePolicy(CachePolicy.DISABLED)
                        // Coil's disk cache stores source bytes, not decoded
                        // bitmaps, so it cannot skip the cold decode while
                        // only duplicating immutable transfer files on disk.
                        .diskCachePolicy(CachePolicy.DISABLED)
                        .networkCachePolicy(CachePolicy.DISABLED)
                        .build()
                    (context.imageLoader.execute(request) as? SuccessResult)?.image
                },
                onUnreadable = viewModel::markUnreadable,
                unavailableUris = viewModel::unavailableUris,
            )
            try {
                playback.play(
                    session,
                    state.settings.intervalSeconds * 1000L,
                    isLandscape = { landscapeNow },
                    orientationOf = ::coilFrameOrientation,
                ) {
                    slides = it
                    // A visible slide means photos do read: drop a stale unreadable alarm.
                    if (it.current != null) viewModel.onSlideDisplayed()
                }
                // Keep image ownership within this effect, including single-photo/empty states.
                kotlinx.coroutines.awaitCancellation()
            } finally {
                slides = FramePlaybackState()
            }
        }
        LaunchedEffect(slides.incoming) {
            fade.snapTo(0f)
            if (slides.incoming != null) fade.animateTo(1f, tween(350))
        }
        // "Nothing readable" also waits out the grace window: a USB stick that is
        // still mounting must not be reported as broken the moment playback starts.
        val exhaustedAlarm by produceState(initialValue = false, slides.exhausted) {
            if (!slides.exhausted) { value = false; return@produceState }
            delay(FRAME_ERROR_GRACE_MILLIS)
            value = true
        }

        val scale = if (state.settings.crop) ContentScale.Crop else ContentScale.Fit
        // No photo to show (nothing imported or every photo unreadable):
        // fall back to the current song's cover instead of a black screen.
        val showCoverFallback = uris.isEmpty() || slides.exhausted
        // TV remote toggles/reveals controls via key events on the root container;
        // keeping the background non-clickable prevents D-pad Down from moving focus invisibly off the HUD.
        Box(Modifier.fillMaxSize()) {
            if (showCoverFallback) FrameCoverFallback(frameMetadata?.thumbnailUrl, scale)
            FrameSlideDisplay(slides.current, isLandscape, scale)
            slides.incoming?.let { incoming ->
                FrameSlideDisplay(incoming, isLandscape, scale, Modifier.graphicsLayer { alpha = fade.value })
            }
        }
        val overlayOverlaysHidden = !showSettings && !showMediaBrowser && !showLyricsPicker
        val lyricsBottomPadding by animateDpAsState(
            targetValue = frameLyricsBottomClearance(
                showControls = showControls,
                hasProgress = hasProgress && overlayOverlaysHidden,
                uiScale = uiScale,
                tvMode = true,
            ),
            animationSpec = tween(200),
            label = "TV frame lyrics bottom clearance",
        )
        if (state.settings.showLyrics && !showSettings && !showMediaBrowser) {
            FrameLyricsOverlay(
                uiScale = uiScale,
                s2tEnabled = state.settings.s2tEnabled,
                extraBottomPadding = lyricsBottomPadding,
                previewPositionMs = scrubPreviewMs,
            )
        }
        if (overlayOverlaysHidden) {
            TvFrameBottomProgressOverlay(
                showControls = showControls,
                active = foreground,
                durationMs = progressDurationMs,
                uiScale = uiScale,
                progressFocus = progressFocus,
                topControlsFocus = topControlsFocus,
                externalSeekRequest = externalSeekRequest,
                previewPositionMs = scrubPreviewMs,
                onPreviewPositionChange = { scrubPreviewMs = it },
                onFocusedChange = { progressFocused = it },
            )
        }
        if (showControls) {
            Column(
                Modifier.align(Alignment.TopCenter).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.84f), Color.Black.copy(alpha = 0.6f), Color.Transparent)))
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
                    canNavigatePhotos = uris.size > 1,
                    primaryFocusRequester = topControlsFocus,
                    suppressAutoFocus = pendingProgressFocus || progressFocused,
                    hideFocusedLabel = progressFocused,
                    onSettings = { showSettings = true },
                    onPreviousPhoto = { session.request(FramePlaybackCommand.PREVIOUS) },
                    onNextPhoto = { session.request(FramePlaybackCommand.NEXT) },
                    onHideControls = { showControls = false },
                    onSwitchLyrics = { showLyricsPicker = true },
                )
                val shownError = displayError
                if (shownError != null) Text(stringResource(frameErrorMessage(shownError)), color = Color.White, style = MaterialTheme.typography.bodySmall)
                else if (exhaustedAlarm) Text(stringResource(R.string.photo_frame_unreadable), color = Color.White)
                else if (source == TvPhotoFrameViewModel.Source.TRANSFER && uris.isEmpty()) {
                    Text(tvLocalizedString(R.string.tv_photo_pair_open_settings, R.string.tv_photo_pair_open_settings_zh_tw),
                        color = Color.White)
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
        )
    }
    if (showMediaBrowser) {
        MediaStorePhotoBrowser(
            onDismiss = { showMediaBrowser = false },
            onPhotosSelected = { uris ->
                showMediaBrowser = false
                showSettings = false
                viewModel.selectSource(TvPhotoFrameViewModel.Source.LOCAL)
                viewModel.addPhotos(uris)
            },
            tvMode = true,
        )
    } else if (showSettings) {
        TvPhotoFrameSettingsPanel(
            viewModel = viewModel,
            onDismiss = { showSettings = false; viewModel.dismissError() },
            onBrowsePhotos = { showMediaBrowser = true },
        )
    }
}

@Composable
private fun FrameClock(active: Boolean, uiScale: Float) {
    val context = LocalContext.current
    var time by remember { mutableStateOf(DateFormat.getTimeFormat(context).format(Date())) }
    LaunchedEffect(active) {
        if (active) while (true) {
            time = DateFormat.getTimeFormat(context).format(Date())
            delay(60_000L - System.currentTimeMillis() % 60_000L)
        }
    }
    val style = MaterialTheme.typography.headlineLarge.copy(
        // Trim font padding and fixed line height so the clock top-aligns
        // with the song title and artist in the same row.
        platformStyle = PlatformTextStyle(includeFontPadding = false),
        lineHeight = TextUnit.Unspecified,
    )
    AutoResizeText(
        text = time,
        fontSizeRange = FontSizeRange(
            min = style.fontSize * FRAME_TEXT_BASELINE_SCALE,
            max = style.fontSize * FRAME_TEXT_BASELINE_SCALE * uiScale,
        ),
        color = Color.White,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        style = style,
    )
}

@Composable
private fun FrameOverlayContent(
    uiScale: Float,
    showClock: Boolean,
    clockActive: Boolean,
    showSongInfo: Boolean,
    showLyrics: Boolean,
    canNavigatePhotos: Boolean,
    primaryFocusRequester: FocusRequester,
    suppressAutoFocus: Boolean,
    hideFocusedLabel: Boolean,
    onSettings: () -> Unit,
    onPreviousPhoto: () -> Unit,
    onNextPhoto: () -> Unit,
    onHideControls: () -> Unit,
    onSwitchLyrics: () -> Unit,
) {
    val connection = LocalPlayerConnection.current
    val metadata = connection?.mediaMetadata?.collectAsStateWithLifecycle()?.value
    // Narrow screens: once the title is actually ellipsized, drop the artist so
    // the full title shows. Latched per track to avoid a show/hide loop.
    var hideArtist by remember(metadata?.id) { mutableStateOf(false) }
    val canPrevious = connection?.canSkipPrevious?.collectAsStateWithLifecycle()?.value == true
    val canNext = connection?.canSkipNext?.collectAsStateWithLifecycle()?.value == true
    val isPlaying = connection?.isEffectivelyPlaying?.collectAsStateWithLifecycle()?.value == true
    val isCasting = connection?.service?.castConnectionHandler?.isCasting?.collectAsStateWithLifecycle()?.value == true
    val vocalReduction by VocalReductionController.enabled.collectAsStateWithLifecycle()
    val isMonoInput by VocalReductionController.monoInput.collectAsStateWithLifecycle()
    val role = LocalListenTogetherManager.current?.role?.collectAsStateWithLifecycle()?.value
    val ready = connection?.service?.isPlayerReady?.collectAsStateWithLifecycle()?.value == true
    val canControl = ready && metadata != null && role != RoomRole.GUEST
    // Same per-song offset as the phone photo frame: ±50ms per tap, clamped
    // to ±3000ms. Atomic DB update so rapid taps never lose increments.
    val currentSong = connection?.currentSong?.collectAsStateWithLifecycle()?.value
    val frameScope = rememberCoroutineScope()
    var focusedLabel by remember { mutableStateOf<String?>(null) }
    var offsetPreviewMs by remember(metadata?.id) { mutableStateOf(currentSong?.song?.lyricsOffset ?: 0) }
    var offsetFeedbackTick by remember(metadata?.id) { mutableStateOf(0) }
    var showOffsetFeedback by remember(metadata?.id) { mutableStateOf(false) }
    var vocalFeedbackTick by remember { mutableStateOf(0) }
    var vocalFeedbackText by remember { mutableStateOf<String?>(null) }
    var showVocalFeedback by remember { mutableStateOf(false) }
    LaunchedEffect(currentSong?.song?.lyricsOffset) {
        currentSong?.song?.lyricsOffset?.let { offsetPreviewMs = it }
    }
    LaunchedEffect(offsetFeedbackTick) {
        if (offsetFeedbackTick > 0) {
            showVocalFeedback = false
            showOffsetFeedback = true
            delay(2_000L)
            showOffsetFeedback = false
        }
    }
    LaunchedEffect(vocalFeedbackTick) {
        if (vocalFeedbackTick > 0) {
            showOffsetFeedback = false
            showVocalFeedback = true
            delay(2_000L)
            showVocalFeedback = false
        }
    }
    fun adjustLyricsOffset(deltaMs: Int) {
        val songId = currentSong?.song?.id ?: return
        offsetPreviewMs = (offsetPreviewMs + deltaMs).coerceIn(-3000, 3000)
        offsetFeedbackTick++
        frameScope.launch(Dispatchers.IO) {
            runCatching {
                connection?.database?.query {
                    shiftLyricsOffset(songId, deltaMs)
                }
            }
        }
    }
    val canAdjustOffset = canControl && currentSong != null
    val titleStyle = MaterialTheme.typography.titleLarge.copy(
        platformStyle = PlatformTextStyle(includeFontPadding = false),
        lineHeight = TextUnit.Unspecified,
    )
    val artistStyle = MaterialTheme.typography.bodyLarge.copy(
        platformStyle = PlatformTextStyle(includeFontPadding = false),
        lineHeight = TextUnit.Unspecified,
    )
    val hideControlsLabel = tvLocalizedString(R.string.tv_frame_hide_controls, R.string.tv_frame_hide_controls_zh_tw)
    val vocalOriginalLabel = tvLocalizedString(R.string.photo_frame_vocal_original, R.string.photo_frame_vocal_original_zh_tw)
    val vocalAccompanimentLabel = tvLocalizedString(R.string.photo_frame_vocal_accompaniment, R.string.photo_frame_vocal_accompaniment_zh_tw)
    val vocalMonoHint = tvLocalizedString(R.string.photo_frame_vocal_reduction_mono_hint, R.string.photo_frame_vocal_reduction_mono_hint_zh_tw)
    val vocalToggleLabel = when {
        isCasting -> tvLocalizedString(R.string.photo_frame_vocal_reduction_cast_hint, R.string.photo_frame_vocal_reduction_cast_hint_zh_tw)
        vocalReduction -> tvLocalizedString(R.string.photo_frame_vocal_switch_to_original, R.string.photo_frame_vocal_switch_to_original_zh_tw)
        else -> tvLocalizedString(R.string.photo_frame_vocal_switch_to_accompaniment, R.string.photo_frame_vocal_switch_to_accompaniment_zh_tw)
    }
    val offsetLabel = if (showOffsetFeedback) {
        val signed = if (offsetPreviewMs > 0) "+$offsetPreviewMs" else "$offsetPreviewMs"
        tvLocalizedString(R.string.frame_lyrics_offset_status, R.string.frame_lyrics_offset_status_zh_tw, signed)
    } else null
    Column(verticalArrangement = Arrangement.spacedBy(FRAME_ROW_SPACING_DP.dp * uiScale)) {
        // Single-line info row: clock, title and artist share one visual center.
        // Row (instead of FlowRow) vertically centers the mixed text sizes;
        // the title shrinks with an ellipsis when the row is tight.
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp * uiScale),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showClock) FrameClock(clockActive, uiScale)
            if (showSongInfo && metadata != null) {
                AutoResizeText(
                    modifier = Modifier.weight(1f, fill = false),
                    text = metadata.title,
                    fontSizeRange = FontSizeRange(
                        min = titleStyle.fontSize * FRAME_TEXT_BASELINE_SCALE,
                        max = titleStyle.fontSize * FRAME_TEXT_BASELINE_SCALE * uiScale,
                    ),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = titleStyle,
                    onSettled = { if (it.lineCount > 0 && it.isLineEllipsized(0)) hideArtist = true },
                )
                if (!hideArtist) {
                    AutoResizeText(
                        text = metadata.artists.joinToString { it.name },
                        fontSizeRange = FontSizeRange(
                            min = artistStyle.fontSize * FRAME_TEXT_BASELINE_SCALE,
                            max = artistStyle.fontSize * FRAME_TEXT_BASELINE_SCALE * uiScale,
                        ),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = artistStyle,
                    )
                }
            }
        }
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(FRAME_ICON_SPACING_DP.dp * uiScale),
                verticalArrangement = Arrangement.spacedBy(FRAME_ROW_SPACING_DP.dp * uiScale),
            ) {
                FrameIcon(R.drawable.skip_previous, stringResource(R.string.photo_frame_previous), uiScale, enabled = canControl && canPrevious, onFocused = { focusedLabel = it }) { connection?.seekToPrevious() }
                FrameIcon(
                    if (isPlaying) R.drawable.pause else R.drawable.play,
                    stringResource(if (isPlaying) R.string.photo_frame_pause else R.string.photo_frame_play),
                    uiScale,
                    enabled = canControl,
                    autoFocus = canControl && !suppressAutoFocus,
                    focusRequester = if (canControl) primaryFocusRequester else null,
                    onFocused = { focusedLabel = it },
                ) { connection?.togglePlayPause() }
                FrameIcon(R.drawable.skip_next, stringResource(R.string.photo_frame_next), uiScale, enabled = canControl && canNext, onFocused = { focusedLabel = it }) { connection?.seekToNext() }
                FrameIcon(R.drawable.arrow_back, stringResource(R.string.photo_frame_previous_photo), uiScale, enabled = canNavigatePhotos, onFocused = { focusedLabel = it }, onClick = onPreviousPhoto)
                FrameIcon(R.drawable.arrow_forward, stringResource(R.string.photo_frame_next_photo), uiScale, enabled = canNavigatePhotos, onFocused = { focusedLabel = it }, onClick = onNextPhoto)
                if (showLyrics) {
                    FrameIcon(R.drawable.lyrics, stringResource(R.string.switch_lyrics_source), uiScale, enabled = canControl, onFocused = { focusedLabel = it }, onClick = onSwitchLyrics)
                    FrameIcon(R.drawable.remove, tvLocalizedString(R.string.lyrics_offset_decrease, R.string.lyrics_offset_decrease_zh_tw), uiScale, enabled = canAdjustOffset, onFocused = { focusedLabel = it }, onClick = { adjustLyricsOffset(-50) })
                    FrameIcon(R.drawable.add, tvLocalizedString(R.string.lyrics_offset_increase, R.string.lyrics_offset_increase_zh_tw), uiScale, enabled = canAdjustOffset, onFocused = { focusedLabel = it }, onClick = { adjustLyricsOffset(50) })
                }
                FrameIcon(
                    icon = if (vocalReduction) R.drawable.mic_off else R.drawable.mic,
                    label = vocalToggleLabel,
                    uiScale = uiScale,
                    enabled = !isCasting,
                    active = vocalReduction && !isCasting,
                    onFocused = { focusedLabel = it },
                    onClick = {
                        val next = VocalReductionController.toggle()
                        vocalFeedbackText = when {
                            next && isMonoInput -> vocalMonoHint
                            next -> vocalAccompanimentLabel
                            else -> vocalOriginalLabel
                        }
                        vocalFeedbackTick++
                    },
                )
                // Photo selection lives in the in-frame settings dialog; no shortcut here.
                FrameIcon(
                    R.drawable.settings,
                    stringResource(R.string.photo_frame_settings),
                    uiScale,
                    autoFocus = !canControl && !suppressAutoFocus,
                    focusRequester = if (!canControl) primaryFocusRequester else null,
                    onFocused = { focusedLabel = it },
                    onClick = onSettings,
                )
                FrameIcon(R.drawable.fullscreen, hideControlsLabel, uiScale, onFocused = { focusedLabel = it }, onClick = onHideControls)
            }
        }
        val statusPill = (if (showVocalFeedback) vocalFeedbackText else null) ?: offsetLabel ?: focusedLabel.takeUnless { hideFocusedLabel }
        if (!statusPill.isNullOrBlank()) {
            androidx.compose.material3.Surface(
                shape = androidx.compose.foundation.shape.RoundedCornerShape(999.dp),
                color = Color.Black.copy(alpha = 0.72f),
            ) {
                Text(
                    text = statusPill,
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun FrameIcon(
    icon: Int,
    label: String,
    uiScale: Float,
    enabled: Boolean = true,
    active: Boolean = false,
    autoFocus: Boolean = false,
    focusRequester: FocusRequester? = null,
    onFocused: (String) -> Unit,
    onClick: () -> Unit,
) {
    val requester = focusRequester ?: remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(focused, label) {
        if (focused) onFocused(label)
    }
    LaunchedEffect(autoFocus, enabled) {
        if (autoFocus && enabled) {
            androidx.compose.runtime.withFrameNanos { }
            runCatching { requester.requestFocus() }
        }
    }
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(FRAME_ICON_BUTTON_BASELINE_DP.dp * uiScale)
            .then(if (autoFocus || focusRequester != null) Modifier.focusRequester(requester) else Modifier)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused(label)
            }
            .then(if (focused) Modifier.border(3.dp, Color.White, androidx.compose.foundation.shape.RoundedCornerShape(12.dp)) else Modifier),
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.28f) else Color.Transparent,
            contentColor = when {
                active -> MaterialTheme.colorScheme.primary
                focused -> Color.White
                else -> Color.White.copy(alpha = 0.85f)
            },
            disabledContentColor = Color.White.copy(alpha = 0.38f),
        ),
    ) {
        Icon(
            painterResource(icon),
            label,
            Modifier.size(FRAME_ICON_BASELINE_DP.dp * uiScale)
                .offset(y = (-FRAME_CONTROL_ICON_LIFT_DP * uiScale).dp),
        )
    }
}

private fun isFrameRevealKey(keyCode: Int): Boolean = when (keyCode) {
    AndroidKeyEvent.KEYCODE_DPAD_UP,
    AndroidKeyEvent.KEYCODE_DPAD_DOWN,
    AndroidKeyEvent.KEYCODE_DPAD_LEFT,
    AndroidKeyEvent.KEYCODE_DPAD_RIGHT,
    AndroidKeyEvent.KEYCODE_DPAD_CENTER,
    AndroidKeyEvent.KEYCODE_ENTER -> true
    else -> false
}

@Composable
private fun FrameImmersiveMode(active: Boolean) {
    val context = LocalContext.current
    DisposableEffect(context, active) {
        var unwrapped: Context = context
        while (unwrapped is ContextWrapper && unwrapped !is Activity) unwrapped = unwrapped.baseContext
        val activity = unwrapped as? Activity
        if (!active || activity == null) return@DisposableEffect onDispose { }
        val window = activity.window
        // A photo slideshow is not video playback, so nothing holds the
        // idle timer while it runs. Without this flag the TV starts its
        // screensaver (dream) after the system timeout even mid-slideshow.
        val keepScreenOn = window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val insets = ViewCompat.getRootWindowInsets(window.decorView)
        val statusVisible = insets?.isVisible(WindowInsetsCompat.Type.statusBars()) ?: true
        val navigationVisible = insets?.isVisible(WindowInsetsCompat.Type.navigationBars()) ?: true
        val behavior = controller.systemBarsBehavior
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            if (!keepScreenOn) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            controller.systemBarsBehavior = behavior
            if (statusVisible) controller.show(WindowInsetsCompat.Type.statusBars()) else controller.hide(WindowInsetsCompat.Type.statusBars())
            if (navigationVisible) controller.show(WindowInsetsCompat.Type.navigationBars()) else controller.hide(WindowInsetsCompat.Type.navigationBars())
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
