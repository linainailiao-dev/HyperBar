package com.hyperlyric.status.customclock.ui

import com.hyperlyric.status.customclock.model.ClockBox
import com.hyperlyric.status.customclock.model.ClockDrag
import com.hyperlyric.status.customclock.model.ClockSnap
import com.hyperlyric.status.customclock.project.ClockEditHistory
import com.hyperlyric.status.customclock.project.ClockProject
import org.junit.Assert.*
import org.junit.Test

class ClockDragSessionTest {
    @Test fun cancellationDropsGuidesAndNormalUpCommitsExactlyOneUndoableMove() {
        val graph = ClockProject.starter(false)
        val origin = graph.nodeById("time")!!
        var history = ClockEditHistory(graph)
        val session = ClockDragSession<ClockSnap>()
        val moving = ClockBox("time", 0f, 0f, 10f, 5f)
        val target = ClockBox("out", 20f, 40f, 30f, 45f)
        fun start() {
            val motion = ClockDrag(moving, listOf(moving, target), 2f)
            session.current = motion.move(10f, 24f)
            session.current = motion.move(9.5f, 16f)
            assertNotNull(session.current?.guideX)
        }
        fun end(released: Boolean) {
            val snap = session.finish(released) ?: return
            val current = history.graph
            history = history.edit(current.copy(nodes = current.nodes.map {
                if (it.id == origin.id) it.copy(x = it.x + snap.dx, y = it.y + snap.dy) else it
            }))
        }
        start()
        end(false)
        end(true) // A trailing up after pinch takeover cannot revive the cancelled gesture.
        assertNull(session.current)
        assertFalse(history.canUndo)
        assertSame(graph, history.graph)
        start()
        end(true)
        end(true)
        assertEquals(origin.copy(x = origin.x + 20f, y = origin.y + 40f), history.graph.nodeById(origin.id))
        val restored = history.undo()
        assertEquals(graph, restored.graph)
        assertFalse(restored.canUndo)
    }
}
