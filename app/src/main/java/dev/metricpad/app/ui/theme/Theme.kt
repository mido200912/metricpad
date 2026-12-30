package dev.metricpad.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

enum class AppThemeMode {
    DARK,
    LIGHT,
    SYSTEM
}

@Immutable
data class MetricPadColors(
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val surfaceActive: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val divider: Color,
    val destructive: Color,
    val isDark: Boolean
)

private val DarkPalette = MetricPadColors(
    background = DarkBackground,
    surface = DarkSurface,
    surfaceElevated = DarkSurfaceElevated,
    surfaceActive = DarkSurfaceActive,
    textPrimary = DarkTextPrimary,
    textSecondary = DarkTextSecondary,
    divider = DarkDivider,
    destructive = DarkDestructive,
    isDark = true
)

private val LightPalette = MetricPadColors(
    background = LightBackground,
    surface = LightSurface,
    surfaceElevated = LightSurfaceElevated,
    surfaceActive = LightSurfaceActive,
    textPrimary = LightTextPrimary,
    textSecondary = LightTextSecondary,
    divider = LightDivider,
    destructive = LightDestructive,
    isDark = false
)

val LocalMetricPadColors = staticCompositionLocalOf { DarkPalette }

private val DarkMaterialScheme = darkColorScheme(
    primary = DarkTextPrimary,
    onPrimary = DarkBackground,
    secondary = DarkTextSecondary,
    onSecondary = DarkBackground,
    background = DarkBackground,
    onBackground = DarkTextPrimary,
    surface = DarkSurfaceElevated,
    onSurface = DarkTextPrimary,
    surfaceVariant = DarkSurfaceActive,
    onSurfaceVariant = DarkTextSecondary,
    outline = DarkDivider,
    outlineVariant = DarkDivider,
    error = DarkDestructive,
    onError = DarkTextPrimary
)

private val LightMaterialScheme = lightColorScheme(
    primary = LightTextPrimary,
    onPrimary = LightSurface,
    secondary = LightTextSecondary,
    onSecondary = LightSurface,
    background = LightBackground,
    onBackground = LightTextPrimary,
    surface = LightSurfaceElevated,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceActive,
    onSurfaceVariant = LightTextSecondary,
    outline = LightDivider,
    outlineVariant = LightDivider,
    error = LightDestructive,
    onError = LightSurface
)

@Composable
fun MetricPadTheme(
    themeMode: AppThemeMode = AppThemeMode.DARK,
    content: @Composable () -> Unit
) {
    val useDark = when (themeMode) {
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val customColors = if (useDark) DarkPalette else LightPalette
    val materialScheme = if (useDark) DarkMaterialScheme else LightMaterialScheme

    CompositionLocalProvider(LocalMetricPadColors provides customColors) {
        MaterialTheme(
            colorScheme = materialScheme,
            typography = MetricPadTypography,
            content = content
        )
    }
}
