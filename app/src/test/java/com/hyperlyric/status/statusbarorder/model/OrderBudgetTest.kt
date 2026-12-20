package com.hyperlyric.status.statusbarorder.model

import com.hyperlyric.status.common.systemui.minimumLyricSlotPx
import com.hyperlyric.status.statusbarorder.hook.HyperOsStatusBarOrderHook
import org.junit.Assert.*
import org.junit.Test

class OrderBudgetTest {
    private val planner = StatusBarOrderPlanner

    @Test fun nativeNotificationsRecoverFromDropsZeroAndRepopulation() {
        for (rtl in listOf(false, true)) for (island in listOf(false, true)) {
            val demand = NativeNotificationDemand()
            var budget = -1
            fun layout(width: Int, native: Int, count: Int): List<LayoutPieceOutput> {
                demand.measured(native, count, budget)
                val desired = demand.desired(native.coerceAtMost(budget.coerceAtLeast(0)), 16)
                val left = mutableListOf<LayoutPieceInput>()
                if (desired > 0) left.add(LayoutPieceInput(0, StatusBarItem.NOTIFICATIONS, desired,
                    flexible = true, minWidth = 16))
                val gap = if (left.isEmpty()) 0 else 4
                left.add(LayoutPieceInput(left.size, StatusBarItem.NETWORK_SPEED, 32,
                    if (rtl) 0 else gap, if (rtl) gap else 0))
                planner.fitZone(left, width, false, rtl, 0, 0, 1, island)
                val right = listOf(LayoutPieceInput(left.size, StatusBarItem.CLOCK, 40))
                val bounds = if (rtl) ZoneBounds(8, 88, 392 - width, 392) else ZoneBounds(8, 8 + width, 312, 392)
                val out = planner.planDualZoneLayout(rtl, bounds, left, right)
                budget = planner.slotBudget(bounds, BarSide.LEFT, rtl, left, out, StatusBarItem.NOTIFICATIONS)
                if (desired > 0 && out[0].visible) assertTrue(budget >= out[0].allocatedWidthPx)
                assertTrue(out.last().visible)
                return out
            }
            val narrow = layout(32, 40, 2)
            assertTrue(narrow[0].visible)
            assertEquals(32, narrow[0].allocatedWidthPx)
            assertFalse(narrow[1].visible)
            assertEquals(32, budget)
            assertEquals(40, layout(100, 32, 2)[0].allocatedWidthPx)
            assertTrue(layout(32, 40, 2)[0].visible)
            assertFalse(layout(8, 40, 2)[0].visible)
            assertEquals(0, budget)
            assertEquals(40, layout(100, 0, 2)[0].allocatedWidthPx)
            assertEquals(2, layout(32, 0, 0).size)
            assertEquals(0, budget)
            assertTrue(layout(32, 0, 1)[0].visible)
            assertEquals(32, budget)
            assertEquals(40, layout(100, 40, 2)[0].allocatedWidthPx)
        }
    }

    @Test fun minimumLyricSlotIsStableBeforeAndAfterHiddenProbe() {
        for (rtl in listOf(false, true)) for (side in BarSide.entries) for (extras in listOf(0, 30)) {
            val min = minimumLyricSlotPx(1f, extras)
            val probe = listOf(LayoutPieceInput(0, StatusBarItem.LYRIC, min, flexible = true, minWidth = min))
            val actual = listOf(probe.single().copy(width = 120))
            val clock = listOf(LayoutPieceInput(0, StatusBarItem.CLOCK, 50))
            assertTrue(HyperOsStatusBarOrderHook.needsLyricProbe(clock, true, true))
            assertFalse(HyperOsStatusBarOrderHook.needsLyricProbe(actual, true, true))
            for (available in listOf(min - 1, min, 120, min, min - 1)) {
                val bounds = ZoneBounds(8, 8 + available, 392 - available, 392)
                val budget = planner.probeLyricBudget(bounds, side, rtl, probe)
                assertEquals(if (available < min) 0 else available, budget)
                val out = planner.planDualZoneLayout(rtl, bounds,
                    if (side == BarSide.LEFT) actual else emptyList(),
                    if (side == BarSide.RIGHT) actual else emptyList())
                assertEquals(available >= min, out.single().visible)
                assertEquals(budget, planner.slotBudget(bounds, side, rtl, actual, out, StatusBarItem.LYRIC))
            }
        }
    }

    @Test fun coexistingNotificationsKeepTheirSpaceAndGridUsesOnlyFinalGroup() {
        val pieces = listOf(
            LayoutPieceInput(0, StatusBarItem.LYRIC, 28, flexible = true, minWidth = 28),
            LayoutPieceInput(1, StatusBarItem.NOTIFICATIONS, 48, gapStart = 4, flexible = true,
                minWidth = 24, gridWidths = listOf(48, 24))
        )
        assertFalse(HyperOsStatusBarOrderHook.needsLyricProbe(pieces, false, false))
        assertTrue(HyperOsStatusBarOrderHook.needsLyricProbe(pieces, false, true))
        val bounds = ZoneBounds(0, 64, 100, 200)
        val out = planner.planDualZoneLayout(false, bounds, pieces, emptyList())
        assertEquals(24, planner.slotBudget(bounds, BarSide.LEFT, false, pieces, out, StatusBarItem.NOTIFICATIONS))
        assertEquals(36, planner.probeLyricBudget(bounds, BarSide.LEFT, false, pieces))
    }
}
