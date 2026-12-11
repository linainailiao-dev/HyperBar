package com.hyperlyric.status.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val HyperDarkColorScheme = darkColorScheme(
    primary = Color(0xFF4D8DFF),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF1D3564),
    onPrimaryContainer = Color(0xFFD6E4FF),
    secondary = Color(0xFF7FA8FF),
    onSecondary = Color(0xFF0A1936),
    background = Color(0xFF0D1017),
    onBackground = Color(0xFFEEF1F7),
    surface = Color(0xFF151923),
    onSurface = Color(0xFFEEF1F7),
    surfaceVariant = Color(0xFF1E2433),
    onSurfaceVariant = Color(0xFF99A3B8),
    outline = Color(0xFF2D3548),
    error = Color(0xFFFF6B7A),
    onError = Color(0xFF2B0007)
)

@Composable
fun HyperStatusLyricTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = HyperDarkColorScheme,
        content = content
    )
}
