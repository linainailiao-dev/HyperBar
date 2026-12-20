package com.hyperlyric.status.notifgrid.model

import com.hyperlyric.status.common.model.NotifGridMode

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ceil

class NotifGridLayoutTest {
    @Test fun eachGroupUsesOnlyOccupiedRowsAndColumns() {
        val two = 39
        for (horizontal in listOf(false, true)) {
            val config = NotifGridConfig(maxGroups = 3, compactTwoIcons = horizontal)
            assertTrue(NotifGridLayout(config, 2f, 0).slotWidths(8).isEmpty())
            for (count in 1..12) {
                val grid = NotifGridLayout(config, 2f, count)
                val preceding = (count - 1) / 4
                val cells = count - 4 * preceding
                val tail = grid.cluster(preceding)
                val one = if (preceding > 0 && cells == 1) 30 else 18
                val narrow = cells == 1 || (cells == 2 && !horizontal)
                val short = cells == 1 || (cells == 2 && horizontal)
                assertEquals(cells, tail.cells)
                assertEquals(if (narrow) 1 else 2, tail.columns)
                assertEquals(if (short) 1 else 2, tail.rows)
                assertEquals(if (narrow) one else two, tail.widthPx.toInt())
                assertEquals(if (short) one else two, tail.heightPx.toInt())
                val width = preceding * (two + 10) + if (narrow) one else two
                assertEquals(width + 8, grid.slotWidths(8).first())
                assertEquals(preceding + 1, grid.plan(width).visibleClusterCount)
                assertEquals(0, grid.plan(width).overflowCount)
                assertTrue(grid.plan(width - 1).visibleClusterCount <= preceding)
            }
        }
    }

    @Test fun singleIconAndPartialPillsKeepOnlyTheirOwnPadding() {
        for (mode in listOf(NotifGridMode.PILL_2X2, NotifGridMode.SINGLE_BADGE)) {
            val config = NotifGridConfig(mode = mode)
            assertEquals(listOf(27), NotifGridLayout(config, 2f, 1).slotWidths(0))
            assertEquals(listOf(27), NotifGridLayout(config, 2f, 2).slotWidths(0))
            assertEquals(listOf(48), NotifGridLayout(config, 2f, 3).slotWidths(0))
            val grid = NotifGridLayout(config, 2f, 5)
            val plan = grid.plan(97)
            if (mode == NotifGridMode.SINGLE_BADGE) {
                assertEquals(48, plan.totalWidthPx)
                assertTrue(plan.useSingleCellOverflow)
                assertEquals(2, plan.overflowCount)
            } else {
                assertEquals(97, plan.totalWidthPx)
                assertEquals(2, plan.visibleClusterCount)
            }
        }
    }

    @Test fun aLoneTailMatchesTheNormalIconWithoutResizingPrecedingGroups() {
        val smart = NotifGridConfig(mode = NotifGridMode.SMART_HYBRID, maxGroups = 3)
        val single = NotifGridLayout(smart, 2f, 1).cluster(0)
        assertEquals(30f, single.iconPx, 0f)
        for (mode in listOf(NotifGridMode.SMART_HYBRID, NotifGridMode.CLEAN_2X2, NotifGridMode.PILL_2X2)) {
            val config = smart.copy(mode = mode, miniIconSizeDp = 8f)
            for (full in 1..2) {
                val count = full * 4 + 1
                val grid = NotifGridLayout(config, 2f, count)
                for (g in 0 until full) assertEquals(16f, grid.cluster(g).iconPx, 0f)
                val tail = grid.cluster(full)
                assertEquals(single.iconPx, tail.iconPx, 0f)
                assertEquals(single.iconPx + 2f * grid.pillPadPx, tail.widthPx, 0.001f)
                assertEquals(tail.widthPx, tail.heightPx, 0f)
                val width = grid.slotWidths(0).first()
                assertEquals(full + 1, grid.plan(width).visibleClusterCount)
                assertTrue(grid.plan(width - 1).visibleClusterCount <= full)
                assertEquals(16f, NotifGridLayout(config, 2f, count + 1).cluster(full).iconPx, 0f)
            }
        }
        assertEquals(listOf(79, 39), NotifGridLayout(smart, 2f, 5).slotWidths(0))
    }

    @Test fun shortIslandNeverGetsHalfAClusterAndZeroIsReversible() {
        val grid = NotifGridLayout(NotifGridConfig(), 2f, 6)
        assertEquals(39, grid.minimumWidthPx)
        assertEquals(listOf(67, 39), grid.slotWidths(0))
        for (w in listOf(39, 13, 0, 38, 39, 67, 66, 0, 39, 88)) {
            val plan = grid.plan(w)
            assertEquals(when { w < 39 -> 0; w < 67 -> 1; else -> 2 }, plan.visibleClusterCount)
            if (plan.visibleClusterCount == 1) {
                assertEquals(3, plan.overflowCount)
                assertTrue(plan.useSingleCellOverflow)
            }
        }
    }

    @Test fun allModesFitActualInkIncludingPillAndOverflowBadge() {
        for (mode in NotifGridMode.entries) for (horizontal in listOf(false, true)) {
            val config = NotifGridConfig(mode = mode, maxGroups = 3, compactTwoIcons = horizontal)
            for (count in (0..13) + 123) checkInk(NotifGridLayout(config, 2.625f, count), count)
        }
    }

    private fun checkInk(grid: NotifGridLayout, count: Int) {
        for (budget in 0..400) {
            val p = grid.plan(budget)
            val n = p.visibleClusterCount
            if (n == 0) {
                assertTrue(budget < grid.minimumWidthPx || count == 0)
                assertEquals(0, p.totalWidthPx)
                continue
            }
            val badge = if (p.overflowBadgeW > 0) grid.groupGapPx + p.overflowBadgeW else 0f
            var span = grid.cluster(0).widthPx
            for (g in 1 until n) span += grid.groupGapPx + grid.cluster(g).widthPx
            val ink = ceil(span + badge).toInt()
            assertEquals(ink, p.totalWidthPx)
            assertTrue(ink <= budget)
            assertEquals(p, grid.plan(p.totalWidthPx))
            if (p.useSingleCellOverflow) assertTrue(n == 1 && p.overflowCount == count - 3)
        }
    }
}
