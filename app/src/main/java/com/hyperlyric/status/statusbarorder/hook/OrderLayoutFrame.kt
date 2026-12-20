package com.hyperlyric.status.statusbarorder.hook

import com.hyperlyric.status.statusbarorder.model.LayoutPieceInput
import com.hyperlyric.status.statusbarorder.model.LayoutPieceOutput
import com.hyperlyric.status.statusbarorder.model.StatusBarOrderPlanner
import com.hyperlyric.status.statusbarorder.model.ZoneBounds

/** One pending set per host. Position-only changes are corrected in place by the guard. */
internal class OrderLayoutFrame {
    // fitZone has finished mutating these lists before plan(). No View is retained.
    private var previousBounds: ZoneBounds? = null
    private var previousRtl = false
    private var previousLeft: List<LayoutPieceInput> = emptyList()
    private var previousRight: List<LayoutPieceInput> = emptyList()
    private var previousOutputs: List<LayoutPieceOutput> = emptyList()
    private var pending = 0
    private var frameTime = Long.MIN_VALUE
    var plans = 0
        private set
    var viewsVisited = 0
        private set
    var allocatedBytes = 0L
        private set

    fun begin(time: Long) {
        if (time == frameTime) return
        frameTime = time
        plans = 0
        viewsVisited = 0
        allocatedBytes = 0
    }

    fun invalidate(reason: Int) { pending = pending or reason }

    fun consume(): Int {
        val reasons = pending
        pending = 0
        return reasons
    }

    fun plan(
        isRtl: Boolean, bounds: ZoneBounds, left: List<LayoutPieceInput>, right: List<LayoutPieceInput>
    ): List<LayoutPieceOutput> {
        consume()
        if (previousBounds == bounds && previousRtl == isRtl && previousLeft == left && previousRight == right) {
            return previousOutputs
        }
        val outputs = StatusBarOrderPlanner.planDualZoneLayout(isRtl, bounds, left, right)
        plans++
        previousRtl = isRtl
        previousBounds = bounds
        previousLeft = left
        previousRight = right
        previousOutputs = outputs
        return outputs
    }

    fun visited(count: Int) { viewsVisited += count }

    fun allocated(before: Long, after: Long) {
        if (before >= 0 && after >= before) allocatedBytes += after - before
    }

    companion object {
        const val GEOMETRY = 1
        const val VISIBILITY = 2
        const val ISLAND = 4
        const val STRUCTURE = 8
    }
}
