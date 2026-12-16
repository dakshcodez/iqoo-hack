package com.gharparakh.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// High contrast on purpose: the app is used in bright, unfinished flats. No dynamic colour.
private val Green = Color(0xFF0B6E4F)
private val GreenLight = Color(0xFF5FD3A6)
private val Amber = Color(0xFFF2B134)
private val Red = Color(0xFFD64545)

/** Result colours shared by every module: solid/ok, uncertain, defect. */
object ResultColors {
    val Ok = Color(0xFF2E9D6A)
    val Uncertain = Amber
    val Defect = Red
}

private val DarkColors = darkColorScheme(
    primary = GreenLight,
    onPrimary = Color(0xFF00281A),
    secondary = Amber,
    onSecondary = Color(0xFF2A1C00),
    error = Color(0xFFFF8A80),
    background = Color(0xFF101412),
    onBackground = Color(0xFFF1F5F2),
    surface = Color(0xFF161B18),
    onSurface = Color(0xFFF1F5F2),
    surfaceVariant = Color(0xFF243029),
    onSurfaceVariant = Color(0xFFC9D4CD),
)

private val LightColors = lightColorScheme(
    primary = Green,
    onPrimary = Color.White,
    secondary = Color(0xFF8A5A00),
    onSecondary = Color.White,
    error = Red,
    background = Color(0xFFFAFCFA),
    onBackground = Color(0xFF0E1411),
    surface = Color.White,
    onSurface = Color(0xFF0E1411),
    surfaceVariant = Color(0xFFE2EBE5),
    onSurfaceVariant = Color(0xFF2E3A33),
)

private val AppTypography = Typography().let { base ->
    base.copy(
        headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        bodyLarge = TextStyle(fontSize = 18.sp, lineHeight = 26.sp),
        labelLarge = base.labelLarge.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
    )
}

@Composable
fun GharParakhTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = AppTypography,
        content = content,
    )
}
