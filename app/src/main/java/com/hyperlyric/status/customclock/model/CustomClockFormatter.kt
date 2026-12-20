package com.hyperlyric.status.customclock.model

import java.time.Instant
import java.util.Calendar
import java.util.TimeZone

/** Pure Kotlin date/time/weekday formatter shared by the Compose preview and SystemUI renderer. */
object CustomClockFormatter {
    private val weekZhFull = arrayOf("星期日", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六")
    private val weekZhShort = arrayOf("周日", "周一", "周二", "周三", "周四", "周五", "周六")
    private val weekZhOne = arrayOf("日", "一", "二", "三", "四", "五", "六")
    private val weekEnFull = arrayOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")
    private val weekEnShort = arrayOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
    private val weekEnOne = arrayOf("S", "M", "T", "W", "T", "F", "S")

    private val timeTokenRegex = Regex("'([^']*)'|HH|H|hh|h|mm|m|ss|s|a|A")
    private val dateTokenRegex = Regex("'([^']*)'|yyyy|yy|MM|M|dd|d")
    private val weekTokenRegex = Regex("'([^']*)'|EEEE|EEE|E")
    private val quotedLiteral = Regex("'([^']*)'")

    fun hasSecondsToken(format: String): Boolean {
        val stripped = format.replace(quotedLiteral, "")
        return stripped.contains('s')
    }

    // All time tokens expand to non-blank text. Literal quotes themselves are stripped.
    // Countdown and metric layers always provide a fallback, even before the first sample.
    internal fun hasDisplayContent(layer: CompiledClockLayer): Boolean = when (layer.type) {
        ClockNodeType.TEXT -> layer.text.isNotBlank()
        ClockNodeType.TIME, ClockNodeType.DATE, ClockNodeType.WEEKDAY ->
            quotedLiteral.replace(layer.format) { it.groupValues[1] }.isNotBlank()
        ClockNodeType.COUNTDOWN, ClockNodeType.LUNAR, ClockNodeType.SOLAR_TERM,
        ClockNodeType.FESTIVAL, ClockNodeType.PROGRESS, ClockNodeType.SPARKLINE -> true
        else -> layer.type.metric != null
    }

    fun formatLayer(
        layer: CompiledClockLayer,
        epochMs: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): String {
        val cal = Calendar.getInstance(timeZone).apply { timeInMillis = epochMs }
        return formatLayer(layer, cal)
    }

    fun formatLayer(
        layer: CompiledClockLayer, cal: Calendar, readings: ClockReadings = ClockReadings.EMPTY
    ): String = when (layer.type) {
        ClockNodeType.TEXT -> layer.text
        ClockNodeType.TIME -> formatTime(layer.format, cal)
        ClockNodeType.DATE -> formatDate(layer.format, cal)
        ClockNodeType.WEEKDAY -> formatWeekday(layer.format, layer.locale, cal)
        ClockNodeType.COUNTDOWN -> layer.countdown.display(cal.localDate())
        ClockNodeType.LUNAR -> ClockAlmanac.lunar(cal.localDate())
        ClockNodeType.SOLAR_TERM -> if (layer.format == "today") ClockAlmanac.solarTerm(cal.localDate())
            else ClockAlmanac.nextTerm(cal.localDate())
        ClockNodeType.FESTIVAL -> if (layer.format == "today") ClockAlmanac.festival(cal.localDate())
            else ClockAlmanac.nextFestival(cal.localDate())
        else -> layer.type.metric?.let { it.format(readings[it], layer.format) }.orEmpty()
    }

    private fun Calendar.localDate() = Instant.ofEpochMilli(timeInMillis).atZone(timeZone.toZoneId()).toLocalDate()

    fun formatTime(format: String, cal: Calendar): String {
        val h24 = cal.get(Calendar.HOUR_OF_DAY)
        val h12 = (h24 % 12).let { if (it == 0) 12 else it }
        val min = cal.get(Calendar.MINUTE)
        val sec = cal.get(Calendar.SECOND)
        val ampm = if (h24 < 12) "AM" else "PM"
        return timeTokenRegex.replace(format) { m ->
            val lit = m.groups[1]?.value
            if (lit != null) return@replace lit
            when (m.value) {
                "HH" -> pad2(h24)
                "H" -> h24.toString()
                "hh" -> pad2(h12)
                "h" -> h12.toString()
                "mm" -> pad2(min)
                "m" -> min.toString()
                "ss" -> pad2(sec)
                "s" -> sec.toString()
                "a" -> ampm.lowercase()
                "A" -> ampm
                else -> m.value
            }
        }
    }

    fun formatDate(format: String, cal: Calendar): String {
        val year = cal.get(Calendar.YEAR)
        val month = cal.get(Calendar.MONTH) + 1
        val day = cal.get(Calendar.DAY_OF_MONTH)
        return dateTokenRegex.replace(format) { m ->
            val lit = m.groups[1]?.value
            if (lit != null) return@replace lit
            when (m.value) {
                "yyyy" -> year.toString()
                "yy" -> pad2(year % 100)
                "MM" -> pad2(month)
                "M" -> month.toString()
                "dd" -> pad2(day)
                "d" -> day.toString()
                else -> m.value
            }
        }
    }

    fun formatWeekday(format: String, locale: WeekdayLocale, cal: Calendar): String {
        val dow = (cal.get(Calendar.DAY_OF_WEEK) - Calendar.SUNDAY).coerceIn(0, 6)
        return weekTokenRegex.replace(format) { m ->
            val lit = m.groups[1]?.value
            if (lit != null) return@replace lit
            when (locale) {
                WeekdayLocale.ZH -> when (m.value) {
                    "EEEE" -> weekZhFull[dow]
                    "EEE" -> weekZhShort[dow]
                    "E" -> weekZhOne[dow]
                    else -> m.value
                }
                WeekdayLocale.EN -> when (m.value) {
                    "EEEE" -> weekEnFull[dow]
                    "EEE" -> weekEnShort[dow]
                    "E" -> weekEnOne[dow]
                    else -> m.value
                }
                WeekdayLocale.EN_UPPER -> when (m.value) {
                    "EEEE" -> weekEnFull[dow].uppercase()
                    "EEE" -> weekEnShort[dow].uppercase()
                    "E" -> weekEnOne[dow].uppercase()
                    else -> m.value
                }
            }
        }
    }

    /** Parses `#RGB`, `#RRGGBB`, or `#AARRGGBB` without relying on `android.graphics.Color`. */
    fun parseHexColor(raw: String?, fallback: Int = 0xFFFFFFFF.toInt()): Int {
        if (raw.isNullOrBlank()) return fallback
        val s = raw.trim().removePrefix("#")
        return try {
            when (s.length) {
                3 -> {
                    val r = s[0].toString().repeat(2).toInt(16)
                    val g = s[1].toString().repeat(2).toInt(16)
                    val b = s[2].toString().repeat(2).toInt(16)
                    (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
                6 -> (0xFF shl 24) or s.toInt(16)
                8 -> s.toLong(16).toInt()
                else -> fallback
            }
        } catch (_: NumberFormatException) {
            fallback
        }
    }

    private fun pad2(v: Int): String = if (v < 10) "0$v" else v.toString()
}
