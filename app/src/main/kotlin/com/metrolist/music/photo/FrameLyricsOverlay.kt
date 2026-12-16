package com.metrolist.music.photo

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metrolist.music.LocalPlayerConnection
import com.metrolist.music.constants.LyricsS2tEnabledKey
import com.metrolist.music.db.entities.LyricsEntity
import com.metrolist.music.di.LyricsHelperEntryPoint
import com.metrolist.music.lyrics.LyricsEntry
import com.metrolist.music.lyrics.LyricsUtils
import com.metrolist.music.lyrics.LyricsWithProvider
import com.metrolist.music.lyrics.isManualLyrics
import com.metrolist.music.lyrics.lyricsTextLooksSynced
import com.metrolist.music.models.MediaMetadata
import com.metrolist.music.ui.component.AutoResizeText
import com.metrolist.music.ui.component.FontSizeRange
import com.metrolist.music.ui.component.WordLevelLyrics
import com.metrolist.music.ui.component.wholeLineWords
import com.metrolist.music.ui.component.rememberAdaptiveUiScale
import com.metrolist.music.utils.rememberPreference
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Phone-size scale relative to the Material typography base, so 1x renders the
 * stock headline/title/body sizes on a phone and grows to 3x on large head units.
 */
const val FRAME_TEXT_BASELINE_SCALE = 1f

/** Phone-size lyric scale relative to the Material typography base. */
const val FRAME_LYRICS_BASELINE_SCALE = 1f

/**
 * Phone-size scale for the control row. Buttons are 40dp (80dp at 2x uiScale)
 * with 32dp glyphs; the tighter padding keeps the icon strip compact while
 * the scaled-up size on head units and TVs stays an easy touch target.
 */
const val FRAME_ICON_BUTTON_BASELINE_DP = 40f
const val FRAME_ICON_BASELINE_DP = 32f

/**
 * Horizontal gap between control-row icons. Kept tight so the icon strip stays
 * compact across 1x phones, car head units, and Android TV.
 */
const val FRAME_ICON_SPACING_DP = 3f

/**
 * Vertical gap between the information row (clock/song/artist) and the control row,
 * and between wrapped control rows.
 */
const val FRAME_ROW_SPACING_DP = 2.5f

/** No vertical lift: control glyphs stay centered in their touch targets. */
const val FRAME_CONTROL_ICON_LIFT_DP = 0f

/**
 * Alpha for the previous/next lyric lines relative to the current line color.
 * Kept high enough to remain readable over bright photos on top of the bottom scrim.
 */
const val FRAME_LYRICS_SIDE_ALPHA = 0.68f

/**
 * Alpha for the not-yet-sung part of the frame's current line. Sung words
 * render at full [textColor]; without dimming the unsung part the KTV sweep
 * would be invisible.
 */
const val FRAME_KTV_UNSUNG_ALPHA = 0.62f

/** Tight vertical gap between the previous/current/next lyric lines. */
const val FRAME_LYRICS_LINE_SPACING_DP = 2f

/**
 * Bottom lyric lines for the photo frame overlays. Follows the synced lyric of the current song and
 * shows the previous and next lines like the lyrics page, so it never competes with the photo above it. Plain (untimed) lyrics
 * have no current line to follow, so nothing is drawn for them.
 */
@Composable
fun BoxScope.FrameLyricsOverlay(
    textColor: Color = Color.White,
    modifier: Modifier = Modifier,
    uiScale: Float = rememberAdaptiveUiScale(),
    extraHorizontalPadding: androidx.compose.ui.unit.Dp = 0.dp,
    extraBottomPadding: androidx.compose.ui.unit.Dp = 0.dp,
    previewPositionMs: Long? = null,
) {
    val connection = LocalPlayerConnection.current ?: return
    val context = LocalContext.current
    val s2tEnabled by rememberPreference(LyricsS2tEnabledKey, defaultValue = true)
    val lyricsEntity by connection.currentLyrics.collectAsStateWithLifecycle()
    val song by connection.currentSong.collectAsStateWithLifecycle()
    val ready by connection.service.isPlayerReady.collectAsStateWithLifecycle()
    val metadata by connection.mediaMetadata.collectAsStateWithLifecycle()

    // Per-track latches: which track the automatic fetch already finished for,
    // and which track already used its one recovery pass.
    var fetchedTrack by remember { mutableStateOf<String?>(null) }
    var recoveredTrack by remember { mutableStateOf<String?>(null) }

    // Writes the fetched lyrics unless the row already holds something the pick
    // cannot improve on: a manual pick, word-synced lyrics, or line-synced
    // lyrics when the candidate is only line-synced too.
    fun replaceable(row: String?, candidate: LyricsWithProvider): Boolean = when {
        row.isNullOrBlank() || row == LyricsEntity.LYRICS_NOT_FOUND -> true
        !lyricsTextLooksSynced(row) -> true
        LyricsUtils.isWordSynced(row) -> false
        else -> LyricsUtils.isWordSynced(candidate.lyrics)
    }

    // Two-stage parallel fetch: show the first synced lyrics from any provider
    // right away (or, for the recovery pass, only write once the full cycle is
    // done), then upgrade to word-synced KTV lyrics when one arrives. Every
    // write re-reads the row so a manual pick made mid-fetch is never lost.
    suspend fun autoFetchFrameLyrics(current: MediaMetadata, showEarly: Boolean) {
        try {
            val database = connection.database
            suspend fun readRow(): String? =
                try {
                    database.lyrics(current.id).first()?.lyrics
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            suspend fun writeRow(candidate: LyricsWithProvider) {
                database.query {
                    upsert(LyricsEntity(current.id, candidate.lyrics, candidate.provider))
                }
            }

            val row = readRow()
            if (context.isManualLyrics(current.id) ||
                (!row.isNullOrBlank() && LyricsUtils.isWordSynced(row))
            ) {
                return
            }

            val helper = EntryPointAccessors.fromApplication(
                context.applicationContext,
                LyricsHelperEntryPoint::class.java,
            ).lyricsHelper()
            val result =
                helper.getFrameLyrics(current) { early ->
                    if (!showEarly) return@getFrameLyrics
                    if (context.isManualLyrics(current.id)) return@getFrameLyrics
                    if (replaceable(readRow(), early)) writeRow(early)
                }
            if (context.isManualLyrics(current.id)) return

            val best = result.upgrade ?: result.early?.takeIf { !showEarly }
            if (best != null) {
                if (replaceable(readRow(), best)) writeRow(best)
                return
            }
            // Nothing synced anywhere: cache the miss only when the row is empty,
            // so lyrics without a time axis fetched elsewhere are left alone.
            val missing = readRow()
            if (missing.isNullOrBlank() || missing == LyricsEntity.LYRICS_NOT_FOUND) {
                database.query {
                    upsert(LyricsEntity(current.id, LyricsEntity.LYRICS_NOT_FOUND, ""))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    LaunchedEffect(metadata?.id) {
        val current = metadata ?: return@LaunchedEffect
        delay(FRAME_LYRICS_FETCH_DELAY_MS)
        try {
            withContext(Dispatchers.IO) { autoFetchFrameLyrics(current, showEarly = true) }
        } finally {
            fetchedTrack = current.id
        }
    }

    // Recovery pass: another component (e.g. the player's lyrics pane) can
    // overwrite this track with lyrics that carry no time axis, which the frame
    // cannot draw, so nothing would retry. One extra pass per track restores it;
    // keying on [fetchedTrack] re-checks once the automatic fetch has finished.
    val rowIsUntimed = lyricsEntity?.takeIf { it.id == metadata?.id }?.lyrics?.let { row ->
        row.isNotBlank() && row != LyricsEntity.LYRICS_NOT_FOUND && !lyricsTextLooksSynced(row)
    } == true
    LaunchedEffect(metadata?.id, rowIsUntimed, fetchedTrack, recoveredTrack) {
        if (!rowIsUntimed) return@LaunchedEffect
        val current = metadata ?: return@LaunchedEffect
        if (fetchedTrack != current.id || recoveredTrack == current.id) return@LaunchedEffect
        recoveredTrack = current.id
        withContext(Dispatchers.IO) { autoFetchFrameLyrics(current, showEarly = false) }
    }

    val parsedLines = remember(lyricsEntity) {
        val text = lyricsEntity?.lyrics?.trim().orEmpty()
        if (text.isEmpty() || text == LyricsEntity.LYRICS_NOT_FOUND || !lyricsTextLooksSynced(text)) {
            emptyList()
        } else {
            LyricsUtils.parseLyrics(text)
        }
    }
    // OpenCC dictionary initialization can stall low-power TV CPUs for seconds;
    // display parsed lyrics right away and convert off the main thread.
    val lines by produceState(initialValue = parsedLines, parsedLines, s2tEnabled) {
        value = parsedLines
        if (s2tEnabled && parsedLines.isNotEmpty()) {
            value = withContext(Dispatchers.Default) {
                convertFrameLyricsToTraditional(parsedLines)
            }
        }
    }

    var lineIndex by remember(parsedLines) { mutableIntStateOf(-1) }
    var positionMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(lines, ready, song?.song?.lyricsOffset) {
        if (lines.isEmpty() || !ready) {
            lineIndex = -1
            return@LaunchedEffect
        }
        val offset = (song?.song?.lyricsOffset ?: 0).toLong()
        while (isActive) {
            val castHandler = connection.service.castConnectionHandler
            val position = if (castHandler?.isCasting?.value == true) {
                castHandler.castPosition.value
            } else {
                runCatching { connection.player.currentPosition }.getOrNull()
            }
            if (position != null) {
                positionMs = position
                lineIndex = LyricsUtils.findCurrentLineIndex(lines, position + offset)
            }
            delay(FRAME_LYRICS_POLL_MS)
        }
    }

    val lyricsOffset = (song?.song?.lyricsOffset ?: 0).toLong()
    val effectivePositionMs = previewPositionMs ?: positionMs
    val effectiveLineIndex = if (previewPositionMs != null && lines.isNotEmpty()) {
        LyricsUtils.findCurrentLineIndex(lines, previewPositionMs + lyricsOffset)
    } else {
        lineIndex
    }
    val entry = lines.getOrNull(effectiveLineIndex) ?: return
    if (entry.text.isBlank()) return
    val window = FrameLyricsWindow(
        lineIndex = effectiveLineIndex,
        previousEntry = lines.getOrNull(effectiveLineIndex - 1),
        currentEntry = entry,
        nextEntry = lines.getOrNull(effectiveLineIndex + 1),
    )
    // 1x is the stock Material titleLarge size on a phone; grow it with the screen
    // short edge and allow slight shrinking on 1x phones so long lines don't clip abruptly.
    val lyricShadow = remember {
        Shadow(
            color = Color.Black.copy(alpha = 0.85f),
            offset = Offset(0f, 2f),
            blurRadius = 6f,
        )
    }
    val style = MaterialTheme.typography.titleLarge.copy(shadow = lyricShadow)
    val baseFontSize = style.fontSize * FRAME_LYRICS_BASELINE_SCALE
    val minFontSize = if (uiScale <= 1.05f) baseFontSize * 0.78f else baseFontSize
    val maxFontSize = baseFontSize * uiScale
    val sideColor = textColor.copy(alpha = textColor.alpha * FRAME_LYRICS_SIDE_ALPHA)
    val reducedMotion = remember(context) {
        runCatching {
            android.provider.Settings.Global.getFloat(
                context.contentResolver,
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
        }.getOrDefault(false)
    }
    Box(
        modifier = modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color.Transparent,
                        Color.Black.copy(alpha = 0.48f),
                        Color.Black.copy(alpha = 0.78f),
                    ),
                ),
            )
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
            )
            .padding(
                start = 24.dp * uiScale + extraHorizontalPadding,
                end = 24.dp * uiScale + extraHorizontalPadding,
                top = 6.dp * uiScale,
                bottom = 6.dp * uiScale + extraBottomPadding,
            ),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = window,
            transitionSpec = {
                if (reducedMotion || previewPositionMs != null) {
                    val duration = if (reducedMotion) 0 else FRAME_LYRICS_SCRUB_FADE_MS
                    fadeIn(tween(duration)) togetherWith fadeOut(tween(duration)) using SizeTransform(clip = false)
                } else {
                    val movingUp = targetState.lineIndex >= initialState.lineIndex
                    if (movingUp) {
                        (fadeIn(tween(FRAME_LYRICS_FADE_MS)) +
                            slideInVertically(
                                tween(FRAME_LYRICS_SLIDE_MS, easing = FastOutSlowInEasing),
                            ) { fullHeight -> fullHeight / targetState.visibleLineCount }) togetherWith
                            (fadeOut(tween(FRAME_LYRICS_FADE_MS)) +
                                slideOutVertically(
                                    tween(FRAME_LYRICS_SLIDE_MS, easing = FastOutSlowInEasing),
                                ) { fullHeight -> -fullHeight / initialState.visibleLineCount }) using
                            SizeTransform(clip = false)
                    } else {
                        (fadeIn(tween(FRAME_LYRICS_FADE_MS)) +
                            slideInVertically(
                                tween(FRAME_LYRICS_SLIDE_MS, easing = FastOutSlowInEasing),
                            ) { fullHeight -> -fullHeight / targetState.visibleLineCount }) togetherWith
                            (fadeOut(tween(FRAME_LYRICS_FADE_MS)) +
                                slideOutVertically(
                                    tween(FRAME_LYRICS_SLIDE_MS, easing = FastOutSlowInEasing),
                                ) { fullHeight -> fullHeight / initialState.visibleLineCount }) using
                            SizeTransform(clip = false)
                    }
                }
            },
            label = "Photo frame lyrics",
        ) { lyricWindow ->
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(FRAME_LYRICS_LINE_SPACING_DP.dp * uiScale),
            ) {
                val previousLine = lyricWindow.previousEntry?.text?.trim().orEmpty()
                if (previousLine.isNotEmpty()) {
                    AutoResizeText(
                        text = previousLine,
                        modifier = Modifier.fillMaxWidth(),
                        fontSizeRange = FontSizeRange(min = minFontSize, max = maxFontSize),
                        color = sideColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = frameLyricsTextAlign(lyricWindow.previousEntry),
                        style = style,
                    )
                }
                FrameKtvCurrentLine(
                    entry = lyricWindow.currentEntry,
                    lineEndMs = lyricWindow.nextEntry?.time,
                    positionProvider = { effectivePositionMs },
                    overridePositionMs = previewPositionMs,
                    lyricsOffset = lyricsOffset,
                    textColor = textColor,
                    maxFontSize = maxFontSize,
                    textAlign = frameLyricsTextAlign(lyricWindow.currentEntry),
                    shadow = lyricShadow,
                )
                val nextLine = lyricWindow.nextEntry?.text?.trim().orEmpty()
                if (nextLine.isNotEmpty()) {
                    AutoResizeText(
                        text = nextLine,
                        modifier = Modifier.fillMaxWidth(),
                        fontSizeRange = FontSizeRange(min = minFontSize, max = maxFontSize),
                        color = sideColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = frameLyricsTextAlign(lyricWindow.nextEntry),
                        style = style,
                    )
                }
            }
        }
    }
}

/** Always apply the lyric provider's voice placement in the photo frame. */
private fun frameLyricsTextAlign(entry: LyricsEntry?): TextAlign = when {
    entry?.isBackground == true -> TextAlign.Center
    entry?.agent == "v1" -> TextAlign.Left
    entry?.agent == "v2" -> TextAlign.Right
    entry?.agent == "v1000" -> TextAlign.Center
    else -> TextAlign.Center
}

private data class FrameLyricsWindow(
    val lineIndex: Int,
    val previousEntry: LyricsEntry?,
    val currentEntry: LyricsEntry,
    val nextEntry: LyricsEntry?,
) {
    val visibleLineCount: Int
        get() = 1 +
            (if (previousEntry?.text?.isNotBlank() == true) 1 else 0) +
            (if (nextEntry?.text?.isNotBlank() == true) 1 else 0)
}

private const val FRAME_LYRICS_POLL_MS = 100L
private const val FRAME_LYRICS_FADE_MS = 180
private const val FRAME_LYRICS_SCRUB_FADE_MS = 60
private const val FRAME_LYRICS_SLIDE_MS = 500
private const val FRAME_LYRICS_FETCH_DELAY_MS = 500L
private const val FRAME_KTV_FALLBACK_MS = 3000L

/**
 * Current frame line rendered with the shared KTV engine. Word-synced sources
 * highlight per word; line-level sources light the whole line at once.
 * Previous/next lines stay plain dimmed text in the caller.
 */
@Composable
private fun FrameKtvCurrentLine(
    entry: LyricsEntry?,
    lineEndMs: Long?,
    positionProvider: () -> Long,
    overridePositionMs: Long?,
    lyricsOffset: Long,
    textColor: Color,
    maxFontSize: androidx.compose.ui.unit.TextUnit,
    textAlign: TextAlign,
    shadow: Shadow,
) {
    val connection = LocalPlayerConnection.current ?: return
    val item = entry ?: return
    val text = item.text.trim()
    if (text.isEmpty()) return
    val words = item.words?.takeIf { it.isNotEmpty() }
        ?: wholeLineWords(text, item.time, lineEndMs ?: (item.time + FRAME_KTV_FALLBACK_MS))
    WordLevelLyrics(
        mainText = text,
        words = words,
        isActiveLine = true,
        currentPositionState = positionProvider(),
        lyricsOffset = lyricsOffset,
        playerConnection = connection,
        lyricStyle = androidx.compose.ui.text.TextStyle(
            fontSize = maxFontSize,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
            textAlign = textAlign,
            fontFamily = MaterialTheme.typography.titleLarge.fontFamily,
            shadow = shadow,
        ),
        lineColor = textColor,
        expressiveAccent = textColor,
        isBackground = item.isBackground,
        focusedAlpha = textColor.alpha * FRAME_KTV_UNSUNG_ALPHA,
        alignment = textAlign,
        overridePositionMs = overridePositionMs,
    )
}
