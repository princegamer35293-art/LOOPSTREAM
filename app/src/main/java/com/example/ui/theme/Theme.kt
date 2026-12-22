package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val BroadcastDarkColorScheme = darkColorScheme(
    primary = StudioCrimson,
    onPrimary = Color.White,
    primaryContainer = StudioCrimsonContainer,
    onPrimaryContainer = StudioOnCrimsonContainer,
    secondary = StudioSky,
    onSecondary = Color(0xFF062030),
    secondaryContainer = StudioSkyContainer,
    onSecondaryContainer = StudioOnSkyContainer,
    tertiary = StudioEmerald,
    onTertiary = Color(0xFF042414),
    tertiaryContainer = StudioEmeraldContainer,
    onTertiaryContainer = Color(0xFFB9F6CA),
    background = StudioBg,
    onBackground = StudioTextPrimary,
    surface = StudioSurface,
    onSurface = StudioTextPrimary,
    surfaceVariant = StudioSurfaceVariant,
    onSurfaceVariant = StudioTextSecondary,
    outline = StudioOutline,
    outlineVariant = StudioOutlineVariant,
    error = StudioError,
    onError = Color.White,
    errorContainer = StudioErrorContainer,
    onErrorContainer = Color(0xFFFFD6D6)
)

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = true,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = BroadcastDarkColorScheme,
        typography = Typography,
        content = content
    )
}
