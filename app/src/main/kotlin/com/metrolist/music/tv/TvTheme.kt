package com.metrolist.music.tv

import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metrolist.music.ui.theme.AppTypography

/** Android TV 5% overscan safe margins on 1080p (960x540dp). */
internal val TV_OVERSCAN_HORIZONTAL = 48.dp
internal val TV_OVERSCAN_VERTICAL = 27.dp

private val tvColorScheme = darkColorScheme(
    primary = Color(0xFF89BEFF),
    onPrimary = Color(0xFF09213D),
    primaryContainer = Color(0xFF24476D),
    onPrimaryContainer = Color(0xFFF5F9FF),
    secondary = Color(0xFF9AC5F4),
    onSecondary = Color(0xFF0C233F),
    secondaryContainer = Color(0xFF1F3A58),
    onSecondaryContainer = Color(0xFFE7F1FF),
    background = Color(0xFF0B1422),
    onBackground = Color(0xFFF5F9FF),
    surface = Color(0xFF111F31),
    onSurface = Color(0xFFF5F9FF),
    surfaceVariant = Color(0xFF203149),
    onSurfaceVariant = Color(0xFFC3D1E3),
    surfaceContainer = Color(0xFF18283D),
    surfaceContainerHigh = Color(0xFF223652),
    outline = Color(0xFF9AB9DC),
    outlineVariant = Color(0xFF334A69),
    error = Color(0xFFFF8A8A),
    onError = Color(0xFF4B0808),
    errorContainer = Color(0xFF5C1922),
    onErrorContainer = Color(0xFFFFDADA),
)

/**
 * 10-foot readable typography for TV: raises small body/label tiers so no
 * screen drops below 14sp and primary body/button copy stays 16-18sp.
 */
private val tvTypography = AppTypography.copy(
    titleMedium = AppTypography.titleMedium.copy(fontSize = 18.sp, lineHeight = 26.sp),
    titleSmall = AppTypography.titleSmall.copy(fontSize = 16.sp, lineHeight = 22.sp),
    bodyLarge = AppTypography.bodyLarge.copy(fontSize = 18.sp, lineHeight = 26.sp),
    bodyMedium = AppTypography.bodyMedium.copy(fontSize = 16.sp, lineHeight = 24.sp),
    bodySmall = AppTypography.bodySmall.copy(fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = AppTypography.labelLarge.copy(fontSize = 16.sp, lineHeight = 22.sp),
    labelMedium = AppTypography.labelMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
    labelSmall = AppTypography.labelSmall.copy(fontSize = 13.sp, lineHeight = 18.sp),
)

/** Unified TV focus ring that respects the control's own [shape]. */
internal fun Modifier.tvFocusRing(
    shape: Shape = RoundedCornerShape(12.dp),
    color: Color = Color(0xFFF5F9FF),
): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    this
        .onFocusChanged { focused = it.isFocused }
        .then(if (focused) Modifier.border(3.dp, color, shape) else Modifier)
}

@Composable
fun TvTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = tvColorScheme, typography = tvTypography, content = content)
}
