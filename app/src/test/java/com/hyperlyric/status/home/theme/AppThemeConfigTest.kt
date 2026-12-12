package com.hyperlyric.status.home.theme

import org.junit.Assert.assertEquals
import org.junit.Test

class AppThemeConfigTest {
    @Test
    fun appThemeConfig_defaultsToSystemDynamicColorAndParsesModes() {
        val defaultTheme = AppThemeConfig()
        assertEquals(AppThemeMode.SYSTEM, defaultTheme.themeMode)
        assertEquals(true, defaultTheme.dynamicColor)
        assertEquals(AppColorSeed.HYPER_BLUE, defaultTheme.colorSeed)

        assertEquals(AppThemeMode.LIGHT, AppThemeMode.fromId("light"))
        assertEquals(AppThemeMode.DARK, AppThemeMode.fromId("dark"))
        assertEquals(AppThemeMode.SYSTEM, AppThemeMode.fromId("invalid"))
        assertEquals(AppColorSeed.MINT_TEAL, AppColorSeed.fromId("mint_teal"))
    }
}
