package com.hyperlyric.status.customclock.model

import android.icu.util.Calendar as IcuCalendar
import android.icu.util.ChineseCalendar
import android.icu.util.TimeZone as IcuTimeZone
import org.json.JSONObject
import java.time.LocalDate
import java.time.MonthDay

enum class ClockFestival(
    val key: String, val label: String, val month: Int, val day: Int, val lunar: Boolean = false
) {
    SPRING("spring", "春节", 1, 1, true),
    LANTERN("lantern", "元宵节", 1, 15, true),
    DRAGON_BOAT("dragonBoat", "端午节", 5, 5, true),
    QIXI("qixi", "七夕", 7, 7, true),
    MID_AUTUMN("midAutumn", "中秋节", 8, 15, true),
    NEW_YEAR("newYear", "元旦", 1, 1),
    LABOUR("labour", "劳动节", 5, 1),
    NATIONAL("national", "国庆节", 10, 1),
    CHRISTMAS("christmas", "圣诞节", 12, 25),
    CUSTOM("custom", "自定义", 1, 1)
}

enum class CountdownStyle(val key: String, val label: String) {
    FULL("full", "完整"), SHORT("short", "精简"), DAYS("days", "只看天数")
}

/** Only civil dates are persisted. Local midnight, not a 24-hour interval, changes the count. */
data class ClockCountdown(
    val festival: ClockFestival = ClockFestival.SPRING,
    val customName: String = "纪念日",
    val customDate: LocalDate? = null,
    val yearly: Boolean = true,
    val style: CountdownStyle = CountdownStyle.FULL
) {
    val title: String get() = if (festival == ClockFestival.CUSTOM) customName.trim().ifEmpty { "纪念日" } else festival.label

    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("festival", festival.key)
        put("name", customName)
        customDate?.let { put("date", it.toString()) }
        put("yearly", yearly)
        put("style", style.key)
    }

    internal fun targetDate(
        today: LocalDate,
        lunarDate: (ClockFestival, Int) -> LocalDate? = ::resolveLunarDate
    ): LocalDate? {
        if (festival.lunar) {
            val date = lunarDate(festival, today.year) ?: return null
            return if (date < today) lunarDate(festival, today.year + 1) else date
        }
        val anniversary = if (festival == ClockFestival.CUSTOM) {
            val date = customDate ?: return null
            if (!yearly) return date
            MonthDay.from(date)
        } else MonthDay.of(festival.month, festival.day)
        // Feb 29 recurs on the next leap day, not on Feb 28.
        var year = today.year
        while (!anniversary.isValidYear(year) || anniversary.atYear(year) < today) year++
        return anniversary.atYear(year)
    }

    // Measurement and drawing share this entry, even when a different layer shows seconds.
    @Volatile private var cached: Pair<LocalDate, String>? = null

    fun display(today: LocalDate): String {
        cached?.let { if (it.first == today) return it.second }
        val target = targetDate(today)
        val result = if (target == null) "日期待定" else renderDays(target.toEpochDay() - today.toEpochDay())
        cached = today to result
        return result
    }

    internal fun renderDays(days: Long): String = when {
        days == 0L -> when (style) {
            CountdownStyle.FULL -> "今天是$title"
            CountdownStyle.SHORT -> "$title·今天"
            CountdownStyle.DAYS -> "今天"
        }
        days < 0L -> if (style == CountdownStyle.DAYS) "已过${-days}天" else "${title}已过${-days}天"
        else -> when (style) {
            CountdownStyle.FULL -> "距${title}还有${days}天"
            CountdownStyle.SHORT -> "$title·${days}天"
            CountdownStyle.DAYS -> "${days}天"
        }
    }

    companion object {
        val DEFAULT = ClockCountdown()

        fun fromJsonObject(obj: JSONObject?): ClockCountdown {
            if (obj == null) return DEFAULT
            val rawDate = obj.optString("date")
            val date = runCatching { LocalDate.parse(rawDate) }.getOrNull()?.takeIf { it.year in 1900..2100 }
            return ClockCountdown(
                festival = ClockFestival.entries.firstOrNull { it.key == obj.optString("festival") } ?: ClockFestival.SPRING,
                customName = obj.optString("name", "纪念日").take(12),
                customDate = date,
                yearly = obj.optBoolean("yearly", true),
                style = CountdownStyle.entries.firstOrNull { it.key == obj.optString("style") } ?: CountdownStyle.FULL
            )
        }
    }
}

private fun resolveLunarDate(festival: ClockFestival, year: Int): LocalDate? {
    // The 2027 first lunar month begins Feb 6 at ~23:56 China time. Some ICU
    // versions round the conjunction past midnight, shifting both festivals a day.
    if (year == 2027 && festival.month == 1) {
        return LocalDate.of(2027, 2, 6).plusDays(festival.day - 1L)
    }
    return icuLunarDate(festival, year)
}

/** The middle of a Gregorian year always lies in the corresponding Chinese year. */
private fun icuLunarDate(festival: ClockFestival, year: Int): LocalDate? = runCatching {
    val epochJulianDay = 2_440_588
    val cal = ChineseCalendar(IcuTimeZone.getTimeZone("Asia/Shanghai"))
    cal.clear()
    cal.set(IcuCalendar.JULIAN_DAY, epochJulianDay + LocalDate.of(year, 7, 1).toEpochDay().toInt())
    val chineseYear = cal.get(IcuCalendar.EXTENDED_YEAR)
    cal.clear()
    cal.set(IcuCalendar.EXTENDED_YEAR, chineseYear)
    cal.set(IcuCalendar.MONTH, festival.month - 1)
    cal.set(IcuCalendar.IS_LEAP_MONTH, 0)
    cal.set(IcuCalendar.DAY_OF_MONTH, festival.day)
    cal.set(IcuCalendar.HOUR_OF_DAY, 12)
    val date = LocalDate.ofEpochDay(cal.get(IcuCalendar.JULIAN_DAY).toLong() - epochJulianDay)
    date.takeIf { it.year == year && cal.get(IcuCalendar.IS_LEAP_MONTH) == 0 &&
        cal.get(IcuCalendar.MONTH) == festival.month - 1 && cal.get(IcuCalendar.DAY_OF_MONTH) == festival.day }
}.getOrNull()
