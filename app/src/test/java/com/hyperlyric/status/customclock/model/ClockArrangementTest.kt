package com.hyperlyric.status.customclock.model

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.hyperlyric.status.customclock.project.previewDrag
import com.hyperlyric.status.customclock.ui.ClockStage
import org.junit.Assert.*
import org.junit.Test

class ClockArrangementTest {
    private val a = ClockNode("a", ClockNodeType.TIME, x = 20f, y = 30f)
    private val b = ClockNode("b", ClockNodeType.TEXT, oxDp = 12f, oyDp = -6f)
    private val c = ClockNode("c", ClockNodeType.DATE, oxDp = 40f, oyDp = 11f)
    private val output = ClockNode("out", ClockNodeType.OUTPUT)
    private val graph = CustomClockGraph(listOf(a, b, c, output), emptyList())
    private val grouped = ClockArrangement(graph, setOf("a", "b", "out")).group()

    @Test fun groupingAndLockingAffectOnlySourcesAndCanBeUndoneFromAnyMember() {
        val group = grouped.nodeById("a")!!.groupId
        assertTrue(group.isNotBlank())
        assertEquals(group, grouped.nodeById("b")!!.groupId)
        assertEquals(output, grouped.outputNode())
        val picked = ClockArrangement(grouped, setOf("b"))
        assertFalse(picked.canGroup)
        assertEquals(setOf("a", "b"), picked.ids)
        val locked = picked.setLocked(true)
        assertTrue(locked.nodeById("a")!!.locked)
        assertTrue(locked.nodeById("b")!!.locked)
        assertEquals(c, locked.nodeById("c"))
        assertSame(locked, locked.moveComponent("b", 7f, 8f))
        assertSame(locked, locked.previewDrag(a.positioned(1f, 2f)))
        val unlocked = ClockArrangement(locked, setOf("a")).setLocked(false)
        assertEquals(grouped, unlocked)
        assertEquals(graph, ClockArrangement(unlocked, setOf("a")).ungroup())
    }

    @Test fun liveAndCommittedMovesUseTheSameDeltaAndPreserveWiringAndRestPositions() {
        val next = grouped.moveComponent("a", 120f, -20f)
        assertEquals(next, grouped.previewDrag(a.copy(x = 777f, oxDp = 120f, oyDp = -20f)))
        assertEquals(grouped.nodeById("a")!!.positioned(108f, -14f), next.nodeById("a"))
        assertEquals(grouped.nodeById("b")!!.positioned(120f, -20f), next.nodeById("b"))
        assertSame(c, next.nodeById("c"))
        assertSame(grouped.edges, next.edges)
        assertEquals(grouped, next.moveComponent("b", b.oxDp, b.oyDp))
        assertSame(grouped, grouped.moveComponent("out", 2f, 3f))
        assertSame(grouped, grouped.moveComponent("missing", 2f, 3f))
        assertSame(grouped, grouped.moveComponent("a", Float.NaN, 3f))
    }

    private val stage = ClockStage(listOf(
        ClockBox("a", 0f, -3f, 10f, 3f), ClockBox("b", 12f, -8f, 16f, -4f),
        ClockBox("c", 40f, 8f, 48f, 14f)
    ), width = 90f, origin = 0f, zoom = 1f, unit = 1f)
    private fun start(g: CustomClockGraph) = stage.startDrag(Offset(51f, 50f), IntSize(100, 100),
        "a", g.nodes, true, 1f, 100L, ClockReadings.EMPTY)

    @Test fun groupIgnoresInternalGuidesAndSnapsItsOutsideEdge() {
        val moved = start(grouped)!!.move(Offset(11.8f, 0f))
        assertNull(moved.snap.guideX)
        val aligned = moved.move(Offset(20f, 0f))
        assertEquals(48f, aligned.snap.guideX!!, 0f)
        assertEquals(32f, aligned.movedNode().oxDp, 0f)
    }

    @Test fun hiddenMembersAlsoLimitMovementAndOneLockedMemberBlocksTheWholeGroup() {
        val hidden = b.copy(id = "hidden", groupId = grouped.nodeById("a")!!.groupId, oxDp = 119.83f)
        val limited = grouped.copy(nodes = grouped.nodes + hidden)
        val moved = start(limited)!!.move(Offset(50f, 0f)).movedNode()
        assertEquals(0.17f, moved.oxDp, 0.001f)
        assertEquals(120f, limited.previewDrag(moved).nodeById("hidden")!!.oxDp, 0f)
        val fixed = grouped.copy(nodes = grouped.nodes + hidden.copy(locked = true))
        assertNull(start(fixed))
        assertSame(fixed, fixed.moveComponent("a", -5f, 0f))
    }

    // The two layers of b share one source. Its combined edges include the outer decoration.
    private val boxes = listOf(
        ClockBox("c", 35f, 8f, 45f, 14f), ClockBox("b", 10f, -11f, 16f, -3f),
        ClockBox("a", -1f, -15f, 9f, -7f), ClockBox("b", 9f, -9f, 17f, -1f)
    )

    @Test fun unequalMeasuredWidthsAndHeightsUseEdgeGapsWithFixedEndpoints() {
        val arrangement = ClockArrangement(graph, setOf("c", "b", "a"))
        val horizontal = arrangement.distribute(boxes, horizontal = true)
        val vertical = arrangement.distribute(boxes, horizontal = false)
        assertEquals(b.positioned(21f, -6f), horizontal.nodeById("b")) // two 9dp gaps
        assertEquals(b.positioned(12f, 0.5f), vertical.nodeById("b")) // two 2.5dp gaps
        for (result in listOf(horizontal, vertical)) {
            assertSame(a, result.nodeById("a"))
            assertSame(c, result.nodeById("c"))
            assertSame(output, result.outputNode())
        }
    }

    @Test fun coincidentLayersSpreadToTheAvailableSideNearTheVerticalLimit() {
        val stacked = listOf(a, b, c).map { it.copy(oyDp = 19f) }
        val sameBounds = stacked.map { ClockBox(it.id, 0f, 14f, 10f, 24f) }
        val selection = ClockArrangement(graph.copy(nodes = stacked), setOf("a", "b", "c"))
        val result = selection.distribute(sameBounds, horizontal = false)
        assertEquals(listOf(-2f, 9f, 20f), result.nodes.map { it.oyDp })
        assertEquals(stacked.map { it.oxDp }, result.nodes.map { it.oxDp })
    }

    @Test fun distributionRequiresThreeDistinctVisibleSourcesAndRespectsLocks() {
        val ids = setOf("a", "b", "c")
        assertSame(graph, ClockArrangement(graph, ids).distribute(boxes.drop(1), true))
        assertSame(graph, ClockArrangement(graph, setOf("a", "b")).distribute(boxes, false))
        val locked = ClockArrangement(graph, setOf("b")).setLocked(true)
        assertSame(locked, ClockArrangement(locked, ids).distribute(boxes, true))
    }
}
