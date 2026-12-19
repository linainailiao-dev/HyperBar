package com.hyperlyric.status.statusbarorder.model

import com.hyperlyric.status.notifgrid.model.NotifGridConfig
import com.hyperlyric.status.notifgrid.model.NotifGridLayout
import org.junit.Assert.*
import org.junit.Test

class IslandSlotMotionTest {
    @Test fun nativeMotionReplacesPlannerTravelAndCannotCrossProtectedEdge() {
        val row = IslandSlotMotion()
        val a = IslandSlotMotion.Slot()
        val b = IslandSlotMotion.Slot()
        row.begin(true, 48, 160, 0, false)
        row.add(a, 52, 60)
        row.add(b, 118, 25)
        row.frame(0)
        for (tx in listOf(-3, -8, -40, -12, -6, -2)) {
            val correction = row.hostCorrection(60, tx)
            assertEquals(maxOf(48, 60 + tx), a.x + correction)
            assertEquals(6, (b.x + correction) - (a.x + correction) - 60)
        }
        assertEquals(52, a.x)
        row.begin(false, 450, 542, 10, false)
        row.add(a, 470, 25)
        row.add(b, 502, 40)
        row.frame(10)
        assertEquals(0, row.hostCorrection(542, 36))
        row.begin(false, 450, 554, 20, false)
        row.add(a, 470, 25)
        row.add(b, 502, 40)
        row.frame(20)
        assertEquals(12, row.hostCorrection(542, 36))
        assertEquals(0, row.hostCorrection(542, -36))
    }

    @Test fun returningGridWaitsForSpeedAndRepeatedMeasureDoesNotRestartMotion() {
        val row = IslandSlotMotion()
        val clock = IslandSlotMotion.Slot()
        val grid = IslandSlotMotion.Slot()
        val speed = IslandSlotMotion.Slot()
        fun layout(t: Long, expanded: Boolean, animate: Boolean = true) {
            row.begin(true, 48, if (expanded) 150 else 250, t, animate)
            row.add(clock, if (expanded) 48 else 60, 60)
            if (!expanded) row.add(grid, 124, 36)
            row.add(speed, if (expanded) 112 else 164, 24)
            row.frame(t)
        }
        layout(0, false)
        layout(20, true)
        row.frame(70)
        assertTrue(clock.x in 49..59)
        assertTrue(clock.x + 60 <= speed.x && speed.x + 24 <= 150)
        assertFalse(row.frame(230))
        layout(240, false)
        var sawFade = false
        var sawMovement = false
        for (t in 240L..680L step 5) {
            layout(t, false)
            if (t < 330) assertEquals(112, speed.x)
            if (speed.x in 113..163) sawMovement = true
            if (grid.opacity > 0f) {
                assertTrue(clock.x + 60 <= grid.x && grid.x + 36 <= speed.x)
                if (grid.opacity < 1f) sawFade = true
            }
        }
        assertTrue(sawFade && sawMovement)
        assertEquals(164, speed.x)
        assertEquals(1f, grid.opacity, 0f)
        layout(690, true)
        layout(700, false, animate = false)
        assertFalse(row.frame(700))
        assertEquals(1f, grid.opacity, 0f)
    }

    @Test fun replayRapidDoubleIslandMusicAndDismissWithMappedNetworkInBothDirections() {
        val grid = NotifGridLayout(NotifGridConfig(), 1.625f, 6)
        val min = grid.minimumWidthPx + 6
        for (rtl in listOf(false, true)) {
            val rows = listOf(IslandSlotMotion(), IslandSlotMotion())
            val slots = List(8) { IslandSlotMotion.Slot() }
            var time = 0L
            for ((step, span) in listOf(240, 106, 146, 105, 132, 166, 103, 160, 240).withIndex()) {
                fun p(id: Int, item: StatusBarItem, w: Int, gap: Int = 4) = LayoutPieceInput(
                    id, item, w, if (rtl) 0 else gap, if (rtl) gap else 0
                )
                val start = mutableListOf(
                    p(0, StatusBarItem.CLOCK, 60, 0),
                    p(1, StatusBarItem.NOTIFICATIONS, grid.plan(999).totalWidthPx + 6).copy(flexible = true, minWidth = min),
                    p(2, StatusBarItem.NETWORK_SPEED, 25),
                    p(3, StatusBarItem.STATUS_ICONS, 19), p(4, StatusBarItem.STATUS_ICONS, 19)
                )
                val end = mutableListOf(p(5, StatusBarItem.MOBILE_SIGNAL, 28, 0),
                    p(6, StatusBarItem.NETWORK_TYPE, if (step < 3) 25 else 37), p(7, StatusBarItem.BATTERY, 42))
                val base = ZoneBounds(60, 60 + span, 540 - span, 540)
                val safe = if (rtl) base.copy(rightEnd = 552) else base.copy(leftStart = 48)
                val b = IslandSlotMotion.shiftStart(base, safe, start, rtl)
                val planner = StatusBarOrderPlanner
                planner.fitZone(start, span + 12, false, rtl, 0, 0, 2, true)
                planner.fitZone(end, span, true, rtl, 0, 0, 2, true)
                val outputs = planner.planDualZoneLayout(rtl, b, start, end)
                assertTrue(outputs[7].visible)
                if (span <= 106 && step >= 3) assertFalse(outputs[6].visible)
                if (outputs[1].visible) assertTrue(outputs[1].allocatedWidthPx >= min)
                val shown = outputs.filter { it.visible }.sortedBy { it.targetLeftPx }
                rows[0].begin(true, safe.leftStart, safe.leftEnd, time, true)
                rows[1].begin(false, safe.rightStart, safe.rightEnd, time, true)
                for (o in shown) rows[if (o.targetLeftPx < 300) 0 else 1].add(slots[o.id], o.targetLeftPx, o.allocatedWidthPx)
                val duration = if (step % 3 == 0 || span == 240) 480 else 64
                for (ms in 0..duration step 8) {
                    rows.forEach { it.frame(time + ms) }
                    var last = -1
                    for (o in shown) {
                        val s = slots[o.id]
                        if (s.opacity == 0f) continue
                        assertTrue("$rtl step=$step ms=$ms id=${o.id}", s.x >= last)
                        last = s.x + o.allocatedWidthPx
                        assertTrue(if (o.targetLeftPx < 300) s.x >= safe.leftStart && last <= safe.leftEnd
                            else s.x >= safe.rightStart && last <= safe.rightEnd)
                    }
                }
                time += duration
                if (duration == 480) for (o in shown) {
                    assertEquals(o.targetLeftPx, slots[o.id].x)
                    assertEquals(1f, slots[o.id].opacity, 0f)
                }
            }
        }
    }
}
