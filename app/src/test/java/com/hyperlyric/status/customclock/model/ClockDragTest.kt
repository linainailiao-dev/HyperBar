package com.hyperlyric.status.customclock.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClockDragTest {
    private val date = ClockBox("date", 10f, 6f, 30f, 14f)
    private val time = ClockBox("time", 0f, -12f, 40f, 0f)
    private val weekday = ClockBox("day", 33f, 4f, 51f, 12f)
    private val boxes = listOf(date, time, weekday)

    @Test fun leftOfTimeAndRowOfWeekdayAreIndependent() {
        val p = ClockDrag(date, boxes, 1f).move(-9.3f, -1.8f)
        assertEquals(-10f, p.dx, 0f)
        assertEquals(-2f, p.dy, 0f)
        assertEquals(0f, p.guideX)
        assertEquals(4f, p.guideY)
    }

    @Test fun differentWidthsCanAlignByRightOrCenter() {
        val right = ClockDrag(date, listOf(time), 1f).move(10.4f, -14.3f)
        assertEquals(40f, right.guideX)
        assertEquals(0f, right.guideY)
        val center = ClockDrag(date, listOf(time), 1f).move(0.3f, -15.5f)
        assertEquals(20f, center.guideX)
        assertEquals(-6f, center.guideY)
    }

    @Test fun smallDeltasEscapeHeldGuideWithoutRoundingAwayMotion() {
        val drag = ClockDrag(date, listOf(time), 1f)
        repeat(6) { assertEquals(0f, drag.move(0.25f, 0f).dx, 0f) }
        assertEquals(1.75f, drag.move(0.25f, 0f).dx, 0f)
        assertNull(drag.move(-0.5f, 0f).guideX)
        assertEquals(20f, drag.move(-0.5f, 0f).guideX)
    }

    @Test fun noSelfSnapAndNoSnapWhenDisabled() {
        assertEquals(ClockSnap(0.5f, 0.5f), ClockDrag(date, listOf(date), 1f).move(0.5f, 0.5f))
        assertEquals(ClockSnap(0.5f, -2f), ClockDrag(date, boxes, 0f).move(0.5f, -2f))
    }

    @Test fun centerAndLimitsUseUnscaledLayerCoordinates() {
        val drag = ClockDrag(date, listOf(date), 1f, centerY = true, rangeX = -5f..105f, rangeY = -30f..10f)
        assertEquals(ClockSnap(-5f, -10f, null, 0f), drag.move(-9f, -10.4f))
        assertEquals(ClockSnap(-4f, 10f), drag.move(1f, 30f))
    }

    @Test fun savedLayerPreservesMeasuredCenterAndManualSteps() {
        val node = ClockNode("day", ClockNodeType.WEEKDAY, oxDp = 18.256f, oyDp = -3.75f).normalized()
        assertEquals(18.26f, node.oxDp, 0.001f)
        assertEquals(-3.25f, node.copy(oyDp = node.oyDp + 0.5f).normalized().oyDp, 0f)
    }
}
