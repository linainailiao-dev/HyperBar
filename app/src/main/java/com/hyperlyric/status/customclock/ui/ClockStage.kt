package com.hyperlyric.status.customclock.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.hyperlyric.status.customclock.model.ClockBox
import com.hyperlyric.status.customclock.model.ClockDrag
import com.hyperlyric.status.customclock.model.ClockMoveLimits
import com.hyperlyric.status.customclock.model.ClockNode
import com.hyperlyric.status.customclock.model.ClockReadings
import com.hyperlyric.status.customclock.model.ClockSnap
import com.hyperlyric.status.customclock.model.boundsOfLayers
import com.hyperlyric.status.customclock.model.componentSelection
import com.hyperlyric.status.customclock.model.roundHalf

/** Terminal events clear the overlay first. Only a normal up may return a pending edit. */
internal class ClockDragSession<T : Any> {
    var current by mutableStateOf<T?>(null)

    fun finish(released: Boolean): T? {
        val pending = current
        current = null
        return if (released) pending else null
    }
}

internal data class ClockStage(
    val boxes: List<ClockBox>, val width: Float, val origin: Float, val zoom: Float, val unit: Float
) {
    fun hit(point: Offset, size: IntSize, selectedId: String?): String? {
        val x = ((point.x - size.width / 2f) / zoom - origin) / unit
        val y = (point.y - size.height / 2f) / (unit * zoom)
        val hits = boxes.filter { it.contains(x, y) }
        return (hits.firstOrNull { it.id == selectedId } ?: hits.lastOrNull())?.id
    }

    fun startDrag(point: Offset, size: IntSize, selectedId: String?, nodes: List<ClockNode>,
                  snapEnabled: Boolean, density: Float, time: Long, readings: ClockReadings): PreviewDrag? {
        val id = hit(point, size, selectedId) ?: selectedId ?: return null
        val members = nodes.componentSelection(setOf(id))
        val node = members.firstOrNull { it.id == id } ?: return null
        if (members.any { it.locked } || boxes.none { it.id == id }) return null
        val ids = members.mapTo(hashSetOf()) { it.id }
        val (moving, references) = boxes.partition { it.id in ids }
        val limits = ClockMoveLimits(members)
        val threshold = if (snapEnabled) (4f * density / (unit * zoom)).coerceAtMost(2f) else 0f
        val motion = ClockDrag(
            moving.boundsOfLayers(), references, threshold, centerY = true,
            rangeX = limits.x, rangeY = limits.y
        )
        return PreviewDrag(node, this, motion, time, readings, limits = limits)
    }
}

internal data class PreviewDrag(
    val node: ClockNode, val start: ClockStage, val motion: ClockDrag, val time: Long,
    val readings: ClockReadings,
    val snap: ClockSnap = ClockSnap(),
    val limits: ClockMoveLimits = ClockMoveLimits(listOf(node))
) {
    // Keep the exact limit when a fractional group offset leaves less than half a step.
    private fun step(delta: Float, guide: Float?, range: ClosedFloatingPointRange<Float>) =
        if (guide != null || delta == range.start || delta == range.endInclusive) delta
        else roundHalf(delta).coerceIn(range)

    val x get() = node.oxDp + step(snap.dx, snap.guideX, limits.x)
    val y get() = node.oyDp + step(snap.dy, snap.guideY, limits.y)
    fun movedNode() = node.positioned(x, y)

    fun move(amount: Offset): PreviewDrag {
        val px = start.unit * start.zoom
        return copy(snap = motion.move(amount.x / px, amount.y / px))
    }
}
