package com.nursestore.inventory

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Immutable
data class AppPalette(
    val paper: Color,
    val surface: Color,
    val ink: Color,
    val muted: Color,
    val rule: Color,
    val accent: Color,
    val accentDeep: Color,
    val accentTint: Color,
    val ok: Color,
    val okTint: Color,
    val low: Color,
    val lowTint: Color,
    val warn: Color,
    val warnTint: Color,
    val onAccent: Color,
)

private val LightAppPalette = AppPalette(
    paper = LightCanvas,
    surface = LightSurface,
    ink = LightTextMain,
    muted = LightTextMuted,
    rule = LightBorder,
    accent = LightAccent,
    accentDeep = LightAccentDeep,
    accentTint = LightAccentTint,
    ok = LightSuccess,
    okTint = LightSuccessTint,
    low = LightDanger,
    lowTint = LightDangerTint,
    warn = LightWarningText,
    warnTint = LightWarningTint,
    onAccent = Color.White,
)

private val DarkAppPalette = AppPalette(
    paper = DarkCanvas,
    surface = DarkSurface,
    ink = DarkTextMain,
    muted = DarkTextMuted,
    rule = DarkBorder,
    accent = DarkAccent,
    accentDeep = DarkAccentDeep,
    accentTint = DarkAccentTint,
    ok = DarkSuccess,
    okTint = DarkSuccessTint,
    low = DarkDanger,
    lowTint = DarkDangerTint,
    warn = DarkWarningText,
    warnTint = DarkWarningTint,
    onAccent = DarkCanvas,
)

private val LocalAppPalette = staticCompositionLocalOf { LightAppPalette }

/** Theme-aware semantic tokens mapped to the light/dark palette from memory.md. */
object Palette {
    val Paper: Color @Composable @ReadOnlyComposable get() = LocalAppPalette.current.paper
    val Surface: Color @Composable @ReadOnlyComposable get() = LocalAppPalette.current.surface
    val Ink: Color @Composable @ReadOnlyComposable get() = LocalAppPalette.current.ink
    val Muted: Color @Composable @ReadOnlyComposable get() = LocalAppPalette.current.muted
    val Rule: Color @Composable @ReadOnlyComposable get() = LocalAppPalette.current.rule
    val Scrub: Color @Composable @ReadOnlyComposable get() = LocalAppPalette.current.accent
    val ScrubDeep: Color @Composable @ReadOnlyComposable get() = LocalAppPalette.current.accentDeep
    val ScrubTint: Color @Composable @ReadOnlyComposable get() = LocalAppPalette.current.accentTint
    val Ok: Color @Composable @ReadOnlyComposable get() = LocalAppPalette.current.ok
    val OkTint: Color @Composable @ReadOnlyComposable get() = LocalAppPalette.current.okTint
    val Low: Color @Composable @ReadOnlyComposable get() = LocalAppPalette.current.low
    val LowTint: Color @Composable @ReadOnlyComposable get() = LocalAppPalette.current.lowTint
    val Warn: Color @Composable @ReadOnlyComposable get() = LocalAppPalette.current.warn
    val WarnTint: Color @Composable @ReadOnlyComposable get() = LocalAppPalette.current.warnTint
    val OnAccent: Color @Composable @ReadOnlyComposable get() = LocalAppPalette.current.onAccent
}

private val LightColors = lightColorScheme(
    primary = LightAccent,
    onPrimary = Color.White,
    primaryContainer = LightAccentTint,
    onPrimaryContainer = LightAccentDeep,
    secondary = LightAccentDeep,
    onSecondary = Color.White,
    secondaryContainer = LightAccentTint,
    onSecondaryContainer = LightAccentDeep,
    background = LightCanvas,
    onBackground = LightTextMain,
    surface = LightSurface,
    onSurface = LightTextMain,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightTextMuted,
    surfaceContainerLowest = LightSurface,
    surfaceContainerLow = LightSurface,
    surfaceContainer = LightSurface,
    surfaceContainerHigh = LightSurface,
    surfaceContainerHighest = LightSurface,
    outline = LightTextMuted,
    outlineVariant = LightBorder,
    error = LightDanger,
    onError = Color.White,
    errorContainer = LightDangerTint,
    onErrorContainer = LightDanger,
    inverseSurface = LightTextMain,
    inverseOnSurface = LightCanvas,
)

private val DarkColors = darkColorScheme(
    primary = DarkAccent,
    onPrimary = DarkCanvas,
    primaryContainer = DarkAccentTint,
    onPrimaryContainer = DarkAccentDeep,
    secondary = DarkAccentDeep,
    onSecondary = DarkCanvas,
    secondaryContainer = DarkAccentTint,
    onSecondaryContainer = DarkAccentDeep,
    background = DarkCanvas,
    onBackground = DarkTextMain,
    surface = DarkSurface,
    onSurface = DarkTextMain,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkTextMuted,
    surfaceContainerLowest = DarkSurface,
    surfaceContainerLow = DarkSurface,
    surfaceContainer = DarkSurface,
    surfaceContainerHigh = DarkSurface,
    surfaceContainerHighest = DarkSurface,
    outline = DarkTextMuted,
    outlineVariant = DarkBorder,
    error = DarkDanger,
    onError = DarkCanvas,
    errorContainer = DarkDangerTint,
    onErrorContainer = DarkDanger,
    inverseSurface = DarkTextMain,
    inverseOnSurface = DarkCanvas,
)

// Tabular figures everywhere: stock counts and dates line up like a ledger.
private fun style(size: Int, line: Int, weight: FontWeight, tracking: Double = 0.0) = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontSize = size.sp,
    lineHeight = line.sp,
    fontWeight = weight,
    letterSpacing = tracking.sp,
    fontFeatureSettings = "tnum",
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
fun NursingStoreTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) DarkAppPalette else LightAppPalette
    val colorScheme = if (darkTheme) DarkColors else LightColors
    CompositionLocalProvider(LocalAppPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}
