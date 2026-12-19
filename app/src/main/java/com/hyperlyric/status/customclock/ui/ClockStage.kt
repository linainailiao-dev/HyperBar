package com.hyperlyric.status.customclock.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.hyperlyric.status.customclock.model.ClockBox
import com.hyperlyric.status.customclock.model.ClockDrag
import com.hyperlyric.status.customclock.model.ClockReadings
import com.hyperlyric.status.customclock.model.ClockSnap
import com.hyperlyric.status.customclock.model.roundHalf
import com.hyperlyric.status.customclock.model.ClockNode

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
        val node = nodes.firstOrNull { it.id == id && it.type.isPositionSource } ?: return null
        val box = boxes.firstOrNull { it.id == id } ?: return null
        val threshold = if (snapEnabled) (4f * density / (unit * zoom)).coerceAtMost(2f) else 0f
        val motion = ClockDrag(
            box, boxes, threshold, centerY = true,
            rangeX = (-120f - node.oxDp)..(120f - node.oxDp),
            rangeY = (-20f - node.oyDp)..(20f - node.oyDp)
        )
        return PreviewDrag(node, this, motion, time, readings)
    }
}

internal data class PreviewDrag(
    val node: ClockNode, val start: ClockStage, val motion: ClockDrag, val time: Long,
    val readings: ClockReadings,
    val snap: ClockSnap = ClockSnap()
) {
    val x get() = if (snap.guideX != null) node.oxDp + snap.dx else node.oxDp + roundHalf(snap.dx)
    val y get() = if (snap.guideY != null) node.oyDp + snap.dy else node.oyDp + roundHalf(snap.dy)
    fun movedNode() = node.positioned(x, y)

    fun move(amount: Offset): PreviewDrag {
        val px = start.unit * start.zoom
        return copy(snap = motion.move(amount.x / px, amount.y / px))
    }
}
