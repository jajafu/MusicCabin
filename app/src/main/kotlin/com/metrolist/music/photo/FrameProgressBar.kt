package com.metrolist.music.photo

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import com.metrolist.music.LocalListenTogetherManager
import com.metrolist.music.LocalPlayerConnection
import com.metrolist.music.R
import com.metrolist.music.listentogether.RoomRole
import com.metrolist.music.tv.TV_OVERSCAN_HORIZONTAL
import com.metrolist.music.tv.tvLocalizedString
import com.metrolist.music.utils.makeTimeString
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

internal const val FRAME_PROGRESS_THIN_HEIGHT_DP = 3f
internal const val FRAME_PROGRESS_THIN_CLEARANCE_DP = 8f
internal const val FRAME_PROGRESS_CONTROLS_CLEARANCE_DP = 32f
internal const val FRAME_PROGRESS_TV_CONTROLS_CLEARANCE_DP = 56f
internal const val FRAME_PROGRESS_CLEARANCE_MAX_SCALE = 1.5f
private const val FRAME_PROGRESS_POLL_MS = 200L
private const val LOCAL_POST_SEEK_GRACE_MS = 400L
private const val CAST_POST_SEEK_GRACE_MS = 1500L
internal const val TV_SEEK_COMMIT_DELAY_MS = 1200L

internal data class TvFrameSeekRequest(
    val id: Int,
    val direction: Int,
    val repeatCount: Int,
)

internal fun frameProgressFraction(positionMs: Long, durationMs: Long): Float =
    if (durationMs <= 0L) 0f else (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)

internal fun frameSeekStepMs(repeatCount: Int): Long = when {
    repeatCount >= 8 -> 20_000L
    repeatCount >= 3 -> 10_000L
    else -> 5_000L
}

internal fun frameClampedSeekTarget(currentMs: Long, deltaMs: Long, durationMs: Long): Long =
    (currentMs + deltaMs).coerceIn(0L, durationMs.coerceAtLeast(0L))

internal fun frameSeekDeltaLabel(deltaMs: Long): String {
    if (deltaMs == 0L) return "0:00"
    val sign = if (deltaMs > 0L) "+" else "-"
    return "$sign${makeTimeString(abs(deltaMs))}"
}

internal fun frameLyricsBottomClearance(
    showControls: Boolean,
    hasProgress: Boolean,
    uiScale: Float,
    baseBottomPadding: Dp = 0.dp,
    tvMode: Boolean = false,
): Dp = when {
    !hasProgress -> baseBottomPadding
    showControls -> {
        val barScale = uiScale.coerceIn(1f, FRAME_PROGRESS_CLEARANCE_MAX_SCALE)
        val barAllowance = (if (tvMode) FRAME_PROGRESS_TV_CONTROLS_CLEARANCE_DP else FRAME_PROGRESS_CONTROLS_CLEARANCE_DP).dp * barScale
        baseBottomPadding + barAllowance
    }
    else -> baseBottomPadding + FRAME_PROGRESS_THIN_CLEARANCE_DP.dp
}

/**
 * Lightweight duration observer safe to call from the parent photo frame screen
 * without triggering 200ms position recompositions across the slideshow.
 */
@Composable
internal fun rememberFrameProgressDurationMs(): Long {
    val connection = LocalPlayerConnection.current ?: return 0L
    val ready by connection.service.isPlayerReady.collectAsStateWithLifecycle()
    val metadata by connection.mediaMetadata.collectAsStateWithLifecycle()
    val playbackState by connection.playbackState.collectAsStateWithLifecycle()
    val castHandler = connection.service.castConnectionHandler
    val isCasting by castHandler?.isCasting?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf(false) }
    val castDuration by castHandler?.castDuration?.collectAsStateWithLifecycle()
        ?: remember { mutableLongStateOf(0L) }

    var durationMs by remember(metadata?.id) {
        mutableLongStateOf(
            metadata?.duration?.takeIf { it > 0 }?.toLong()?.times(1000L) ?: 0L,
        )
    }

    LaunchedEffect(ready, metadata?.id, playbackState, isCasting, castDuration) {
        if (!ready || metadata == null) {
            durationMs = 0L
            return@LaunchedEffect
        }
        val metadataDuration = metadata?.duration?.takeIf { it > 0 }?.toLong()?.times(1000L) ?: 0L
        durationMs = if (isCasting) {
            castDuration.takeIf { it > 0L } ?: metadataDuration
        } else {
            val playerDuration = runCatching { connection.player.duration }.getOrDefault(C.TIME_UNSET)
            playerDuration.takeIf { it > 0L && it != C.TIME_UNSET } ?: metadataDuration
        }
    }

    return durationMs
}

private data class FrameProgressController(
    val positionMs: Long,
    val durationMs: Long,
    val canSeek: Boolean,
    val isGuest: Boolean,
    val seekTo: (Long) -> Unit,
    val togglePlayPause: () -> Unit,
)

@Composable
private fun rememberFrameProgressController(
    active: Boolean,
    durationMs: Long,
    isScrubbing: Boolean,
): FrameProgressController {
    val connection = LocalPlayerConnection.current
    val ready = connection?.service?.isPlayerReady?.collectAsStateWithLifecycle()?.value == true
    val metadata = connection?.mediaMetadata?.collectAsStateWithLifecycle()?.value
    val playbackState = connection?.playbackState?.collectAsStateWithLifecycle()?.value
    val isPlaying = connection?.isEffectivelyPlaying?.collectAsStateWithLifecycle()?.value == true
    val castHandler = connection?.service?.castConnectionHandler
    val isCasting = castHandler?.isCasting?.collectAsStateWithLifecycle()?.value == true
    val castPosition = castHandler?.castPosition?.collectAsStateWithLifecycle()?.value ?: 0L
    val role = LocalListenTogetherManager.current?.role?.collectAsStateWithLifecycle()?.value
    val isGuest = role == RoomRole.GUEST
    val canSeek = ready && metadata != null && durationMs > 0L && !isGuest

    var positionMs by remember(metadata?.id) { mutableLongStateOf(0L) }
    var lastManualSeekTime by remember(metadata?.id) { mutableLongStateOf(0L) }
    val scrubbingNow by rememberUpdatedState(isScrubbing)
    val durationNow by rememberUpdatedState(durationMs)

    fun readLocalPosition(): Long? = runCatching {
        connection?.player?.currentPosition
    }.getOrNull()?.coerceAtLeast(0L)

    LaunchedEffect(active, ready, metadata?.id, playbackState, isPlaying, isCasting) {
        if (!active || !ready || metadata == null || isCasting) return@LaunchedEffect
        val now = System.currentTimeMillis()
        if (!scrubbingNow && now - lastManualSeekTime > LOCAL_POST_SEEK_GRACE_MS) {
            readLocalPosition()?.let { positionMs = it }
        }
        if (isPlaying) {
            while (isActive) {
                delay(FRAME_PROGRESS_POLL_MS)
                val pollNow = System.currentTimeMillis()
                if (!scrubbingNow && pollNow - lastManualSeekTime > LOCAL_POST_SEEK_GRACE_MS) {
                    readLocalPosition()?.let { positionMs = it }
                }
            }
        }
    }

    LaunchedEffect(active, ready, metadata?.id, isCasting, castPosition) {
        if (!active || !ready || metadata == null || !isCasting) return@LaunchedEffect
        if (!scrubbingNow && System.currentTimeMillis() - lastManualSeekTime > CAST_POST_SEEK_GRACE_MS) {
            positionMs = castPosition.coerceAtLeast(0L)
        }
    }

    val seekTo: (Long) -> Unit = { targetMs ->
        if (canSeek) {
            val clamped = targetMs.coerceIn(0L, durationNow.coerceAtLeast(0L))
            lastManualSeekTime = System.currentTimeMillis()
            positionMs = clamped
            connection.seekTo(clamped)
        }
    }

    val togglePlayPause: () -> Unit = {
        if (ready && metadata != null && !isGuest) {
            connection.togglePlayPause()
        }
    }

    return FrameProgressController(
        positionMs = positionMs.coerceIn(0L, durationMs.coerceAtLeast(0L)),
        durationMs = durationMs,
        canSeek = canSeek,
        isGuest = isGuest,
        seekTo = seekTo,
        togglePlayPause = togglePlayPause,
    )
}

/**
 * Bottom playback progress overlay for phone, tablet, and head-unit photo frame screens.
 * - Controls hidden: ultra-thin read-only progress line flush at the bottom edge.
 * - Controls shown: compact bottom-aligned draggable progress bar whose touch target
 *   extends upward so there is no dead black margin below the bar; dragging emits live
 *   [onPreviewPositionChange] updates so KTV lyrics preview in sync.
 */
@Composable
internal fun BoxScope.FrameBottomProgressOverlay(
    showControls: Boolean,
    active: Boolean,
    durationMs: Long,
    uiScale: Float,
    reducedMotion: Boolean,
    previewPositionMs: Long?,
    onPreviewPositionChange: (Long?) -> Unit,
) {
    if (durationMs <= 0L) return
    val controller = rememberFrameProgressController(
        active = active,
        durationMs = durationMs,
        isScrubbing = previewPositionMs != null,
    )
    val displayedPositionMs = (previewPositionMs ?: controller.positionMs).coerceIn(0L, durationMs)
    val latestPreviewMs by rememberUpdatedState(previewPositionMs)
    // Synchronous ref avoids losing quick taps/drags when release fires before recomposition.
    val pendingSeekRef = remember(durationMs) { arrayOfNulls<Long>(1) }
    var trackWidthPx by remember { mutableIntStateOf(0) }
    val controlsDuration = if (reducedMotion) 0 else 200
    val isChinese = LocalConfiguration.current.locales[0].language == "zh"
    val seekBarLabel = stringResource(
        if (isChinese) R.string.photo_frame_seek_bar_zh_tw else R.string.photo_frame_seek_bar,
    )
    val textShadow = remember {
        Shadow(
            color = Color.Black.copy(alpha = 0.85f),
            offset = Offset(0f, 1.5f),
            blurRadius = 4f,
        )
    }

    LaunchedEffect(previewPositionMs) {
        if (previewPositionMs == null) pendingSeekRef[0] = null
    }

    AnimatedVisibility(
        visible = !showControls,
        enter = fadeIn(tween(controlsDuration)),
        exit = fadeOut(tween(controlsDuration)),
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
    ) {
        FrameThinProgressLine(
            fraction = frameProgressFraction(controller.positionMs, durationMs),
            roundedEnds = false,
        )
    }

    AnimatedVisibility(
        visible = showControls,
        enter = fadeIn(tween(controlsDuration)),
        exit = fadeOut(tween(controlsDuration)),
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth(),
    ) {
        val barInteraction = remember { MutableInteractionSource() }
        val isScrubbing = previewPositionMs != null
        val clampedScale = uiScale.coerceIn(1f, 1.6f)
        val timeStyle = MaterialTheme.typography.labelLarge.copy(
            fontFeatureSettings = "tnum",
            fontSize = MaterialTheme.typography.labelLarge.fontSize * clampedScale,
            platformStyle = PlatformTextStyle(includeFontPadding = false),
            shadow = textShadow,
        )
        val thumbRadius = (if (isScrubbing) 9f else 7f).dp * uiScale.coerceAtMost(1.4f)
        val touchHeight = 44.dp * uiScale.coerceAtMost(1.25f)
        // Align the drawn bar near the bottom of the 44dp touch zone so the bar sits flush
        // against the bottom edge while fingers still get a full upward touch target.
        val trackCenterFromBottom = thumbRadius + 3.dp

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.56f),
                            Color.Black.copy(alpha = 0.84f),
                        ),
                    ),
                )
                .clickable(
                    interactionSource = barInteraction,
                    indication = null,
                ) { /* Consume taps so interacting near the progress bar does not hide controls. */ }
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .padding(
                    start = 14.dp * clampedScale,
                    end = 14.dp * clampedScale,
                    bottom = 2.dp,
                ),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(10.dp * clampedScale),
            ) {
                Text(
                    text = makeTimeString(displayedPositionMs),
                    color = if (isScrubbing) MaterialTheme.colorScheme.primary else Color.White,
                    fontWeight = if (isScrubbing) FontWeight.Bold else FontWeight.Medium,
                    style = timeStyle,
                    maxLines = 1,
                    modifier = Modifier.padding(bottom = 2.dp),
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(touchHeight)
                        .onSizeChanged { trackWidthPx = it.width }
                        .semantics {
                            contentDescription = seekBarLabel
                            progressBarRangeInfo = ProgressBarRangeInfo(
                                current = displayedPositionMs.toFloat(),
                                range = 0f..durationMs.toFloat(),
                            )
                        }
                        .pointerInput(durationMs, controller.canSeek) {
                            if (!controller.canSeek) return@pointerInput
                            detectTapGestures { offset ->
                                if (trackWidthPx <= 0) return@detectTapGestures
                                val fraction = (offset.x / trackWidthPx.toFloat()).coerceIn(0f, 1f)
                                val target = (fraction * durationMs).roundToLong().coerceIn(0L, durationMs)
                                pendingSeekRef[0] = null
                                controller.seekTo(target)
                                onPreviewPositionChange(null)
                            }
                        }
                        .pointerInput(durationMs, controller.canSeek) {
                            if (!controller.canSeek) return@pointerInput
                            detectHorizontalDragGestures(
                                onDragStart = { offset ->
                                    if (trackWidthPx > 0) {
                                        val fraction = (offset.x / trackWidthPx.toFloat()).coerceIn(0f, 1f)
                                        val target = (fraction * durationMs).roundToLong().coerceIn(0L, durationMs)
                                        pendingSeekRef[0] = target
                                        onPreviewPositionChange(target)
                                    }
                                },
                                onHorizontalDrag = { change, _ ->
                                    change.consume()
                                    if (trackWidthPx > 0) {
                                        val fraction = (change.position.x / trackWidthPx.toFloat()).coerceIn(0f, 1f)
                                        val target = (fraction * durationMs).roundToLong().coerceIn(0L, durationMs)
                                        pendingSeekRef[0] = target
                                        onPreviewPositionChange(target)
                                    }
                                },
                                onDragEnd = {
                                    val target = pendingSeekRef[0] ?: latestPreviewMs
                                    pendingSeekRef[0] = null
                                    if (target != null) {
                                        controller.seekTo(target)
                                    }
                                    onPreviewPositionChange(null)
                                },
                                onDragCancel = {
                                    pendingSeekRef[0] = null
                                    onPreviewPositionChange(null)
                                },
                            )
                        },
                ) {
                    val fraction = frameProgressFraction(displayedPositionMs, durationMs)
                    val strokeHeight = (if (isScrubbing) 6.5f else 4.5f).dp * uiScale.coerceAtMost(1.4f)
                    val activeColor = if (isScrubbing) MaterialTheme.colorScheme.primary else Color.White
                    Canvas(modifier = Modifier.fillMaxWidth().height(touchHeight)) {
                        val pad = thumbRadius.toPx()
                        val startX = pad
                        val endX = (size.width - pad).coerceAtLeast(startX)
                        val span = (endX - startX).coerceAtLeast(0f)
                        val fillX = startX + span * fraction
                        val y = (size.height - trackCenterFromBottom.toPx()).coerceIn(pad, size.height - pad)
                        val strokeWidth = strokeHeight.toPx()
                        drawLine(
                            color = Color.Black.copy(alpha = 0.45f),
                            start = Offset(startX, y),
                            end = Offset(endX, y),
                            strokeWidth = strokeWidth + 2.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                        drawLine(
                            color = Color.White.copy(alpha = 0.30f),
                            start = Offset(startX, y),
                            end = Offset(endX, y),
                            strokeWidth = strokeWidth,
                            cap = StrokeCap.Round,
                        )
                        if (fraction > 0f) {
                            drawLine(
                                color = activeColor,
                                start = Offset(startX, y),
                                end = Offset(fillX, y),
                                strokeWidth = strokeWidth,
                                cap = StrokeCap.Round,
                            )
                        }
                        if (controller.canSeek) {
                            drawCircle(
                                color = Color.Black.copy(alpha = 0.40f),
                                radius = pad + 1.5.dp.toPx(),
                                center = Offset(fillX, y),
                            )
                            drawCircle(
                                color = if (isScrubbing) activeColor else Color.White,
                                radius = pad,
                                center = Offset(fillX, y),
                            )
                        }
                    }
                }
                Text(
                    text = makeTimeString(durationMs),
                    color = Color.White.copy(alpha = 0.85f),
                    fontWeight = FontWeight.Medium,
                    style = timeStyle,
                    maxLines = 1,
                    modifier = Modifier.padding(bottom = 2.dp),
                )
            }
        }
    }
}

/**
 * Bottom playback progress overlay for Android TV photo frame KTV.
 * - Controls hidden: ultra-thin read-only progress line flush at the bottom edge.
 * - Controls shown: focusable bottom-flush D-pad seek bar (Left/Right step with hold
 *   acceleration, OK commits immediately, short idle auto-commits, Back cancels) plus
 *   full mouse/pointer drag.
 */
@Composable
internal fun BoxScope.TvFrameBottomProgressOverlay(
    showControls: Boolean,
    active: Boolean,
    durationMs: Long,
    uiScale: Float,
    progressFocus: FocusRequester,
    topControlsFocus: FocusRequester,
    externalSeekRequest: TvFrameSeekRequest?,
    previewPositionMs: Long?,
    onPreviewPositionChange: (Long?) -> Unit,
    onFocusedChange: (Boolean) -> Unit,
) {
    if (durationMs <= 0L) return
    val controller = rememberFrameProgressController(
        active = active,
        durationMs = durationMs,
        isScrubbing = previewPositionMs != null,
    )
    val displayedPositionMs = (previewPositionMs ?: controller.positionMs).coerceIn(0L, durationMs)
    val latestPreviewMs by rememberUpdatedState(previewPositionMs)
    val pendingSeekRef = remember(durationMs) { arrayOfNulls<Long>(1) }
    val latestPositionMs by rememberUpdatedState(controller.positionMs)
    val latestDurationMs by rememberUpdatedState(durationMs)
    val latestCanSeek by rememberUpdatedState(controller.canSeek)
    var focused by remember { mutableStateOf(false) }
    var dpadScrubTick by remember { mutableIntStateOf(0) }
    var scrubOriginMs by remember { mutableLongStateOf(0L) }
    var pointerDragging by remember { mutableStateOf(false) }
    var trackWidthPx by remember { mutableIntStateOf(0) }

    LaunchedEffect(previewPositionMs) {
        if (previewPositionMs == null) pendingSeekRef[0] = null
    }

    fun updatePreview(targetMs: Long) {
        pendingSeekRef[0] = targetMs
        onPreviewPositionChange(targetMs)
    }

    fun cancelPreview() {
        pendingSeekRef[0] = null
        onPreviewPositionChange(null)
    }

    fun stepSeek(direction: Int, repeatCount: Int) {
        if (!latestCanSeek || latestDurationMs <= 0L) return
        val base = (pendingSeekRef[0] ?: latestPreviewMs) ?: latestPositionMs.also { scrubOriginMs = it }
        val delta = direction * frameSeekStepMs(repeatCount)
        val next = frameClampedSeekTarget(base, delta, latestDurationMs)
        updatePreview(next)
        dpadScrubTick++
    }

    fun commitPreviewNow() {
        val target = pendingSeekRef[0] ?: latestPreviewMs ?: return
        pendingSeekRef[0] = null
        if (latestCanSeek) {
            controller.seekTo(target)
        }
        onPreviewPositionChange(null)
    }

    LaunchedEffect(externalSeekRequest?.id) {
        val request = externalSeekRequest ?: return@LaunchedEffect
        stepSeek(request.direction, request.repeatCount)
    }

    LaunchedEffect(dpadScrubTick) {
        if (dpadScrubTick <= 0) return@LaunchedEffect
        delay(TV_SEEK_COMMIT_DELAY_MS)
        if (!pointerDragging && (pendingSeekRef[0] ?: latestPreviewMs) != null) {
            commitPreviewNow()
        }
    }

    if (!showControls) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = TV_OVERSCAN_HORIZONTAL / 2),
        ) {
            FrameThinProgressLine(
                fraction = frameProgressFraction(controller.positionMs, durationMs),
                roundedEnds = true,
            )
        }
        return
    }

    val seekBarLabel = tvLocalizedString(R.string.photo_frame_seek_bar, R.string.photo_frame_seek_bar_zh_tw)
    val seekHint = if (controller.isGuest) {
        tvLocalizedString(R.string.tv_frame_seek_guest_hint, R.string.tv_frame_seek_guest_hint_zh_tw)
    } else {
        tvLocalizedString(R.string.tv_frame_seek_hint, R.string.tv_frame_seek_hint_zh_tw)
    }
    val isScrubbing = previewPositionMs != null
    val textShadow = remember {
        Shadow(
            color = Color.Black.copy(alpha = 0.85f),
            offset = Offset(0f, 1.5f),
            blurRadius = 4f,
        )
    }
    val tvBarScale = uiScale.coerceIn(1f, FRAME_PROGRESS_CLEARANCE_MAX_SCALE)
    val timeStyle = MaterialTheme.typography.titleMedium.copy(
        fontFeatureSettings = "tnum",
        fontSize = MaterialTheme.typography.titleMedium.fontSize * tvBarScale,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
        shadow = textShadow,
    )

    Box(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color.Transparent,
                        Color.Black.copy(alpha = 0.60f),
                        Color.Black.copy(alpha = 0.86f),
                    ),
                ),
            )
            .padding(
                start = TV_OVERSCAN_HORIZONTAL,
                end = TV_OVERSCAN_HORIZONTAL,
                top = 6.dp,
                bottom = 4.dp,
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(progressFocus)
                .focusProperties {
                    up = topControlsFocus
                    down = FocusRequester.Cancel
                }
                .onFocusChanged {
                    focused = it.isFocused
                    onFocusedChange(it.isFocused)
                }
                .onPreviewKeyEvent { event ->
                    val native = event.nativeKeyEvent
                    val keyCode = native.keyCode
                    when (keyCode) {
                        AndroidKeyEvent.KEYCODE_DPAD_LEFT,
                        AndroidKeyEvent.KEYCODE_MEDIA_REWIND -> {
                            if (event.type == KeyEventType.KeyDown) {
                                stepSeek(direction = -1, repeatCount = native.repeatCount)
                            }
                            true
                        }
                        AndroidKeyEvent.KEYCODE_DPAD_RIGHT,
                        AndroidKeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                            if (event.type == KeyEventType.KeyDown) {
                                stepSeek(direction = 1, repeatCount = native.repeatCount)
                            }
                            true
                        }
                        AndroidKeyEvent.KEYCODE_DPAD_CENTER,
                        AndroidKeyEvent.KEYCODE_ENTER -> {
                            if (event.type == KeyEventType.KeyDown) {
                                if ((pendingSeekRef[0] ?: latestPreviewMs) != null) {
                                    commitPreviewNow()
                                } else {
                                    controller.togglePlayPause()
                                }
                            }
                            true
                        }
                        AndroidKeyEvent.KEYCODE_BACK -> {
                            if ((pendingSeekRef[0] ?: latestPreviewMs) != null) {
                                if (event.type == KeyEventType.KeyDown) {
                                    cancelPreview()
                                }
                                true
                            } else {
                                false
                            }
                        }
                        AndroidKeyEvent.KEYCODE_DPAD_UP -> {
                            if (event.type == KeyEventType.KeyDown && (pendingSeekRef[0] ?: latestPreviewMs) != null) {
                                commitPreviewNow()
                            }
                            false
                        }
                        AndroidKeyEvent.KEYCODE_DPAD_DOWN -> true
                        else -> false
                    }
                }
                .focusable()
                .background(
                    color = if (focused || isScrubbing) Color.Black.copy(alpha = 0.68f) else Color.Black.copy(alpha = 0.34f),
                    shape = RoundedCornerShape(12.dp),
                )
                .then(
                    if (focused) {
                        Modifier.border(3.dp, Color.White, RoundedCornerShape(12.dp))
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 14.dp * tvBarScale, vertical = 6.dp)
                .semantics {
                    contentDescription = seekBarLabel
                    progressBarRangeInfo = ProgressBarRangeInfo(
                        current = displayedPositionMs.toFloat(),
                        range = 0f..durationMs.toFloat(),
                    )
                },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (focused || isScrubbing) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = seekHint,
                        color = Color.White.copy(alpha = 0.88f),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                    )
                    if (isScrubbing) {
                        val deltaMs = displayedPositionMs - scrubOriginMs
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
                        ) {
                            Text(
                                text = frameSeekDeltaLabel(deltaMs),
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
            val thumbRadius = (if (isScrubbing) 10f else if (focused) 8.5f else 7f).dp * uiScale.coerceAtMost(1.4f)
            val trackHeight = (if (focused || isScrubbing) 7f else 5f).dp * uiScale.coerceAtMost(1.4f)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp * tvBarScale),
            ) {
                Text(
                    text = makeTimeString(displayedPositionMs),
                    color = if (isScrubbing) MaterialTheme.colorScheme.primary else Color.White,
                    fontWeight = if (isScrubbing) FontWeight.Bold else FontWeight.Medium,
                    style = timeStyle,
                    maxLines = 1,
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(thumbRadius * 2 + 6.dp)
                        .onSizeChanged { trackWidthPx = it.width }
                        .pointerInput(durationMs, controller.canSeek) {
                            if (!controller.canSeek) return@pointerInput
                            detectTapGestures { offset ->
                                if (trackWidthPx <= 0) return@detectTapGestures
                                val fraction = (offset.x / trackWidthPx.toFloat()).coerceIn(0f, 1f)
                                val target = (fraction * durationMs).roundToLong().coerceIn(0L, durationMs)
                                controller.seekTo(target)
                                cancelPreview()
                            }
                        }
                        .pointerInput(durationMs, controller.canSeek) {
                            if (!controller.canSeek) return@pointerInput
                            detectHorizontalDragGestures(
                                onDragStart = { offset ->
                                    pointerDragging = true
                                    scrubOriginMs = latestPositionMs
                                    if (trackWidthPx > 0) {
                                        val fraction = (offset.x / trackWidthPx.toFloat()).coerceIn(0f, 1f)
                                        updatePreview((fraction * durationMs).roundToLong().coerceIn(0L, durationMs))
                                    }
                                },
                                onHorizontalDrag = { change, _ ->
                                    change.consume()
                                    if (trackWidthPx > 0) {
                                        val fraction = (change.position.x / trackWidthPx.toFloat()).coerceIn(0f, 1f)
                                        updatePreview((fraction * durationMs).roundToLong().coerceIn(0L, durationMs))
                                    }
                                },
                                onDragEnd = {
                                    pointerDragging = false
                                    commitPreviewNow()
                                },
                                onDragCancel = {
                                    pointerDragging = false
                                    cancelPreview()
                                },
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    val fraction = frameProgressFraction(displayedPositionMs, durationMs)
                    val activeColor = if (isScrubbing || focused) MaterialTheme.colorScheme.primary else Color.White
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(thumbRadius * 2 + 4.dp),
                    ) {
                        val y = size.height / 2f
                        val pad = thumbRadius.toPx()
                        val startX = pad
                        val endX = (size.width - pad).coerceAtLeast(startX)
                        val span = (endX - startX).coerceAtLeast(0f)
                        val fillX = startX + span * fraction
                        val stroke = trackHeight.toPx()
                        drawLine(
                            color = Color.White.copy(alpha = 0.28f),
                            start = Offset(startX, y),
                            end = Offset(endX, y),
                            strokeWidth = stroke,
                            cap = StrokeCap.Round,
                        )
                        if (fraction > 0f) {
                            drawLine(
                                color = activeColor,
                                start = Offset(startX, y),
                                end = Offset(fillX, y),
                                strokeWidth = stroke,
                                cap = StrokeCap.Round,
                            )
                        }
                        if (controller.canSeek) {
                            drawCircle(
                                color = Color.Black.copy(alpha = 0.45f),
                                radius = pad + 1.5.dp.toPx(),
                                center = Offset(fillX, y),
                            )
                            drawCircle(
                                color = Color.White,
                                radius = pad,
                                center = Offset(fillX, y),
                            )
                        }
                    }
                }
                Text(
                    text = makeTimeString(durationMs),
                    color = Color.White.copy(alpha = 0.85f),
                    fontWeight = FontWeight.Medium,
                    style = timeStyle,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun FrameThinProgressLine(
    fraction: Float,
    roundedEnds: Boolean,
) {
    val clamped = fraction.coerceIn(0f, 1f)
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(FRAME_PROGRESS_THIN_HEIGHT_DP.dp),
    ) {
        val radius = if (roundedEnds) CornerRadius(size.height / 2f, size.height / 2f) else CornerRadius.Zero
        drawRoundRect(
            color = Color.Black.copy(alpha = 0.40f),
            size = size,
            cornerRadius = radius,
        )
        drawRoundRect(
            color = Color.White.copy(alpha = 0.24f),
            size = size,
            cornerRadius = radius,
        )
        if (clamped > 0f) {
            drawRoundRect(
                color = Color.White.copy(alpha = 0.88f),
                size = Size(width = size.width * clamped, height = size.height),
                cornerRadius = radius,
            )
        }
    }
}
