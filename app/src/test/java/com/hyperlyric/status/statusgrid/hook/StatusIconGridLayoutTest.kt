package com.hyperlyric.status.statusgrid.hook

import com.hyperlyric.status.common.model.NotifGridMode
import com.hyperlyric.status.statusgrid.model.StatusIconGridConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusIconGridLayoutTest {

    private val density = 3f // 1dp = 3px

    @Test
    fun renderingFlagsComeFromTheFittedPlan() {
        for (mode in NotifGridMode.entries) for (scale in listOf(1f, 2.625f, 3f)) {
            val config = StatusIconGridConfig(mode = mode, compactTwoIcons = true)
            for (count in listOf(1, 2, 3, 4, 5, 8, 9)) {
                val plan = computeStatusIconGridPlan(count, config, Int.MAX_VALUE, scale)
                assertEquals(mode == NotifGridMode.PILL_2X2, plan.drawPill)
                assertEquals(count == 2, plan.compactRow)
                assertEquals(if (count == 1 && mode == NotifGridMode.SMART_HYBRID) 15.5f * scale else 0f,
                    plan.fullIconSizePx, 0f)
                assertEquals(0, computeStatusIconGridPlan(count, config, 1, scale).clusters)
                if (count > 4 && mode == NotifGridMode.SINGLE_BADGE) {
                    assertTrue(plan.useSingleCellOverflow)
                    assertEquals("+${count - 3}", plan.overflowText)
                }
            }
        }
    }

    @Test
    fun islandBudgetHandlesHiddenNonOverlappingLtrAndRtl() {
        // Hidden island -> unconstrained
        assertEquals(
            Int.MAX_VALUE,
            computeStatusGridAvailableWidthPx(
                islandShowing = false,
                islandLeft = 240, islandTop = 18, islandRight = 760, islandBottom = 96,
                gridEndScreenX = 900, barTopY = 30, barBottomY = 80,
                isRtl = false, density = density
            )
        )
        // Vertically disjoint (e.g. Control Center lower header) -> unconstrained
        assertEquals(
            Int.MAX_VALUE,
            computeStatusGridAvailableWidthPx(
                islandShowing = true,
                islandLeft = 240, islandTop = 18, islandRight = 760, islandBottom = 96,
                gridEndScreenX = 900, barTopY = 200, barBottomY = 250,
                isRtl = false, density = density
            )
        )
        // LTR: 900 - 760 - 12 (4dp) = 128px
        assertEquals(
            128,
            computeStatusGridAvailableWidthPx(
                islandShowing = true,
                islandLeft = 240, islandTop = 18, islandRight = 760, islandBottom = 96,
                gridEndScreenX = 900, barTopY = 30, barBottomY = 80,
                isRtl = false, density = density
            )
        )
        // RTL: 240 - 100 - 12 (4dp) = 128px
        assertEquals(
            128,
            computeStatusGridAvailableWidthPx(
                islandShowing = true,
                islandLeft = 240, islandTop = 18, islandRight = 760, islandBottom = 96,
                gridEndScreenX = 100, barTopY = 30, barBottomY = 80,
                isRtl = true, density = density
            )
        )
        // Island reaches past grid anchor -> clamps at 0px
        assertEquals(
            0,
            computeStatusGridAvailableWidthPx(
                islandShowing = true,
                islandLeft = 200, islandTop = 18, islandRight = 920, islandBottom = 96,
                gridEndScreenX = 900, barTopY = 30, barBottomY = 80,
                isRtl = false, density = density
            )
        )
    }

    @Test
    fun smartHybridRendersSingleIconFullSizeAndFallsBackToGridForTwoPlus() {
        val cfg = StatusIconGridConfig(enabled = true, mode = NotifGridMode.SMART_HYBRID)

        val one = computeStatusIconGridPlan(1, cfg, maxAvailableWidthPx = 400, density = density)
        assertTrue(one.singleFullIcon)
        assertEquals(1, one.clusters)
        assertEquals(47, one.totalWidthPx) // ceil(15.5 * 3) = 47

        val two = computeStatusIconGridPlan(2, cfg, maxAvailableWidthPx = 400, density = density)
        assertFalse(two.singleFullIcon)
        assertEquals(1, two.clusters)
        assertEquals(0, two.overflowCount)

        // When Super Island leaves less than full-icon width, hides cleanly
        val hidden = computeStatusIconGridPlan(1, cfg, maxAvailableWidthPx = 20, density = density)
        assertEquals(0, hidden.totalWidthPx)
        assertEquals(0, hidden.clusters)
    }

    @Test
    fun compactTwoIconsUsesSingleRowHeight() {
        val standard = StatusIconGridConfig(enabled = true, mode = NotifGridMode.CLEAN_2X2, compactTwoIcons = false)
        val compact = standard.copy(compactTwoIcons = true)

        val stdPlan = computeStatusIconGridPlan(2, standard, maxAvailableWidthPx = 400, density = density)
        val cmpPlan = computeStatusIconGridPlan(2, compact, maxAvailableWidthPx = 400, density = density)

        assertTrue("Compact 1x2 height should be smaller than 2x2 height", cmpPlan.contentHeightPx < stdPlan.contentHeightPx)
        assertEquals(stdPlan.totalWidthPx, cmpPlan.totalWidthPx)
    }

    @Test
    fun singleBadgePutsOverflowInsideFourthCellWithoutExtraWidth() {
        val cfg = StatusIconGridConfig(enabled = true, mode = NotifGridMode.SINGLE_BADGE)

        val four = computeStatusIconGridPlan(4, cfg, maxAvailableWidthPx = 400, density = density)
        assertEquals(1, four.clusters)
        assertFalse(four.useSingleCellOverflow)
        assertEquals(0, four.overflowCount)

        val seven = computeStatusIconGridPlan(7, cfg, maxAvailableWidthPx = 400, density = density)
        assertEquals(1, seven.clusters)
        assertTrue(seven.useSingleCellOverflow)
        assertEquals(4, seven.overflowCount) // 3 icons + "+4" in 4th cell = 7
        assertEquals(four.totalWidthPx, seven.totalWidthPx)
    }

    @Test
    fun tightIslandBudgetShrinksGroupsThenUsesInlineOverflowThenHides() {
        val cfg = StatusIconGridConfig(
            enabled = true,
            mode = NotifGridMode.CLEAN_2X2,
            miniIconSizeDp = 8.5f,
            cellGapDp = 1.5f,
            groupGapDp = 4.5f,
            maxGroups = 2
        )
        // clusterW = (8.5*2 + 1.5) * 3 = 55.5px; 2 clusters = 55.5*2 + 13.5 = 124.5px -> 125px
        val full = computeStatusIconGridPlan(6, cfg, maxAvailableWidthPx = 200, density = density)
        assertEquals(2, full.clusters)
        assertEquals(0, full.overflowCount)
        assertFalse(full.useSingleCellOverflow)

        // Tight budget (~70px): fits only 1 cluster (56px), not enough for trailing badge (+60px),
        // so it folds "+3" into the 4th cell (3 icons + "+3" = 6).
        val shrunk = computeStatusIconGridPlan(6, cfg, maxAvailableWidthPx = 70, density = density)
        assertEquals(1, shrunk.clusters)
        assertTrue(shrunk.useSingleCellOverflow)
        assertEquals(3, shrunk.overflowCount)
        assertTrue(shrunk.totalWidthPx <= 70)

        // Extremely tight budget (< 1 cluster): hides completely instead of clipping/overlapping island.
        val hidden = computeStatusIconGridPlan(6, cfg, maxAvailableWidthPx = 40, density = density)
        assertEquals(0, hidden.clusters)
        assertEquals(0, hidden.totalWidthPx)
    }

    @Test
    fun overflowBeyondMaxGroupsAddsTrailingBadgeWhenRoomAllows() {
        val cfg = StatusIconGridConfig(
            enabled = true,
            mode = NotifGridMode.PILL_2X2,
            maxGroups = 1
        )
        val plan = computeStatusIconGridPlan(6, cfg, maxAvailableWidthPx = 300, density = density)
        assertEquals(1, plan.clusters)
        assertFalse(plan.useSingleCellOverflow)
        assertEquals(2, plan.overflowCount)
        assertTrue(plan.overflowBadgeW > 0f)
    }
}
