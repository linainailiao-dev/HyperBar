package com.hyperlyric.status.statusgrid.model

import com.hyperlyric.status.notifgrid.model.NotifGridMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusIconGridConfigTest {

    @Test
    fun defaultsAndNullJsonFallbackAreSafeAndDisabledByDefault() {
        val defaults = StatusIconGridConfig()
        assertFalse(defaults.enabled)
        assertEquals(NotifGridMode.CLEAN_2X2, defaults.mode)
        assertEquals(8.5f, defaults.miniIconSizeDp, 0.001f)
        assertEquals(1.5f, defaults.cellGapDp, 0.001f)
        assertEquals(4.5f, defaults.groupGapDp, 0.001f)
        assertEquals(2, defaults.maxGroups)
        assertFalse(defaults.compactTwoIcons)
        assertTrue(defaults.avoidIsland)

        val fallback = StatusIconGridConfig.fromJsonObject(null)
        assertEquals(defaults, fallback)
    }

    @Test
    fun supportsAllSharedFourInOneModesIndependently() {
        for (mode in NotifGridMode.entries) {
            val cfg = StatusIconGridConfig(enabled = true, mode = mode, maxGroups = 3, avoidIsland = false)
            assertTrue(cfg.enabled)
            assertEquals(mode, cfg.mode)
            assertEquals(3, cfg.maxGroups)
            assertFalse(cfg.avoidIsland)
        }
    }
}
