package com.hyperlyric.status.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.hyperlyric.status.model.AppColorSeed
import com.hyperlyric.status.model.AppThemeConfig
import com.hyperlyric.status.model.AppThemeMode

private fun fallbackDarkScheme(seed: AppColorSeed): ColorScheme = when (seed) {
    AppColorSeed.HYPER_BLUE -> darkColorScheme(
        primary = Color(0xFFA8C7FA),
        onPrimary = Color(0xFF062E6F),
        primaryContainer = Color(0xFF1F3C73),
        onPrimaryContainer = Color(0xFFD3E3FD),
        secondary = Color(0xFFBEC6DC),
        onSecondary = Color(0xFF283041),
        secondaryContainer = Color(0xFF3E4759),
        onSecondaryContainer = Color(0xFFDAE2F9),
        tertiary = Color(0xFF7AD8A8),
        onTertiary = Color(0xFF003822),
        tertiaryContainer = Color(0xFF005234),
        onTertiaryContainer = Color(0xFF97F5C3),
        background = Color(0xFF111318),
        onBackground = Color(0xFFE2E2E9),
        surface = Color(0xFF111318),
        onSurface = Color(0xFFE2E2E9),
        surfaceVariant = Color(0xFF44474F),
        onSurfaceVariant = Color(0xFFC4C6D0),
        surfaceContainerLowest = Color(0xFF0C0E13),
        surfaceContainerLow = Color(0xFF191C20),
        surfaceContainer = Color(0xFF1D2024),
        surfaceContainerHigh = Color(0xFF282A2F),
        surfaceContainerHighest = Color(0xFF33353A),
        outline = Color(0xFF8E9099),
        outlineVariant = Color(0xFF44474F)
    )

    AppColorSeed.MINT_TEAL -> darkColorScheme(
        primary = Color(0xFF7AD8B0),
        onPrimary = Color(0xFF003826),
        primaryContainer = Color(0xFF005139),
        onPrimaryContainer = Color(0xFF96F5CB),
        secondary = Color(0xFFB3CCC0),
        onSecondary = Color(0xFF1F352C),
        secondaryContainer = Color(0xFF354B42),
        onSecondaryContainer = Color(0xFFCFE9DC),
        tertiary = Color(0xFFA5CCDF),
        onTertiary = Color(0xFF073543),
        tertiaryContainer = Color(0xFF244C5B),
        onTertiaryContainer = Color(0xFFC1E8FB),
        background = Color(0xFF0F1512),
        onBackground = Color(0xFFDFE4DF),
        surface = Color(0xFF0F1512),
        onSurface = Color(0xFFDFE4DF),
        surfaceContainerLow = Color(0xFF171D1A),
        surfaceContainer = Color(0xFF1B211E),
        surfaceContainerHigh = Color(0xFF252B28),
        surfaceContainerHighest = Color(0xFF303633),
        outline = Color(0xFF89938D),
        outlineVariant = Color(0xFF404944)
    )

    AppColorSeed.IRIS_VIOLET -> darkColorScheme(
        primary = Color(0xFFC9BEFF),
        onPrimary = Color(0xFF2F2072),
        primaryContainer = Color(0xFF46388A),
        onPrimaryContainer = Color(0xFFE5DEFF),
        secondary = Color(0xFFC9C3DC),
        onSecondary = Color(0xFF312E41),
        secondaryContainer = Color(0xFF474459),
        onSecondaryContainer = Color(0xFFE5DFF9),
        tertiary = Color(0xFFECB8CE),
        onTertiary = Color(0xFF482536),
        tertiaryContainer = Color(0xFF613B4D),
        onTertiaryContainer = Color(0xFFFFD8E7),
        background = Color(0xFF131218),
        onBackground = Color(0xFFE5E1E9),
        surface = Color(0xFF131218),
        onSurface = Color(0xFFE5E1E9),
        surfaceContainerLow = Color(0xFF1C1B21),
        surfaceContainer = Color(0xFF201F25),
        surfaceContainerHigh = Color(0xFF2A2930),
        surfaceContainerHighest = Color(0xFF35343B),
        outline = Color(0xFF938F99),
        outlineVariant = Color(0xFF47464F)
    )

    AppColorSeed.SUNSET_CORAL -> darkColorScheme(
        primary = Color(0xFFFFB597),
        onPrimary = Color(0xFF561F07),
        primaryContainer = Color(0xFF743419),
        onPrimaryContainer = Color(0xFFFFDBCD),
        secondary = Color(0xFFE7BDB0),
        onSecondary = Color(0xFF442A21),
        secondaryContainer = Color(0xFF5D4036),
        onSecondaryContainer = Color(0xFFFFDBCD),
        tertiary = Color(0xFFD6C68E),
        onTertiary = Color(0xFF393005),
        tertiaryContainer = Color(0xFF51461A),
        onTertiaryContainer = Color(0xFFF3E2A8),
        background = Color(0xFF181210),
        onBackground = Color(0xFFEDE0DC),
        surface = Color(0xFF181210),
        onSurface = Color(0xFFEDE0DC),
        surfaceContainerLow = Color(0xFF211A18),
        surfaceContainer = Color(0xFF251E1C),
        surfaceContainerHigh = Color(0xFF302826),
        surfaceContainerHighest = Color(0xFF3B3330),
        outline = Color(0xFFA08C86),
        outlineVariant = Color(0xFF53433E)
    )
}

private fun fallbackLightScheme(seed: AppColorSeed): ColorScheme = when (seed) {
    AppColorSeed.HYPER_BLUE -> lightColorScheme(
        primary = Color(0xFF2A5DB0),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFD7E2FF),
        onPrimaryContainer = Color(0xFF001B3F),
        secondary = Color(0xFF565E71),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFDAE2F9),
        onSecondaryContainer = Color(0xFF131C2B),
        tertiary = Color(0xFF006C47),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFF8EF7C3),
        onTertiaryContainer = Color(0xFF002113),
        background = Color(0xFFF9F9FF),
        onBackground = Color(0xFF191C20),
        surface = Color(0xFFF9F9FF),
        onSurface = Color(0xFF191C20),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF3F3FA),
        surfaceContainer = Color(0xFFEDEDF4),
        surfaceContainerHigh = Color(0xFFE7E8EE),
        surfaceContainerHighest = Color(0xFFE2E2E9),
        outline = Color(0xFF74777F),
        outlineVariant = Color(0xFFC4C6D0)
    )

    AppColorSeed.MINT_TEAL -> lightColorScheme(
        primary = Color(0xFF0A6B4D),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFF9DF5CE),
        onPrimaryContainer = Color(0xFF002116),
        secondary = Color(0xFF4C6358),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFCFE9DA),
        onSecondaryContainer = Color(0xFF092017),
        tertiary = Color(0xFF3E6373),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFC2E8FB),
        onTertiaryContainer = Color(0xFF001F29),
        background = Color(0xFFF5FBF6),
        onBackground = Color(0xFF171D1A),
        surface = Color(0xFFF5FBF6),
        onSurface = Color(0xFF171D1A),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFEFF5F0),
        surfaceContainer = Color(0xFFE9EFEB),
        surfaceContainerHigh = Color(0xFFE3EAE5),
        surfaceContainerHighest = Color(0xFFDFE4DF),
        outline = Color(0xFF707973),
        outlineVariant = Color(0xFFBFC9C2)
    )

    AppColorSeed.IRIS_VIOLET -> lightColorScheme(
        primary = Color(0xFF5D4FA4),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFE5DEFF),
        onPrimaryContainer = Color(0xFF1A075C),
        secondary = Color(0xFF5F5B71),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFE5DFF9),
        onSecondaryContainer = Color(0xFF1C192B),
        tertiary = Color(0xFF7B5266),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFFFD8E7),
        onTertiaryContainer = Color(0xFF301121),
        background = Color(0xFFFCF8FF),
        onBackground = Color(0xFF1C1B21),
        surface = Color(0xFFFCF8FF),
        onSurface = Color(0xFF1C1B21),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF6F2FA),
        surfaceContainer = Color(0xFFF0ECF4),
        surfaceContainerHigh = Color(0xFFEAE6EE),
        surfaceContainerHighest = Color(0xFFE5E1E9),
        outline = Color(0xFF787680),
        outlineVariant = Color(0xFFC8C5D0)
    )

    AppColorSeed.SUNSET_CORAL -> lightColorScheme(
        primary = Color(0xFF94492B),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFFFDBCD),
        onPrimaryContainer = Color(0xFF380D00),
        secondary = Color(0xFF77574B),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFFFDBCD),
        onSecondaryContainer = Color(0xFF2C160C),
        tertiary = Color(0xFF6A5E2F),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFF3E2A8),
        onTertiaryContainer = Color(0xFF221B00),
        background = Color(0xFFFFF8F6),
        onBackground = Color(0xFF221A17),
        surface = Color(0xFFFFF8F6),
        onSurface = Color(0xFF221A17),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFFFF1EC),
        surfaceContainer = Color(0xFFF9EAE5),
        surfaceContainerHigh = Color(0xFFF3E5E0),
        surfaceContainerHighest = Color(0xFFEDE0DC),
        outline = Color(0xFF85736D),
        outlineVariant = Color(0xFFD8C2BA)
    )
}

@Composable
fun resolveIsDarkTheme(themeConfig: AppThemeConfig): Boolean = when (themeConfig.themeMode) {
    AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    AppThemeMode.LIGHT -> false
    AppThemeMode.DARK -> true
}

@Composable
fun HyperBarTheme(
    themeConfig: AppThemeConfig = AppThemeConfig(),
    content: @Composable () -> Unit
) {
    val darkTheme = resolveIsDarkTheme(themeConfig)
    val context = LocalContext.current

    val colorScheme = when {
        themeConfig.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> fallbackDarkScheme(themeConfig.colorSeed)
        else -> fallbackLightScheme(themeConfig.colorSeed)
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}
