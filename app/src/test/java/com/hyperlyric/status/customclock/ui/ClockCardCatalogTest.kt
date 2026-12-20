package com.hyperlyric.status.customclock.ui

import com.hyperlyric.status.customclock.model.ClockNodeType
import com.hyperlyric.status.customclock.model.ClockNodeType.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClockCardCatalogTest {
    private fun cards(tab: ClockCardTab, query: String = "") = clockCards(tab, query).flatMap { it.types }

    @Test fun eachAddableNodeOccursExactlyOnceAndOutputIsNotOffered() {
        val all = ClockCardTab.entries.flatMap { cards(it) }
        assertEquals(ClockNodeType.entries.filterNot { it == OUTPUT }.toSet(), all.toSet())
        assertEquals(all.size, all.distinct().size)
        assertEquals(listOf(8, 12, 4, 3), ClockCardTab.entries.map { cards(it).size })
    }

    @Test fun monitoringTabContainsEveryMetricAndBothCharts() {
        val metrics = ClockNodeType.entries.filter { it.metric != null }
        assertEquals((metrics + listOf(PROGRESS, SPARKLINE)).toSet(), cards(ClockCardTab.MONITOR).toSet())
        assertEquals(listOf(TIME, DATE, WEEKDAY, COUNTDOWN, LUNAR, SOLAR_TERM, FESTIVAL, TEXT), cards(ClockCardTab.BASIC))
    }

    @Test fun globalSearchIgnoresCaseAndSpacesAndClearingRestoresTab() {
        val tab = ClockCardTab.EFFECT
        assertEquals(listOf(CPU_TEMP, CPU_USAGE, CPU_FREQ), cards(tab, " cPu "))
        assertEquals(listOf(GPU_USAGE), cards(tab, "gpu占用"))
        assertEquals(listOf(CPU_TEMP, BATTERY_TEMP), cards(tab, "温度"))
        assertEquals(cards(tab), cards(tab, "  "))
        assertTrue(clockCards(tab, "状态栏输出").isEmpty())
    }

    @Test fun categoryAndAlternateNodeNamesAreSearchable() {
        val tab = ClockCardTab.BASIC
        assertEquals(listOf(CHAR_TINT), cards(tab, "字符染色"))
        assertEquals(listOf(CHAR_TINT), cards(tab, "冒号"))
        assertEquals(listOf(SYSTEM_COLOR), cards(tab, "跟随系统"))
        assertEquals(listOf(SYSTEM_COLOR, CHARGE_COLOR), cards(tab, "动态颜色"))
        assertEquals(cards(ClockCardTab.MONITOR), cards(tab, "监测"))
    }
}
