package com.metrolist.music.photo

import android.text.format.DateFormat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.metrolist.music.tv.tvLocalizedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metrolist.music.LocalListenTogetherManager
import com.metrolist.music.LocalPlayerConnection
import com.metrolist.music.R
import com.metrolist.music.constants.MusicVideoQuality
import com.metrolist.music.listentogether.RoomRole
import com.metrolist.music.playback.audio.VocalReductionController
import com.metrolist.music.ui.screens.rememberWirelessMicActiveCount
import com.metrolist.music.ui.component.AutoResizeText
import com.metrolist.music.ui.component.FontSizeRange
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Top overlay (clock, song info and the control row) shared by the photo
 * frame screens. The lyrics offset -/+ buttons share the per-song offset with
 * the lyrics page dialog, so every frame adjusts the same value.
 */
@Composable
internal fun FrameOverlayContent(
    uiScale: Float,
    showClock: Boolean,
    clockActive: Boolean,
    showSongInfo: Boolean,
    showLyrics: Boolean,
    canPreviousPhoto: Boolean = false,
    canNextPhoto: Boolean = false,
    textColor: Color = Color.White,
    onSettings: () -> Unit = {},
    onPreviousPhoto: () -> Unit = {},
    onNextPhoto: () -> Unit = {},
    onSwitchLyrics: () -> Unit,
    onShowLyrics: () -> Unit = {},
    showPhotoNavigation: Boolean = true,
    showSettingsButton: Boolean = true,
    showMvModeToggle: Boolean = false,
    mvMode: Boolean = false,
    musicVideoQuality: MusicVideoQuality = MusicVideoQuality.P480,
    activeQualityLabel: String? = null,
    onToggleMvMode: () -> Unit = {},
    onOpenQualityPicker: () -> Unit = {},
    onUserInteraction: () -> Unit = {},
    extraControls: @Composable FlowRowScope.() -> Unit = {},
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
    val wirelessMicCount = rememberWirelessMicActiveCount()
    val role = LocalListenTogetherManager.current?.role?.collectAsStateWithLifecycle()?.value
    val ready = connection?.service?.isPlayerReady?.collectAsStateWithLifecycle()?.value == true
    val canControl = ready && metadata != null && role != RoomRole.GUEST
    // Same per-song offset as the lyrics page dialog: ±50ms per tap, clamped to ±3000ms.
    // Atomic DB update so rapid taps never lose increments.
    val currentSong = connection?.currentSong?.collectAsStateWithLifecycle()?.value
    val frameScope = rememberCoroutineScope()
    var offsetFeedbackTick by remember(metadata?.id) { mutableIntStateOf(0) }
    var offsetPreviewMs by remember(metadata?.id) { mutableIntStateOf(currentSong?.song?.lyricsOffset ?: 0) }
    var showOffsetFeedback by remember(metadata?.id) { mutableStateOf(false) }
    var vocalFeedbackTick by remember { mutableIntStateOf(0) }
    var vocalFeedbackText by remember { mutableStateOf<String?>(null) }
    var showVocalFeedback by remember { mutableStateOf(false) }
    var modeFeedbackTick by remember { mutableIntStateOf(0) }
    var modeFeedbackText by remember { mutableStateOf<String?>(null) }
    var showModeFeedback by remember { mutableStateOf(false) }
    LaunchedEffect(currentSong?.song?.lyricsOffset) {
        currentSong?.song?.lyricsOffset?.let { offsetPreviewMs = it }
    }
    LaunchedEffect(offsetFeedbackTick) {
        if (offsetFeedbackTick > 0) {
            showVocalFeedback = false
            showModeFeedback = false
            showOffsetFeedback = true
            delay(2_000L)
            showOffsetFeedback = false
        }
    }
    LaunchedEffect(vocalFeedbackTick) {
        if (vocalFeedbackTick > 0) {
            showOffsetFeedback = false
            showModeFeedback = false
            showVocalFeedback = true
            delay(2_000L)
            showVocalFeedback = false
        }
    }
    LaunchedEffect(modeFeedbackTick) {
        if (modeFeedbackTick > 0) {
            showOffsetFeedback = false
            showVocalFeedback = false
            showModeFeedback = true
            delay(2_000L)
            showModeFeedback = false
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
    val textShadow = remember {
        Shadow(
            color = Color.Black.copy(alpha = 0.75f),
            offset = Offset(0f, 1.5f),
            blurRadius = 4f,
        )
    }
    val titleStyle = MaterialTheme.typography.titleLarge.copy(
        platformStyle = PlatformTextStyle(includeFontPadding = false),
        lineHeight = TextUnit.Unspecified,
        shadow = textShadow,
    )
    val artistStyle = MaterialTheme.typography.bodyLarge.copy(
        platformStyle = PlatformTextStyle(includeFontPadding = false),
        lineHeight = TextUnit.Unspecified,
        shadow = textShadow,
    )
    val isChinese = LocalConfiguration.current.locales[0].language == "zh"
    Column(verticalArrangement = Arrangement.spacedBy(FRAME_ROW_SPACING_DP.dp * uiScale)) {
        // Single-line info row: clock, title and artist share one visual center.
        // Row (instead of FlowRow) vertically centers the mixed text sizes;
        // the title shrinks with an ellipsis when the row is tight.
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp * uiScale),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showClock) FrameClock(clockActive, uiScale, textColor, textShadow)
            if (showSongInfo && metadata != null) {
                AutoResizeText(
                    modifier = Modifier.weight(1f, fill = false),
                    text = metadata.title,
                    fontSizeRange = FontSizeRange(
                        min = titleStyle.fontSize * (if (uiScale <= 1.05f) 0.8f else FRAME_TEXT_BASELINE_SCALE),
                        max = titleStyle.fontSize * FRAME_TEXT_BASELINE_SCALE * uiScale,
                    ),
                    color = textColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = titleStyle,
                    onSettled = { if (it.lineCount > 0 && it.isLineEllipsized(0)) hideArtist = true },
                )
                if (!hideArtist) {
                    AutoResizeText(
                        text = metadata.artists.joinToString { it.name },
                        fontSizeRange = FontSizeRange(
                            min = artistStyle.fontSize * (if (uiScale <= 1.05f) 0.85f else FRAME_TEXT_BASELINE_SCALE),
                            max = artistStyle.fontSize * FRAME_TEXT_BASELINE_SCALE * uiScale,
                        ),
                        color = textColor,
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
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                val vocalOriginalLabel = stringResource(if (isChinese) R.string.photo_frame_vocal_original_zh_tw else R.string.photo_frame_vocal_original)
                val vocalAccompanimentLabel = stringResource(if (isChinese) R.string.photo_frame_vocal_accompaniment_zh_tw else R.string.photo_frame_vocal_accompaniment)
                val vocalMonoHint = stringResource(if (isChinese) R.string.photo_frame_vocal_reduction_mono_hint_zh_tw else R.string.photo_frame_vocal_reduction_mono_hint)
                val vocalToggleLabel = stringResource(
                    when {
                        isCasting -> if (isChinese) R.string.photo_frame_vocal_reduction_cast_hint_zh_tw else R.string.photo_frame_vocal_reduction_cast_hint
                        vocalReduction -> if (isChinese) R.string.photo_frame_vocal_switch_to_original_zh_tw else R.string.photo_frame_vocal_switch_to_original
                        else -> if (isChinese) R.string.photo_frame_vocal_switch_to_accompaniment_zh_tw else R.string.photo_frame_vocal_switch_to_accompaniment
                    },
                )
                FrameIcon(R.drawable.skip_previous, stringResource(R.string.photo_frame_previous), uiScale, enabled = canControl && canPrevious, textColor = textColor) {
                    onUserInteraction()
                    connection?.seekToPrevious()
                }
                FrameIcon(
                    if (isPlaying) R.drawable.pause else R.drawable.play,
                    stringResource(if (isPlaying) R.string.photo_frame_pause else R.string.photo_frame_play),
                    uiScale,
                    enabled = canControl,
                    textColor = textColor,
                ) {
                    onUserInteraction()
                    connection?.togglePlayPause()
                }
                FrameIcon(R.drawable.skip_next, stringResource(R.string.photo_frame_next), uiScale, enabled = canControl && canNext, textColor = textColor) {
                    onUserInteraction()
                    connection?.seekToNext()
                }
                if (showPhotoNavigation) {
                    FrameIcon(R.drawable.arrow_back, stringResource(R.string.photo_frame_previous_photo), uiScale, enabled = canPreviousPhoto, textColor = textColor) {
                        onUserInteraction()
                        onPreviousPhoto()
                    }
                    FrameIcon(R.drawable.arrow_forward, stringResource(R.string.photo_frame_next_photo), uiScale, enabled = canNextPhoto, textColor = textColor) {
                        onUserInteraction()
                        onNextPhoto()
                    }
                }
                FrameIcon(
                    icon = R.drawable.lyrics,
                    label = if (showLyrics) {
                        stringResource(R.string.switch_lyrics_source)
                    } else {
                        tvLocalizedString(
                            R.string.photo_frame_show_lyrics_action,
                            R.string.photo_frame_show_lyrics_action_zh_tw,
                        )
                    },
                    uiScale = uiScale,
                    enabled = if (showLyrics) canControl else true,
                    active = showLyrics,
                    textColor = if (showLyrics) textColor else textColor.copy(alpha = 0.45f),
                    onClick = {
                        onUserInteraction()
                        if (showLyrics) onSwitchLyrics() else onShowLyrics()
                    },
                )
                if (showLyrics) {
                    FrameIcon(R.drawable.remove, stringResource(R.string.lyrics_offset_decrease), uiScale, enabled = canAdjustOffset, textColor = textColor) {
                        onUserInteraction()
                        adjustLyricsOffset(-50)
                    }
                    FrameIcon(R.drawable.add, stringResource(R.string.lyrics_offset_increase), uiScale, enabled = canAdjustOffset, textColor = textColor) {
                        onUserInteraction()
                        adjustLyricsOffset(50)
                    }
                }
                FrameIcon(
                    icon = if (vocalReduction) R.drawable.voice_speak_off else R.drawable.voice_speak,
                    label = vocalToggleLabel,
                    uiScale = uiScale,
                    enabled = !isCasting,
                    active = vocalReduction && !isCasting,
                    textColor = textColor,
                    onClick = {
                        onUserInteraction()
                        val next = VocalReductionController.toggle()
                        vocalFeedbackText = when {
                            next && isMonoInput -> vocalMonoHint
                            next -> vocalAccompanimentLabel
                            else -> vocalOriginalLabel
                        }
                        vocalFeedbackTick++
                    },
                )
                if (showMvModeToggle) {
                    val modeSlideshowLabel = stringResource(
                        if (isChinese) R.string.tv_frame_mode_slideshow_zh_tw else R.string.tv_frame_mode_slideshow,
                    )
                    val modeMvLabel = stringResource(
                        if (isChinese) R.string.tv_frame_mode_mv_zh_tw else R.string.tv_frame_mode_mv,
                    )
                    val modeMvNoVideoHint = stringResource(
                        if (isChinese) R.string.tv_frame_mv_no_video_hint_zh_tw else R.string.tv_frame_mv_no_video_hint,
                    )
                    val modeToggleLabel = stringResource(
                        if (mvMode) {
                            if (isChinese) R.string.tv_frame_switch_to_slideshow_zh_tw else R.string.tv_frame_switch_to_slideshow
                        } else {
                            if (isChinese) R.string.tv_frame_switch_to_mv_zh_tw else R.string.tv_frame_switch_to_mv
                        },
                    )
                    FrameIcon(
                        icon = if (mvMode) R.drawable.music_video else R.drawable.insert_photo,
                        label = modeToggleLabel,
                        uiScale = uiScale,
                        active = mvMode,
                        textColor = textColor,
                        onClick = {
                            onUserInteraction()
                            val nextMvMode = !mvMode
                            onToggleMvMode()
                            modeFeedbackText = when {
                                nextMvMode && metadata?.isVideoSong != true -> modeMvNoVideoHint
                                nextMvMode -> modeMvLabel
                                else -> modeSlideshowLabel
                            }
                            modeFeedbackTick++
                        },
                    )
                    if (mvMode && metadata?.isVideoSong == true) {
                        val qualityChipText = activeQualityLabel ?: musicVideoQuality.label
                        FrameQualityPill(
                            text = qualityChipText,
                            uiScale = uiScale,
                            textColor = textColor,
                            shadow = textShadow,
                            onClick = {
                                onUserInteraction()
                                onOpenQualityPicker()
                            },
                        )
                    }
                }
                extraControls()
                if (wirelessMicCount >= 0) {
                    val micLabel = if (wirelessMicCount == 0) {
                        stringResource(
                            if (isChinese) R.string.wireless_mic_overlay_waiting_zh_tw else R.string.wireless_mic_overlay_waiting,
                        )
                    } else {
                        stringResource(
                            if (isChinese) R.string.wireless_mic_overlay_active_zh_tw else R.string.wireless_mic_overlay_active,
                            wirelessMicCount,
                        )
                    }
                    FrameWirelessMicIcon(
                        activeCount = wirelessMicCount,
                        label = micLabel,
                        uiScale = uiScale,
                        textColor = textColor,
                        clickable = showSettingsButton,
                        onClick = {
                            onUserInteraction()
                            if (showSettingsButton) onSettings()
                        },
                    )
                }
                if (showSettingsButton) {
                    // Photo selection already lives in the in-frame settings sheet; no shortcut here.
                    FrameIcon(R.drawable.settings, stringResource(R.string.photo_frame_settings), uiScale, textColor = textColor) {
                        onUserInteraction()
                        onSettings()
                    }
                }
            }
        }
        val signed = if (offsetPreviewMs > 0) "+$offsetPreviewMs" else "$offsetPreviewMs"
        val offsetStatus = stringResource(
            if (isChinese) R.string.frame_lyrics_offset_status_zh_tw else R.string.frame_lyrics_offset_status,
            signed,
        )
        val statusText = when {
            showModeFeedback -> modeFeedbackText
            showVocalFeedback -> vocalFeedbackText
            showOffsetFeedback -> offsetStatus
            else -> null
        }
        AnimatedVisibility(
            visible = !statusText.isNullOrBlank(),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color.Black.copy(alpha = 0.72f),
            ) {
                Text(
                    text = statusText.orEmpty(),
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun FrameClock(active: Boolean, uiScale: Float, textColor: Color, shadow: Shadow) {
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
        shadow = shadow,
    )
    AutoResizeText(
        text = time,
        fontSizeRange = FontSizeRange(
            min = style.fontSize * FRAME_TEXT_BASELINE_SCALE,
            max = style.fontSize * FRAME_TEXT_BASELINE_SCALE * uiScale,
        ),
        color = textColor,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        style = style,
    )
}

@Composable
internal fun FrameIcon(
    icon: Int,
    label: String,
    uiScale: Float,
    enabled: Boolean = true,
    active: Boolean = false,
    textColor: Color = Color.White,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(FRAME_ICON_BUTTON_BASELINE_DP.dp * uiScale),
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = Color.Transparent,
            contentColor = if (active) {
                Color.White
            } else {
                textColor.copy(alpha = (textColor.alpha * 0.92f).coerceIn(0f, 1f))
            },
            disabledContentColor = textColor.copy(alpha = 0.38f),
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

@Composable
private fun FrameWirelessMicIcon(
    activeCount: Int,
    label: String,
    uiScale: Float,
    textColor: Color,
    clickable: Boolean,
    onClick: () -> Unit,
) {
    val active = activeCount > 0
    val iconRes = if (active) R.drawable.mic else R.drawable.mic_off
    val tint = if (active) {
        Color.White
    } else {
        textColor.copy(alpha = (textColor.alpha * 0.55f).coerceIn(0f, 1f))
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(FRAME_ICON_BUTTON_BASELINE_DP.dp * uiScale),
    ) {
        if (clickable) {
            IconButton(
                onClick = onClick,
                modifier = Modifier.size(FRAME_ICON_BUTTON_BASELINE_DP.dp * uiScale),
                colors = IconButtonDefaults.iconButtonColors(
                    containerColor = Color.Transparent,
                    contentColor = tint,
                ),
            ) {
                Icon(
                    painterResource(iconRes),
                    label,
                    Modifier.size(FRAME_ICON_BASELINE_DP.dp * uiScale)
                        .offset(y = (-FRAME_CONTROL_ICON_LIFT_DP * uiScale).dp),
                )
            }
        } else {
            Icon(
                painterResource(iconRes),
                label,
                tint = tint,
                modifier = Modifier.size(FRAME_ICON_BASELINE_DP.dp * uiScale)
                    .offset(y = (-FRAME_CONTROL_ICON_LIFT_DP * uiScale).dp),
            )
        }
        if (activeCount > 0) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = (2.dp * uiScale), end = (2.dp * uiScale))
                    .size((15.dp * uiScale).coerceAtLeast(13.dp))
                    .background(Color.White, CircleShape),
            ) {
                Text(
                    text = activeCount.toString(),
                    color = Color.Black,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = MaterialTheme.typography.labelSmall.fontSize * (uiScale * 0.85f).coerceIn(0.75f, 1.25f),
                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                        lineHeight = TextUnit.Unspecified,
                    ),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun FrameQualityPill(
    text: String,
    uiScale: Float,
    textColor: Color,
    shadow: Shadow,
    clickable: Boolean = true,
    onClick: () -> Unit = {},
) {
    val pillModifier = Modifier.offset(y = (-FRAME_CONTROL_ICON_LIFT_DP * uiScale).dp)
    val content: @Composable () -> Unit = {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(
                horizontal = 6.dp * uiScale,
                vertical = 2.dp * uiScale,
            ),
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = MaterialTheme.typography.labelLarge.fontSize * uiScale.coerceAtMost(1.5f),
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                    lineHeight = TextUnit.Unspecified,
                    shadow = shadow,
                ),
                maxLines = 1,
            )
        }
    }
    if (clickable) {
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(10.dp),
            color = Color.Transparent,
            contentColor = textColor,
            modifier = pillModifier,
            content = content,
        )
    } else {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = Color.Transparent,
            contentColor = textColor,
            modifier = pillModifier,
            content = content,
        )
    }
}
