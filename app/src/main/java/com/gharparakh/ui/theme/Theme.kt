package com.gharparakh.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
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
// Deep green for trust, saffron for action. High contrast on purpose: the app is used in bright,
// dusty, unfinished flats. No dynamic colour, so every phone shows the same thing in the demo.

private object Palette {
    val Green900 = Color(0xFF07352A)
    val Green800 = Color(0xFF0B4A3A)
    val Green700 = Color(0xFF0F5D4A)
    val Green300 = Color(0xFF7FD9B9)
    val Green100 = Color(0xFFD3F1E5)
    val Saffron600 = Color(0xFFD9761A)
    val Saffron300 = Color(0xFFFFB866)
    val Saffron100 = Color(0xFFFFE6CC)
    val Indigo600 = Color(0xFF4053C9)
    val Indigo300 = Color(0xFFA9B5FF)
    val Indigo100 = Color(0xFFE1E5FF)
    val Paper = Color(0xFFF6F4EE)
    val Ink = Color(0xFF14201B)
}

private val LightColors = lightColorScheme(
    primary = Palette.Green700,
    onPrimary = Color.White,
    primaryContainer = Palette.Green100,
    onPrimaryContainer = Palette.Green900,
    secondary = Palette.Saffron600,
    onSecondary = Color.White,
    secondaryContainer = Palette.Saffron100,
    onSecondaryContainer = Color(0xFF4A2500),
    tertiary = Palette.Indigo600,
    onTertiary = Color.White,
    tertiaryContainer = Palette.Indigo100,
    onTertiaryContainer = Color(0xFF101B66),
    error = Color(0xFFC62E2E),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF5C0E0E),
    background = Palette.Paper,
    onBackground = Palette.Ink,
    surface = Palette.Paper,
    onSurface = Palette.Ink,
    surfaceVariant = Color(0xFFE6E2D8),
    onSurfaceVariant = Color(0xFF4E5852),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFCFBF7),
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color(0xFFEFECE4),
    surfaceContainerHighest = Color(0xFFE6E2D8),
    outline = Color(0xFFC9C3B6),
    outlineVariant = Color(0xFFE3DED3),
)

private val DarkColors = darkColorScheme(
    primary = Palette.Green300,
    onPrimary = Palette.Green900,
    primaryContainer = Palette.Green800,
    onPrimaryContainer = Palette.Green100,
    secondary = Palette.Saffron300,
    onSecondary = Color(0xFF3D1F00),
    secondaryContainer = Color(0xFF5A3200),
    onSecondaryContainer = Palette.Saffron100,
    tertiary = Palette.Indigo300,
    onTertiary = Color(0xFF0D1660),
    tertiaryContainer = Color(0xFF26338F),
    onTertiaryContainer = Palette.Indigo100,
    error = Color(0xFFFF8A80),
    errorContainer = Color(0xFF7A1A1A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF0D1311),
    onBackground = Color(0xFFEAF0EC),
    surface = Color(0xFF0D1311),
    onSurface = Color(0xFFEAF0EC),
    surfaceVariant = Color(0xFF26302B),
    onSurfaceVariant = Color(0xFFB9C4BE),
    surfaceContainerLowest = Color(0xFF090E0C),
    surfaceContainerLow = Color(0xFF121916),
    surfaceContainer = Color(0xFF17201C),
    surfaceContainerHigh = Color(0xFF1E2824),
    surfaceContainerHighest = Color(0xFF26302B),
    outline = Color(0xFF3F4A45),
    outlineVariant = Color(0xFF2C3632),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

/** Result colours shared by every module: solid/ok, uncertain, defect. Same in both themes. */
object ResultColors {
    val Ok = Color(0xFF1F9D6B)
    val Uncertain = Color(0xFFE5A100)
    val Defect = Color(0xFFD64545)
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
    hero = Brush.linearGradient(listOf(Palette.Green700, Palette.Green900)),
    onHero = Color.White,
    onHeroMuted = Color(0xCCFFFFFF),
    live = Brush.linearGradient(listOf(Color(0xFF1F2A6B), Palette.Indigo600)),
)

private val DarkBrand = BrandColors(
    hero = Brush.linearGradient(listOf(Color(0xFF14624D), Color(0xFF0A3127))),
    onHero = Color.White,
    onHeroMuted = Color(0xCCFFFFFF),
    live = Brush.linearGradient(listOf(Color(0xFF1B2357), Color(0xFF34449F))),
)

val LocalBrandColors = staticCompositionLocalOf { LightBrand }

object GharParakhTheme {
    val brand: BrandColors @Composable get() = LocalBrandColors.current
}

@Composable
fun GharParakhTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors: ColorScheme = if (darkTheme) DarkColors else LightColors
    androidx.compose.runtime.CompositionLocalProvider(LocalBrandColors provides if (darkTheme) DarkBrand else LightBrand) {
        MaterialTheme(colorScheme = colors, typography = AppTypography, shapes = AppShapes, content = content)
    }
}
