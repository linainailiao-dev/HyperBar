package com.hyperlyric.status.common.config

import com.hyperlyric.status.lyric.model.LyricConfig
import com.hyperlyric.status.notifgrid.model.NotifGridConfig
import com.hyperlyric.status.notifgrid.model.NotifGridMode
import com.hyperlyric.status.statusgrid.model.StatusIconGridConfig
import org.junit.Assert.assertEquals
import org.junit.Test

class AppConfigTest {
    @Test
    fun gridAndLyricsCanBeConfiguredIndependently() {
        // Lyrics disabled while 2x2 notification grid enabled -> fully independent state
        val cfg = AppConfig(
            lyric = LyricConfig(enabled = false, hideNotificationIcons = false),
            notifGrid = NotifGridConfig(
                enabled = true,
                mode = NotifGridMode.PILL_2X2,
                miniIconSizeDp = 9.5f,
                cellGapDp = 2.0f,
                groupGapDp = 6.0f,
                maxGroups = 3,
                compactTwoIcons = true
            )
        )
        assertEquals(false, cfg.lyric.enabled)
        assertEquals(false, cfg.lyric.hideNotificationIcons)
        assertEquals(true, cfg.notifGrid.enabled)
        assertEquals(NotifGridMode.PILL_2X2, cfg.notifGrid.mode)
        assertEquals(9.5f, cfg.notifGrid.miniIconSizeDp, 0.01f)
        assertEquals(3, cfg.notifGrid.maxGroups)
        assertEquals(true, cfg.notifGrid.compactTwoIcons)
    }

    @Test
    fun lyricFontWeightsUseExpectedDefaultsAndClampSafely() {
        val defaults = LyricConfig()
        assertEquals(700, defaults.mainFontWeight)
        assertEquals(400, defaults.subFontWeight)

        val custom = defaults.copy(mainFontWeight = 500, subFontWeight = 350)
        assertEquals(500, custom.mainFontWeight)
        assertEquals(350, custom.subFontWeight)

        assertEquals(900, LyricConfig.normalizeFontWeight(1200))
        assertEquals(300, LyricConfig.normalizeFontWeight(50))
        assertEquals(550, LyricConfig.normalizeFontWeight(550))
    }

    @Test
    fun statusIconGridRemainsIndependentFromNotifGridAndLyrics() {
        val cfg = AppConfig(
            lyric = LyricConfig(enabled = false),
            notifGrid = NotifGridConfig(enabled = false, mode = NotifGridMode.CLEAN_2X2),
            statusIconGrid = StatusIconGridConfig(
                enabled = true,
                mode = NotifGridMode.SMART_HYBRID,
                miniIconSizeDp = 9.0f,
                maxGroups = 2,
                avoidIsland = true
            )
        )
        assertEquals(false, cfg.lyric.enabled)
        assertEquals(false, cfg.notifGrid.enabled)
        assertEquals(true, cfg.statusIconGrid.enabled)
        assertEquals(NotifGridMode.SMART_HYBRID, cfg.statusIconGrid.mode)
        assertEquals(9.0f, cfg.statusIconGrid.miniIconSizeDp, 0.01f)
        assertEquals(true, cfg.statusIconGrid.avoidIsland)
    }

    @Test
    fun showClockSecondsDefaultsOffAndTogglesIndependently() {
        val defaults = AppConfig()
        assertEquals(false, defaults.showClockSeconds)
        val enabled = defaults.copy(showClockSeconds = true)
        assertEquals(true, enabled.showClockSeconds)
        assertEquals(defaults.lyric, enabled.lyric)
        assertEquals(defaults.combinedStatus, enabled.combinedStatus)
        assertEquals(defaults.statusBarOrder, enabled.statusBarOrder)
    }
}
