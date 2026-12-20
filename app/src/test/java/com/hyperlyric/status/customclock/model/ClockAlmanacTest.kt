package com.hyperlyric.status.customclock.model

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class ClockAlmanacTest {
    @Test fun allTwentyFourTermsAndTheInterveningDaysOfALeapYear() {
        val terms = mapOf(
            106 to "小寒", 120 to "大寒", 204 to "立春", 219 to "雨水",
            305 to "惊蛰", 320 to "春分", 404 to "清明", 419 to "谷雨",
            505 to "立夏", 520 to "小满", 605 to "芒种", 621 to "夏至",
            706 to "小暑", 722 to "大暑", 807 to "立秋", 822 to "处暑",
            907 to "白露", 922 to "秋分", 1008 to "寒露", 1023 to "霜降",
            1107 to "立冬", 1122 to "小雪", 1206 to "大雪", 1221 to "冬至"
        )
        for (day in 1..366) {
            val date = LocalDate.ofYearDay(2024, day)
            val expected = terms[date.monthValue * 100 + date.dayOfMonth].orEmpty()
            assertEquals(date.toString(), expected, ClockAlmanac.solarTerm(date))
        }
    }

    @Test fun chinaMidnightDeterminesSolsticeDates() {
        // The 2021 winter solstice was just before midnight in Beijing.
        assertEquals("冬至", ClockAlmanac.solarTerm(LocalDate.of(2021, 12, 21)))
        assertEquals("", ClockAlmanac.solarTerm(LocalDate.of(2021, 12, 22)))
        // In 2024 the June solstice fell on June 20 UTC and June 21 in China.
        assertEquals("距夏至还有1天", ClockAlmanac.nextTerm(LocalDate.of(2024, 6, 20)))
        assertEquals("夏至·0天", ClockAlmanac.nextTerm(LocalDate.of(2024, 6, 21)))
    }

    @Test fun countdownRollsAcrossYearAndKeepsToday() {
        val lastDay = LocalDate.of(2023, 12, 31)
        assertEquals("距小寒还有6天", ClockAlmanac.nextTerm(lastDay))
        assertEquals("", ClockAlmanac.festival(lastDay))
        assertEquals("距元旦还有1天", ClockAlmanac.nextFestival(lastDay))
        assertEquals("元旦", ClockAlmanac.festival(lastDay.plusDays(1)))
        assertEquals("元旦", ClockAlmanac.nextFestival(lastDay.plusDays(1)))
        assertEquals("距圣诞节还有1天", ClockAlmanac.nextFestival(LocalDate.of(2023, 12, 24)))
        assertEquals("劳动节", ClockAlmanac.festival(LocalDate.of(2024, 5, 1)))
    }

    @Test fun qingmingFestivalMovesWithTheSolarTerm() {
        for (date in listOf(LocalDate.of(2024, 4, 4), LocalDate.of(2026, 4, 5))) {
            assertEquals("清明", ClockAlmanac.solarTerm(date))
            assertEquals("清明节", ClockAlmanac.festival(date))
            assertEquals("距清明节还有1天", ClockAlmanac.nextFestival(date.minusDays(1)))
            assertEquals("", ClockAlmanac.festival(date.plusDays(1)))
        }
    }

    @Test fun correctedNewMoonKeepsEveFirstMonthAndLanternInSyncEvenWithoutIcu() {
        val spring = LocalDate.of(2027, 2, 6)
        assertEquals("距除夕还有1天", ClockAlmanac.nextFestival(spring.minusDays(2)))
        assertEquals("除夕", ClockAlmanac.festival(spring.minusDays(1)))
        assertEquals("春节", ClockAlmanac.festival(spring))
        assertEquals("正月初一", ClockAlmanac.lunar(spring))
        assertEquals("距元宵节还有13天", ClockAlmanac.nextFestival(spring.plusDays(1)))
        assertEquals("正月十五", ClockAlmanac.lunar(spring.plusDays(14)))
        assertEquals("元宵节", ClockAlmanac.nextFestival(spring.plusDays(14)))
    }

    @Test fun formatsLeapMonthsAndRejectsInvalidCalendarFields() {
        assertEquals("闰六月初一", ClockAlmanac.lunarName(6, 1, true))
        assertEquals("二月初十", ClockAlmanac.lunarName(2, 10, false))
        assertEquals("十月二十", ClockAlmanac.lunarName(10, 20, false))
        assertEquals("冬月廿九", ClockAlmanac.lunarName(11, 29, false))
        assertEquals("腊月三十", ClockAlmanac.lunarName(12, 30, false))
        assertEquals("", ClockAlmanac.lunarName(1, 0, false))
        assertEquals("", ClockAlmanac.lunarName(13, 1, false))
    }
}
