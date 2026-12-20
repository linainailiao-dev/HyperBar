package com.hyperlyric.status.customclock.model

import android.icu.util.Calendar as IcuCalendar
import android.icu.util.ChineseCalendar
import android.icu.util.TimeZone as IcuTimeZone
import java.time.LocalDate
import java.util.TreeMap

/** Shares results between clock measurement, drawing and previews, even when seconds tick. */
internal object ClockAlmanac {
    private val termNames = arrayOf(
        "小寒", "大寒", "立春", "雨水", "惊蛰", "春分", "清明", "谷雨",
        "立夏", "小满", "芒种", "夏至", "小暑", "大暑", "立秋", "处暑",
        "白露", "秋分", "寒露", "霜降", "立冬", "小雪", "大雪", "冬至"
    )
    private val months = arrayOf("正", "二", "三", "四", "五", "六", "七", "八", "九", "十", "冬", "腊")
    private val days = Recent(::Day)
    private val years = Recent(::Year)

    fun lunar(date: LocalDate): String = days[date].lunar
    fun solarTerm(date: LocalDate): String = days[date].term.today
    fun nextTerm(date: LocalDate): String = days[date].term.next
    fun festival(date: LocalDate): String = days[date].festival.today
    fun nextFestival(date: LocalDate): String = days[date].festival.next

    // Only construct cheap lazy holders under the cache lock. ICU and astronomy run on demand.
    private class Recent<K, V : Any>(private val create: (K) -> V) {
        private val cache = LinkedHashMap<K, V>(4, 0.75f, true)

        @Synchronized operator fun get(key: K): V = cache.getOrPut(key) {
            if (cache.size >= 4) cache.remove(cache.keys.first())
            create(key)
        }
    }

    private class Day(date: LocalDate) {
        val lunar by lazy { lunarText(date) }
        val term by lazy { upcomingTerm(date) }
        val festival by lazy { upcomingFestival(date) }
    }

    private class Year(private val year: Int) {
        private val terms = arrayOfNulls<LocalDate>(termNames.size)

        @Synchronized fun term(index: Int): LocalDate = terms[index]
            ?: ClockSolarTerms.date(year, index).also { terms[index] = it }

        // Reuse the countdown resolver, including leap-month exclusion and its 2027 correction.
        val festivals by lazy {
            val dates = TreeMap<LocalDate, String>()
            fun add(date: LocalDate, name: String) {
                dates[date] = dates[date]?.let { "$it·$name" } ?: name
            }
            val start = LocalDate.of(year, 1, 1)
            for (event in ClockFestival.entries) {
                if (event == ClockFestival.CUSTOM) continue
                val date = ClockCountdown(event).targetDate(start) ?: continue
                add(date, event.label)
                if (event == ClockFestival.SPRING) add(date.minusDays(1), "除夕")
            }
            add(term(6), "清明节")
            // 元旦 is always next after the last festival. Avoid loading another lunar year.
            add(start.plusYears(1), ClockFestival.NEW_YEAR.label)
            dates
        }
    }

    private data class Display(val today: String = "", val next: String = "")

    private fun upcomingTerm(date: LocalDate): Display {
        if (date.year !in 1..9999) return Display()
        val first = (date.monthValue - 1) * 2
        // At most the two terms of this month and the first of next month are relevant.
        for (i in first..first + 2) {
            val index = i % termNames.size
            val target = years[date.year + i / termNames.size].term(index)
            if (target < date) continue
            val name = termNames[index]
            return if (date == target) Display(name, "$name·0天") else countdown(date, target, name)
        }
        return Display()
    }

    private fun upcomingFestival(date: LocalDate): Display {
        if (date.year !in 1..9999) return Display()
        val entry = years[date.year].festivals.ceilingEntry(date) ?: return Display()
        return if (date == entry.key) Display(entry.value, entry.value)
        else countdown(date, entry.key, entry.value)
    }

    private fun countdown(date: LocalDate, target: LocalDate, name: String) =
        Display(next = "距${name}还有${target.toEpochDay() - date.toEpochDay()}天")

    private fun lunarText(date: LocalDate): String {
        // Some ICU versions move the 2027 new moon past midnight. 正月 lasts 30 civil days.
        if (date.year == 2027) {
            val spring = ClockCountdown(ClockFestival.SPRING).targetDate(LocalDate.of(2027, 1, 1))
            if (spring != null) {
                val day = (date.toEpochDay() - spring.toEpochDay()).toInt() + 1
                if (day in 1..30) return lunarName(1, day, false)
            }
        }
        return runCatching {
            val cal = ChineseCalendar(IcuTimeZone.getTimeZone("Asia/Shanghai"))
            cal.clear()
            cal.set(IcuCalendar.JULIAN_DAY, Math.toIntExact(date.toEpochDay() + 2_440_588L))
            cal.set(IcuCalendar.HOUR_OF_DAY, 12)
            lunarName(
                cal.get(IcuCalendar.MONTH) + 1, cal.get(IcuCalendar.DAY_OF_MONTH),
                cal.get(IcuCalendar.IS_LEAP_MONTH) == 1
            )
        }.getOrDefault("")
    }

    internal fun lunarName(month: Int, day: Int, leap: Boolean): String {
        if (month !in 1..12 || day !in 1..30) return ""
        val digit = "一二三四五六七八九十"[(day - 1) % 10]
        val dayName = when (day) {
            in 1..10 -> "初$digit"
            in 11..19 -> "十$digit"
            20 -> "二十"
            in 21..29 -> "廿$digit"
            else -> "三十"
        }
        return (if (leap) "闰" else "") + months[month - 1] + "月" + dayName
    }
}
