package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import com.example.model.AppTheme

private fun buildColorScheme(palette: NexusPalette): ColorScheme = darkColorScheme(
    primary = palette.accent,
    onPrimary = palette.onAccent,
    primaryContainer = palette.activePillFill,
    onPrimaryContainer = palette.textPrimary,
    secondary = palette.secondaryAccent,
    onSecondary = palette.onAccent,
    secondaryContainer = palette.surfaceElevated,
    onSecondaryContainer = palette.accentBright,
    tertiary = palette.accentBright,
    onTertiary = palette.onAccent,
    tertiaryContainer = palette.surfaceElevated,
    onTertiaryContainer = palette.textPrimary,
    error = palette.statusCrimson,
    onError = palette.onAccent,
    errorContainer = palette.surfaceElevated,
    onErrorContainer = palette.statusCrimson,
    background = palette.backgroundTop,
    onBackground = palette.textPrimary,
    surface = palette.surface,
    onSurface = palette.textPrimary,
    surfaceVariant = palette.surfaceElevated,
    onSurfaceVariant = palette.textSecondary,
    surfaceContainerLowest = palette.obsidianVoid,
    surfaceContainerLow = palette.navSurface,
    surfaceContainer = palette.surface,
    surfaceContainerHigh = palette.surfaceElevated,
    surfaceContainerHighest = palette.surfaceHighest,
    outline = palette.border,
    outlineVariant = palette.divider
)

val NexusShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(22.dp)
)

@Composable
fun NexusControlTheme(
    appTheme: AppTheme = AppTheme.MONOCHROME,
    content: @Composable () -> Unit
) {
    val palette = remember(appTheme) { paletteForTheme(appTheme) }
    val colorScheme = remember(palette) { buildColorScheme(palette) }

    CompositionLocalProvider(LocalNexusPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = NexusShapes,
            content = content
        )
    }
}
