package com.metrolist.music.photo

import androidx.compose.ui.unit.dp
import com.metrolist.music.tv.TV_OVERSCAN_VERTICAL
import org.junit.Assert.assertEquals
import org.junit.Test

class FrameProgressBarTest {
    @Test
    fun progressFractionHandlesZeroNegativeAndOutOfBounds() {
        assertEquals(0f, frameProgressFraction(10_000L, 0L), 0.0001f)
        assertEquals(0f, frameProgressFraction(10_000L, -100L), 0.0001f)
        assertEquals(0f, frameProgressFraction(-500L, 60_000L), 0.0001f)
        assertEquals(0.5f, frameProgressFraction(30_000L, 60_000L), 0.0001f)
        assertEquals(1f, frameProgressFraction(90_000L, 60_000L), 0.0001f)
    }

    @Test
    fun tvSeekStepAcceleratesOnLongPress() {
        assertEquals(5_000L, frameSeekStepMs(0))
        assertEquals(5_000L, frameSeekStepMs(2))
        assertEquals(10_000L, frameSeekStepMs(3))
        assertEquals(10_000L, frameSeekStepMs(7))
        assertEquals(20_000L, frameSeekStepMs(8))
        assertEquals(20_000L, frameSeekStepMs(20))
    }

    @Test
    fun clampedSeekTargetStaysWithinTrackBounds() {
        assertEquals(0L, frameClampedSeekTarget(3_000L, -5_000L, 180_000L))
        assertEquals(25_000L, frameClampedSeekTarget(20_000L, 5_000L, 180_000L))
        assertEquals(180_000L, frameClampedSeekTarget(175_000L, 10_000L, 180_000L))
        assertEquals(0L, frameClampedSeekTarget(10_000L, 5_000L, 0L))
    }

    @Test
    fun seekDeltaLabelFormatsPositiveNegativeAndZero() {
        assertEquals("0:00", frameSeekDeltaLabel(0L))
        assertEquals("+0:05", frameSeekDeltaLabel(5_000L))
        assertEquals("-0:15", frameSeekDeltaLabel(-15_000L))
        assertEquals("+1:05", frameSeekDeltaLabel(65_000L))
    }

    @Test
    fun lyricsBottomClearanceLeavesSpaceForThinAndFullProgressBar() {
        assertEquals(0.dp, frameLyricsBottomClearance(showControls = true, hasProgress = false, uiScale = 1f))
        assertEquals(
            FRAME_PROGRESS_THIN_CLEARANCE_DP.dp,
            frameLyricsBottomClearance(showControls = false, hasProgress = true, uiScale = 1.5f),
        )
        assertEquals(
            (FRAME_PROGRESS_CONTROLS_CLEARANCE_DP * 1.5f).dp,
            frameLyricsBottomClearance(showControls = true, hasProgress = true, uiScale = 1.5f),
        )
        assertEquals(
            (FRAME_PROGRESS_CONTROLS_CLEARANCE_DP * FRAME_PROGRESS_CLEARANCE_MAX_SCALE).dp,
            frameLyricsBottomClearance(showControls = true, hasProgress = true, uiScale = 3f),
        )
        val tvBase = TV_OVERSCAN_VERTICAL / 2
        assertEquals(
            tvBase + FRAME_PROGRESS_THIN_CLEARANCE_DP.dp,
            frameLyricsBottomClearance(showControls = false, hasProgress = true, uiScale = 1f, baseBottomPadding = tvBase, tvMode = true),
        )
        assertEquals(
            tvBase + FRAME_PROGRESS_TV_CONTROLS_CLEARANCE_DP.dp,
            frameLyricsBottomClearance(showControls = true, hasProgress = true, uiScale = 1f, baseBottomPadding = tvBase, tvMode = true),
        )
        assertEquals(
            (FRAME_PROGRESS_TV_CONTROLS_CLEARANCE_DP * FRAME_PROGRESS_CLEARANCE_MAX_SCALE).dp,
            frameLyricsBottomClearance(showControls = true, hasProgress = true, uiScale = 3f, tvMode = true),
        )
    }
}
