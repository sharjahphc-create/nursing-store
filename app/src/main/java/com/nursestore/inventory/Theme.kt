package com.nursestore.inventory

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Cool grey-green paper, ink-navy type, a single scrub-teal action colour. */
object Palette {
    val Paper = Color(0xFFEFF2F1)
    val Surface = Color(0xFFFFFFFF)
    val Ink = Color(0xFF13202A)
    val Muted = Color(0xFF51606B)
    val Rule = Color(0xFFD3DAD8)
    val Scrub = Color(0xFF0F6E73)
    val ScrubDeep = Color(0xFF0A4B4F)
    val ScrubTint = Color(0xFFDCEBEA)
    val Ok = Color(0xFF2B7A4B)
    val OkTint = Color(0xFFE1F0E6)
    val Low = Color(0xFFBB3320)
    val LowTint = Color(0xFFFBE7E3)
    val Warn = Color(0xFF8F5B05)
    val WarnTint = Color(0xFFFBEFD5)
}

private val Colors = lightColorScheme(
    primary = Palette.Scrub, onPrimary = Color.White,
    primaryContainer = Palette.ScrubTint, onPrimaryContainer = Palette.ScrubDeep,
    secondary = Palette.ScrubDeep, onSecondary = Color.White,
    secondaryContainer = Palette.ScrubTint, onSecondaryContainer = Palette.ScrubDeep,
    background = Palette.Paper, onBackground = Palette.Ink,
    surface = Palette.Surface, onSurface = Palette.Ink,
    surfaceVariant = Color(0xFFE4E9E8), onSurfaceVariant = Palette.Muted,
    surfaceContainerLowest = Palette.Surface, surfaceContainerLow = Palette.Surface,
    surfaceContainer = Palette.Surface, surfaceContainerHigh = Palette.Surface,
    surfaceContainerHighest = Palette.Surface,
    outline = Color(0xFF7C8A93), outlineVariant = Palette.Rule,
    error = Palette.Low, onError = Color.White,
    errorContainer = Palette.LowTint, onErrorContainer = Palette.Low,
    inverseSurface = Palette.Ink, inverseOnSurface = Color.White,
)

// Tabular figures everywhere: stock counts and dates line up like a ledger.
private fun style(size: Int, line: Int, weight: FontWeight, tracking: Double = 0.0) = TextStyle(
    fontFamily = FontFamily.SansSerif, fontSize = size.sp, lineHeight = line.sp,
    fontWeight = weight, letterSpacing = tracking.sp, fontFeatureSettings = "tnum",
)

private val AppTypography = Typography(
    headlineMedium = style(28, 32, FontWeight.Bold, -0.6),
    titleLarge = style(20, 26, FontWeight.SemiBold, -0.2),
    titleMedium = style(16, 21, FontWeight.SemiBold, -0.1),
    titleSmall = style(14, 19, FontWeight.SemiBold),
    bodyLarge = style(16, 23, FontWeight.Normal),
    bodyMedium = style(14, 20, FontWeight.Normal),
    bodySmall = style(12, 17, FontWeight.Normal),
    labelLarge = style(14, 18, FontWeight.Medium),
    labelMedium = style(12, 16, FontWeight.Medium),
    labelSmall = style(11, 14, FontWeight.SemiBold, 0.1),
)

/** Monospace is reserved for barcode values, where character-by-character reading matters. */
val CodeStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(12.dp),
    extraLarge = RoundedCornerShape(14.dp),
)

@Composable
fun NursingStoreTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, typography = AppTypography, shapes = AppShapes, content = content)
}
