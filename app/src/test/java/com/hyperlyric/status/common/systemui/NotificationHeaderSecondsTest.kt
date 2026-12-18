package com.hyperlyric.status.common.systemui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationHeaderSecondsTest {
    private val clock = StatusBarClockSecondsHook.Companion
    private val parent = "com.android.systemui.qs.MiuiNotificationHeaderView"

    @Test fun bothOrientationIdsRequireTheCorrectModeAndHeader() {
        assertTrue(clock.isNotificationClock(31, 31, 32, 0, parent))
        assertTrue(clock.isNotificationClock(32, 31, 32, 2, parent))
        assertFalse(clock.isNotificationClock(31, 31, 32, 2, parent))
        assertFalse(clock.isNotificationClock(32, 31, 32, 0, parent))
        assertFalse(clock.isNotificationClock(31, 31, 32, 0, "com.android.systemui.qs.MiuiControlCenterHeader"))
        assertFalse(clock.isNotificationClock(32, 31, 32, 2, null))
        assertFalse(clock.isNotificationClock(33, 31, 32, 0, parent))
        assertFalse(clock.isNotificationClock(0, 0, 0, 0, parent))
    }

    @Test fun portraitClockNeverAccumulatesSeconds() {
        var value = "9:59"
        repeat(60) { s ->
            val now = clock.formatWithSeconds(9, 59, s, true, false)
            value = clock.replaceHeaderTime(value, now)
            assertEquals(now, value)
        }
        assertEquals("10:00:00", clock.replaceHeaderTime(value, "10:00:00"))
    }

    @Test fun horizontalChineseDateAndNonBreakingSpacesArePreserved() {
        val suffix = "\u00a0\u00a012月17日 周四"
        val now = clock.formatWithSeconds(13, 5, 8, false, false)
        assertEquals("下午 1:05:08$suffix", clock.replaceHeaderTime("下午 1:05$suffix", now))
        assertEquals("下午 1:05:09$suffix", clock.replaceHeaderTime("下午 1:05:08$suffix", "1:05:09"))
    }

    @Test fun bothDateOrdersAndNativeMinuteRefreshWork() {
        assertEquals("8:07:06 AM, Thu, Dec 17", clock.replaceHeaderTime("8:07 AM, Thu, Dec 17", "8:07:06"))
        assertEquals("17. Dez., 8:07:06 AM", clock.replaceHeaderTime("17. Dez., 8:07 AM", "8:07:06"))
        val midnight = clock.formatWithSeconds(0, 0, 0, true, true)
        assertEquals("00:00:00 12月18日 周五", clock.replaceHeaderTime("00:00 12月18日 周五", midnight))
        assertEquals("10:30:01 ", clock.replaceHeaderTime("10:30 ", "10:30:01"))
    }

    @Test fun unrecognizedHeaderContentsStayNative() {
        for (text in listOf("", "周四 12月17日", "正在加载", "8:2", "123:45", "12:345", "8:20:30:40")) {
            assertEquals(text, clock.replaceHeaderTime(text, "12:34:56"))
        }
    }
}
