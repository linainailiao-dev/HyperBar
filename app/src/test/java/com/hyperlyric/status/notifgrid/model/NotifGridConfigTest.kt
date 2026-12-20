package com.hyperlyric.status.notifgrid.model

import com.hyperlyric.status.common.model.NotifGridMode

import org.junit.Assert.assertEquals
import org.junit.Test

class NotifGridConfigTest {
    @Test
    fun notifGridConfig_modesAndDefaultsRemainIndependentFromLyrics() {
        assertEquals(NotifGridMode.CLEAN_2X2, NotifGridMode.fromId("clean_2x2"))
        assertEquals(NotifGridMode.PILL_2X2, NotifGridMode.fromId("pill_2x2"))
        assertEquals(NotifGridMode.SMART_HYBRID, NotifGridMode.fromId("smart_hybrid"))
        assertEquals(NotifGridMode.SINGLE_BADGE, NotifGridMode.fromId("single_badge"))
        assertEquals(NotifGridMode.CLEAN_2X2, NotifGridMode.fromId("unknown"))

        // Null JSON fallback must safely default to disabled notifGrid
        val fallback = NotifGridConfig.fromJsonObject(null)
        assertEquals(false, fallback.enabled)
        assertEquals(NotifGridMode.CLEAN_2X2, fallback.mode)
    }
}
