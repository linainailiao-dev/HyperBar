package com.hyperlyric.status.customclock.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class CustomClockFormatterTest {

    private fun cal(year: Int, month: Int, day: Int, hour: Int, min: Int, sec: Int): Calendar =
        Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai")).apply {
            set(year, month - 1, day, hour, min, sec)
            set(Calendar.MILLISECOND, 0)
        }

    @Test
    fun formatsTimePatternsAndDetectsSeconds() {
        // 2026-12-19 is Saturday
        val c = cal(2026, 12, 19, 2, 5, 9)
        assertEquals("02:05", CustomClockFormatter.formatTime("HH:mm", c))
        assertEquals("2:05", CustomClockFormatter.formatTime("H:mm", c))
        assertEquals("02:05:09", CustomClockFormatter.formatTime("HH:mm:ss", c))
        assertEquals("02:05 am", CustomClockFormatter.formatTime("hh:mm a", c))
        assertEquals("02:05 AM", CustomClockFormatter.formatTime("hh:mm A", c))
        assertEquals("s 02", CustomClockFormatter.formatTime("'s' HH", c))
        assertFalse(CustomClockFormatter.hasSecondsToken("HH:mm"))
        assertFalse(CustomClockFormatter.hasSecondsToken("'s' HH:mm"))
        assertTrue(CustomClockFormatter.hasSecondsToken("HH:mm:ss"))
    }

    @Test
    fun formatsDateAndWeekdayLocales() {
        val c = cal(2026, 12, 19, 14, 30, 0)
        assertEquals("12/19", CustomClockFormatter.formatDate("MM/dd", c))
        assertEquals("12月19日", CustomClockFormatter.formatDate("M月d日", c))
        assertEquals("2026-12-19", CustomClockFormatter.formatDate("yyyy-MM-dd", c))

        assertEquals("周六", CustomClockFormatter.formatWeekday("EEE", WeekdayLocale.ZH, c))
        assertEquals("星期六", CustomClockFormatter.formatWeekday("EEEE", WeekdayLocale.ZH, c))
        assertEquals("六", CustomClockFormatter.formatWeekday("E", WeekdayLocale.ZH, c))
        assertEquals("Sat", CustomClockFormatter.formatWeekday("EEE", WeekdayLocale.EN, c))
        assertEquals("SAT", CustomClockFormatter.formatWeekday("EEE", WeekdayLocale.EN_UPPER, c))
    }

    @Test
    fun parsesShortLongAndArgbHexColors() {
        assertEquals(0xFFFF5B6E.toInt(), CustomClockFormatter.parseHexColor("#FF5B6E"))
        assertEquals(0xFFFF00AA.toInt(), CustomClockFormatter.parseHexColor("#F0A"))
        assertEquals(0x802F7BFF.toInt(), CustomClockFormatter.parseHexColor("#802F7BFF"))
        assertEquals(0xFF123456.toInt(), CustomClockFormatter.parseHexColor("xyz", 0xFF123456.toInt()))
    }
}
