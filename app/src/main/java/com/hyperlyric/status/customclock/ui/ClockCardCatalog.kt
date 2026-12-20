package com.hyperlyric.status.customclock.ui

import com.hyperlyric.status.customclock.model.ClockNodeType
import com.hyperlyric.status.customclock.model.ClockNodeType.*

// Palette groups are independent of port categories: metrics still produce normal layers.
internal enum class ClockCardTab(val title: String) {
    BASIC("基础"), MONITOR("监测"), COLOR("颜色"), EFFECT("修饰")
}

internal data class ClockCardSection(val title: String, val types: List<ClockNodeType>)

private val cardSections = mapOf(
    ClockCardTab.BASIC to listOf(
        ClockCardSection("时间与日期", listOf(TIME, DATE, WEEKDAY, COUNTDOWN)),
        ClockCardSection("农历与节日", listOf(LUNAR, SOLAR_TERM, FESTIVAL)),
        ClockCardSection("自定义内容", listOf(TEXT))
    ),
    ClockCardTab.MONITOR to listOf(
        ClockCardSection("温度监测", listOf(CPU_TEMP, BATTERY_TEMP)),
        ClockCardSection("电池与内存", listOf(POWER, MEMORY_AVAILABLE, MEMORY_USAGE)),
        ClockCardSection("性能监测", listOf(CPU_USAGE, GPU_USAGE, CPU_FREQ, GPU_FREQ, REFRESH_RATE)),
        ClockCardSection("图表", listOf(PROGRESS, SPARKLINE))
    ),
    ClockCardTab.COLOR to listOf(
        ClockCardSection("基础颜色", listOf(COLOR, GRADIENT)),
        ClockCardSection("动态颜色", listOf(SYSTEM_COLOR, CHARGE_COLOR))
    ),
    ClockCardTab.EFFECT to listOf(
        ClockCardSection("文字修饰", listOf(FIRST_CHAR, CHAR_TINT)),
        ClockCardSection("背景装饰", listOf(PILL))
    )
)

internal val ClockNodeType.cardTitle: String get() = when (this) {
    SYSTEM_COLOR -> "系统跟色"
    CHAR_TINT -> "字符染色"
    else -> title
}

private fun String.searchKey() = filterNot { it.isWhitespace() }.lowercase()

internal fun clockCards(tab: ClockCardTab, query: String): List<ClockCardSection> {
    val term = query.searchKey()
    if (term.isEmpty()) return cardSections.getValue(tab)
    return cardSections.flatMap { (category, sections) ->
        sections.mapNotNull { section ->
            val matches = section.types.filter { type ->
                listOf(type.cardTitle, type.title, type.key, section.title, category.title).any {
                    term in it.searchKey()
                }
            }
            if (matches.isEmpty()) null else section.copy(types = matches)
        }
    }
}
