package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val TioLensDarkScheme = darkColorScheme(
    primary = OpticalCyan,
    onPrimary = ObsidianVoid,
    primaryContainer = ObsidianCard,
    onPrimaryContainer = TextPrimary,
    secondary = LeicaAmber,
    onSecondary = ObsidianVoid,
    secondaryContainer = ObsidianElevated,
    onSecondaryContainer = TextPrimary,
    tertiary = FocusEmerald,
    onTertiary = ObsidianVoid,
    background = ObsidianVoid,
    onBackground = TextPrimary,
    surface = ObsidianSurface,
    onSurface = TextPrimary,
    surfaceVariant = ObsidianElevated,
    onSurfaceVariant = TextSecondary,
    outline = ObsidianStroke,
    error = CinemaRed,
    onError = TextPrimary
)

@Composable
fun TioLensCamTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = TioLensDarkScheme,
        typography = TioLensTypography,
        content = content
    )
}
