package com.hyperlyric.status.customclock.project

import com.hyperlyric.status.customclock.model.CustomClockGraph

/** History contains graph edits only, never camera, selection, or the published version. */
internal data class ClockEditHistory(
    val graph: CustomClockGraph,
    private val past: List<CustomClockGraph> = emptyList(),
    private val future: List<CustomClockGraph> = emptyList(),
    private val gesture: Long? = null
) {
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()

    fun edit(next: CustomClockGraph, gestureId: Long? = null): ClockEditHistory {
        if (graph == next) return this
        // A slider emits many intermediate graphs before the same pointer goes up.
        val stack = if (gestureId != null && gestureId == gesture) past else (past + graph).takeLast(64)
        return ClockEditHistory(next, stack, gesture = gestureId)
    }

    fun undo() = if (!canUndo) this else ClockEditHistory(past.last(), past.dropLast(1), future + graph)
    fun redo() = if (!canRedo) this else ClockEditHistory(future.last(), past + graph, future.dropLast(1))
}
