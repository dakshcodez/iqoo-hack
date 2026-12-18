package com.gharparakh.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gharparakh.R

// ---- Type -------------------------------------------------------------------------------------
// Plus Jakarta Sans (OFL-1.1), bundled because the app is offline. Devanagari falls back to the
// system font, so Hindi strings render with the phone's Noto Devanagari.

private fun jakarta(weight: Int) = Font(
    R.font.plus_jakarta_sans,
    weight = FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

val Jakarta = FontFamily(jakarta(400), jakarta(500), jakarta(600), jakarta(700), jakarta(800))

private fun style(size: Int, line: Int, weight: FontWeight, tracking: Double = 0.0) = TextStyle(
    fontFamily = Jakarta,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.sp,
)

private val AppTypography = Typography(
    displaySmall = style(34, 40, FontWeight.ExtraBold, -0.5),
    headlineLarge = style(30, 36, FontWeight.ExtraBold, -0.4),
    headlineMedium = style(26, 32, FontWeight.Bold, -0.3),
    headlineSmall = style(22, 28, FontWeight.Bold, -0.2),
    titleLarge = style(20, 26, FontWeight.Bold, -0.1),
    titleMedium = style(17, 23, FontWeight.SemiBold),
    titleSmall = style(15, 20, FontWeight.SemiBold),
    bodyLarge = style(17, 25, FontWeight.Normal),
    bodyMedium = style(15, 22, FontWeight.Normal),
    bodySmall = style(13, 18, FontWeight.Normal),
    labelLarge = style(16, 20, FontWeight.Bold),
    labelMedium = style(13, 16, FontWeight.SemiBold, 0.2),
    labelSmall = style(11, 14, FontWeight.Bold, 0.6),
)

// ---- Colour -----------------------------------------------------------------------------------
// Warm beige paper, walnut for trust, terracotta for action: a home, not a lab. Always this
// light beige scheme, even when the phone is in dark mode, so the brand looks the same everywhere.
// High contrast on purpose (every on-colour pair is at least WCAG AA 4.5:1): the app is used in
// bright, dusty, unfinished flats. No dynamic colour, so every phone shows the same brand.

private object Palette {
    val Teal900 = Color(0xFF00302D)
    val Teal800 = Color(0xFF004843)
    val Teal700 = Color(0xFF0B5F59)
    val Teal300 = Color(0xFF7DD5CB)
    val Teal100 = Color(0xFFCDEEE9)
    val Terracotta700 = Color(0xFFA4472A)
    val Terracotta300 = Color(0xFFFFB59C)
    val Terracotta100 = Color(0xFFFFE2D6)
    val Slate600 = Color(0xFF4A5C7A)
    val Slate300 = Color(0xFFB4C5E6)
    val Slate100 = Color(0xFFDCE4F4)
    val Sand = Color(0xFFF2E9DB)
    val Cream = Color(0xFFFBF7F0)
    val Beige = Color(0xFFE7DBC8)
    val Walnut700 = Color(0xFF6E5038)
    val Walnut900 = Color(0xFF3B2A1C)
    // #8E6B4B left the header's muted text at 3.7:1; this keeps white and 80% white at AA (4.5:1+).
    val Caramel = Color(0xFF7A5A3E)
    val Latte100 = Color(0xFFEEDFCB)
    val Ink = Color(0xFF1A1F1D)
}

private val LightColors = lightColorScheme(
    primary = Palette.Walnut700,
    onPrimary = Color.White,
    primaryContainer = Palette.Latte100,
    onPrimaryContainer = Palette.Walnut900,
    secondary = Palette.Terracotta700,
    onSecondary = Color.White,
    secondaryContainer = Palette.Terracotta100,
    onSecondaryContainer = Color(0xFF3F1203),
    tertiary = Palette.Slate600,
    onTertiary = Color.White,
    tertiaryContainer = Palette.Slate100,
    onTertiaryContainer = Color(0xFF13213A),
    error = Color(0xFFB3261E),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410E0B),
    background = Palette.Sand,
    onBackground = Palette.Ink,
    surface = Palette.Sand,
    onSurface = Palette.Ink,
    surfaceVariant = Palette.Beige,
    onSurfaceVariant = Color(0xFF4E4438),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Palette.Cream,
    surfaceContainer = Palette.Cream,
    surfaceContainerHigh = Color(0xFFF6EFE4),
    surfaceContainerHighest = Palette.Beige,
    outline = Color(0xFF80735F),
    outlineVariant = Color(0xFFDCCDB6),
)

private val DarkColors = darkColorScheme(
    primary = Palette.Teal300,
    onPrimary = Color(0xFF003733),
    primaryContainer = Palette.Teal800,
    onPrimaryContainer = Palette.Teal100,
    secondary = Palette.Terracotta300,
    onSecondary = Color(0xFF561F0B),
    secondaryContainer = Color(0xFF7A3018),
    onSecondaryContainer = Palette.Terracotta100,
    tertiary = Palette.Slate300,
    onTertiary = Color(0xFF1D2F4B),
    tertiaryContainer = Color(0xFF334563),
    onTertiaryContainer = Palette.Slate100,
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF101413),
    onBackground = Color(0xFFE6ECE9),
    surface = Color(0xFF101413),
    onSurface = Color(0xFFE6ECE9),
    surfaceVariant = Color(0xFF2A322F),
    onSurfaceVariant = Color(0xFFBEC8C4),
    surfaceContainerLowest = Color(0xFF0B0F0E),
    surfaceContainerLow = Color(0xFF181D1B),
    surfaceContainer = Color(0xFF1C2220),
    surfaceContainerHigh = Color(0xFF232A27),
    surfaceContainerHighest = Color(0xFF2A322F),
    outline = Color(0xFF889290),
    outlineVariant = Color(0xFF353D3A),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/**
 * Result colours shared by every module: solid/ok, uncertain, defect. Same in both themes, used as
 * solid fills with their own on-colour (each pair is at least 4.5:1). Never the only signal: every
 * result also carries an icon and a word.
 */
object ResultColors {
    val Ok = Color(0xFF17805A)
    val Uncertain = Color(0xFFE5A100)
    val Defect = Color(0xFFC23B3B)
    val OnOk = Color.White
    val OnUncertain = Color(0xFF231A00)
    val OnDefect = Color.White
}

/** Brand extras that Material's ColorScheme has no slot for. */
@Immutable
data class BrandColors(
    val hero: Brush,
    val onHero: Color,
    val onHeroMuted: Color,
    val live: Brush,
)

private val LightBrand = BrandColors(
    hero = Brush.linearGradient(listOf(Palette.Caramel, Palette.Walnut900)),
    onHero = Color.White,
    onHeroMuted = Color(0xCCFFFFFF),
    live = Brush.linearGradient(listOf(Color(0xFF1D2F4B), Palette.Slate600)),
)

private val DarkBrand = BrandColors(
    hero = Brush.linearGradient(listOf(Color(0xFF0D5C56), Color(0xFF062B28))),
    onHero = Color.White,
    onHeroMuted = Color(0xCCFFFFFF),
    live = Brush.linearGradient(listOf(Color(0xFF17243B), Color(0xFF3A4E70))),
)

val LocalBrandColors = staticCompositionLocalOf { LightBrand }

object GharParakhTheme {
    val brand: BrandColors @Composable get() = LocalBrandColors.current
}

@Composable
fun GharParakhTheme(darkTheme: Boolean = false, content: @Composable () -> Unit) {
    val colors: ColorScheme = if (darkTheme) DarkColors else LightColors
    androidx.compose.runtime.CompositionLocalProvider(LocalBrandColors provides if (darkTheme) DarkBrand else LightBrand) {
        MaterialTheme(colorScheme = colors, typography = AppTypography, shapes = AppShapes, content = content)
    }
}
