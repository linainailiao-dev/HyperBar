package com.hyperlyric.status.customclock.model

import java.time.Instant
import java.time.LocalDate
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClockCountdownTest {
    private val newYear = ClockCountdown(ClockFestival.NEW_YEAR)
    private val custom = ClockCountdown(ClockFestival.CUSTOM, "生日", LocalDate.of(2028, 2, 29))

    @Test fun newYearCountsByLocalDateAndKeepsToday() {
        assertEquals("距元旦还有1天", newYear.display(LocalDate.of(2026, 12, 31)))
        assertEquals("今天是元旦", newYear.display(LocalDate.of(2027, 1, 1)))
        assertEquals("距元旦还有364天", newYear.display(LocalDate.of(2027, 1, 2)))
        assertEquals("元旦·13天", newYear.copy(style = CountdownStyle.SHORT).display(LocalDate.of(2026, 12, 19)))
    }

    @Test fun leapDayRepeatsOnlyInLeapYears() {
        assertEquals(LocalDate.of(2028, 2, 29), custom.targetDate(LocalDate.of(2027, 2, 28)))
        assertEquals("今天是生日", custom.display(LocalDate.of(2028, 2, 29)))
        assertEquals(LocalDate.of(2032, 2, 29), custom.targetDate(LocalDate.of(2028, 3, 1)))
        assertEquals(LocalDate.of(2104, 2, 29), custom.targetDate(LocalDate.of(2099, 12, 31)))
    }

    @Test fun onceOnlySupportsPastDatesAndMissingDate() {
        val once = custom.copy(yearly = false)
        assertEquals("生日已过1天", once.display(LocalDate.of(2028, 3, 1)))
        assertEquals("2天", once.copy(style = CountdownStyle.DAYS).display(LocalDate.of(2028, 2, 27)))
        assertEquals("日期待定", once.copy(customDate = null).display(LocalDate.of(2028, 2, 28)))
    }

    @Test fun nearMidnightNewMoonKeepsSpringAndLanternOnTheirCivilDates() {
        val spring = ClockCountdown(ClockFestival.SPRING)
        val lantern = ClockCountdown(ClockFestival.LANTERN)
        assertEquals("距春节还有1天", spring.display(LocalDate.of(2027, 2, 5)))
        assertEquals("今天是春节", spring.display(LocalDate.of(2027, 2, 6)))
        assertEquals("距元宵节还有14天", lantern.display(LocalDate.of(2027, 2, 6)))
        assertEquals("今天是元宵节", lantern.display(LocalDate.of(2027, 2, 20)))
    }

    @Test fun lunarRolloverUsesNextLunarFestivalInsteadOfAdding365Days() {
        val lookup = mapOf(2026 to LocalDate.of(2026, 2, 17), 2027 to LocalDate.of(2027, 2, 6))
        val festival = ClockCountdown(ClockFestival.SPRING)
        fun next(day: LocalDate) = festival.targetDate(day) { event, year ->
            assertEquals(ClockFestival.SPRING, event)
            lookup[year]
        }
        assertEquals(lookup[2026], next(LocalDate.of(2026, 2, 17)))
        assertEquals(lookup[2027], next(LocalDate.of(2026, 2, 18)))
        assertNull(next(LocalDate.of(2027, 2, 7)))
    }

    @Test fun sameInstantRespectsLocalMidnightAndDstSwitch() {
        val preset = CustomClockPresets.byId("spring-countdown")
        val layer = CustomClockCompiler.compile(preset.graph).layers.single { it.type == ClockNodeType.COUNTDOWN }
        val instant = Instant.parse("2026-12-31T16:00:00Z").toEpochMilli()
        val solar = layer.copy(countdown = newYear)
        assertEquals("距元旦还有1天", CustomClockFormatter.formatLayer(solar, instant, TimeZone.getTimeZone("UTC")))
        assertEquals("今天是元旦", CustomClockFormatter.formatLayer(solar, instant, TimeZone.getTimeZone("Asia/Shanghai")))
        val day = layer.copy(countdown = custom.copy(customDate = LocalDate.of(2026, 3, 9)))
        val before = Instant.parse("2026-03-08T05:30:00Z").toEpochMilli()
        assertEquals("距生日还有1天", CustomClockFormatter.formatLayer(day, before, TimeZone.getTimeZone("America/New_York")))
    }

    @Test fun savedLayerKeepsColorModifiersPositionAndNoSecondsTimer() {
        val graph = CustomClockGraph(
            nodes = listOf(
                ClockNode("event", ClockNodeType.COUNTDOWN, countdown = custom, oxDp = 12.5f, oyDp = -1f),
                ClockNode("tint", ClockNodeType.SYSTEM_COLOR),
                ClockNode("pill", ClockNodeType.PILL),
                ClockNode("out", ClockNodeType.OUTPUT)
            ),
            edges = listOf(
                ClockEdge("tint", "color", "event", "color"),
                ClockEdge("event", "layer", "pill", "in"),
                ClockEdge("pill", "out", "out", "layers")
            )
        )
        val legacy = SavedClockStyle("saved_127", "生日", graph, 127L)
        val saved = checkNotNull(SavedClockStyle.fromJsonObject(legacy.toJsonObject()))
        val compiled = CustomClockCompiler.compile(saved.graph)
        val layer = compiled.layers.single()
        assertEquals(custom, layer.countdown)
        assertEquals(12.5f, layer.oxDp, 0f)
        assertEquals(-1f, layer.oyDp, 0f)
        assertEquals(ResolvedColor.SystemTint, layer.baseColor)
        assertTrue(layer.pill != null && layer.type.isPositionSource)
        assertFalse(compiled.hasSeconds)
    }
}
