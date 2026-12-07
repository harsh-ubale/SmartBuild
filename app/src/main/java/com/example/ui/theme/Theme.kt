package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.data.model.ThemeMode

private val SmartBuildLightColorScheme = lightColorScheme(
    primary = SmartOrange,
    onPrimary = Color.White,
    primaryContainer = SmartOrangeContainerLight,
    onPrimaryContainer = SmartOrangeDark,
    secondary = SlateSteel,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE2E8F0),
    onSecondaryContainer = SlateSteel,
    tertiary = SmartOrangeLight,
    onTertiary = Color.White,
    background = LightBackground,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightTextSecondary,
    outline = LightOutline,
    error = DangerCrimson,
    onError = Color.White,
    errorContainer = DangerCrimsonContainer,
    onErrorContainer = DangerCrimson
)

private val SmartBuildDarkColorScheme = darkColorScheme(
    primary = SmartOrange,
    onPrimary = Color(0xFF1A1209),
    primaryContainer = SmartOrangeContainerDark,
    onPrimaryContainer = SmartOrangeLight,
    secondary = SlateSteelLight,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF2B3544),
    onSecondaryContainer = Color(0xFFE2E8F0),
    tertiary = SmartOrangeLight,
    onTertiary = Color(0xFF1A1209),
    background = DarkBackground,
    onBackground = DarkTextPrimary,
    surface = DarkSurface,
    onSurface = DarkTextPrimary,
    surfaceVariant = DarkCard,
    onSurfaceVariant = DarkTextSecondary,
    outline = DarkOutline,
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF7F1D1D),
    onErrorContainer = Color(0xFFFEE2E2)
)

val SmartBuildShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun SmartBuildTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val useDarkTheme = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val colorScheme = if (useDarkTheme) SmartBuildDarkColorScheme else SmartBuildLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = SmartBuildTypography,
        shapes = SmartBuildShapes,
        content = content
    )
}
