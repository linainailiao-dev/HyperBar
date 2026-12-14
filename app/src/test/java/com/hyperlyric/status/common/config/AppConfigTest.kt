package com.hyperlyric.status.common.config

import com.hyperlyric.status.lyric.model.LyricConfig
import com.hyperlyric.status.notifgrid.model.NotifGridConfig
import com.hyperlyric.status.notifgrid.model.NotifGridMode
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
}
