package com.hyperlyric.status.customclock.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Cubic Bézier control points adapted from `android思维导图`'s `LinkGeometry.kt`. */
internal data class BlueprintCubic(val c1: Offset, val c2: Offset)

internal fun blueprintCurveControls(start: Offset, end: Offset): BlueprintCubic {
    val dx = abs(end.x - start.x)
    val k = max(44f, dx * 0.52f).coerceAtMost(220f)
    return BlueprintCubic(
        c1 = Offset(start.x + k, start.y),
        c2 = Offset(end.x - k, end.y)
    )
}

internal fun evalBlueprintCubic(
    p0: Offset,
    p1: Offset,
    p2: Offset,
    p3: Offset,
    t: Float
): Offset {
    val u = 1f - t
    val uu = u * u
    val tt = t * t
    return Offset(
        x = uu * u * p0.x + 3f * uu * t * p1.x + 3f * u * tt * p2.x + tt * t * p3.x,
        y = uu * u * p0.y + 3f * uu * t * p1.y + 3f * u * tt * p2.y + tt * t * p3.y
    )
}

internal fun buildBlueprintWirePath(start: Offset, end: Offset, target: Path = Path()): Path {
    target.reset()
    val ctrl = blueprintCurveControls(start, end)
    target.moveTo(start.x, start.y)
    target.cubicTo(ctrl.c1.x, ctrl.c1.y, ctrl.c2.x, ctrl.c2.y, end.x, end.y)
    return target
}

internal fun blueprintWireMidpoint(start: Offset, end: Offset): Offset {
    val ctrl = blueprintCurveControls(start, end)
    return evalBlueprintCubic(start, ctrl.c1, ctrl.c2, end, 0.5f)
}

/** Distance from [point] to the sampled cubic wire (used for forgiving mobile tap-to-disconnect). */
internal fun distanceToBlueprintWire(
    point: Offset,
    start: Offset,
    end: Offset,
    samples: Int = 20
): Float {
    val ctrl = blueprintCurveControls(start, end)
    var bestSq = Float.MAX_VALUE
    var prev = start
    for (i in 1..samples) {
        val t = i.toFloat() / samples.toFloat()
        val cur = evalBlueprintCubic(start, ctrl.c1, ctrl.c2, end, t)
        val sq = distanceToSegmentSq(point, prev, cur)
        if (sq < bestSq) bestSq = sq
        prev = cur
    }
    return kotlin.math.sqrt(bestSq)
}

private fun distanceToSegmentSq(p: Offset, a: Offset, b: Offset): Float {
    val vx = b.x - a.x
    val vy = b.y - a.y
    val lenSq = vx * vx + vy * vy
    if (lenSq <= 0.0001f) {
        val dx = p.x - a.x
        val dy = p.y - a.y
        return dx * dx + dy * dy
    }
    val t = (((p.x - a.x) * vx + (p.y - a.y) * vy) / lenSq).coerceIn(0f, 1f)
    val projX = a.x + t * vx
    val projY = a.y + t * vy
    val dx = p.x - projX
    val dy = p.y - projY
    return dx * dx + dy * dy
}

/** Zero-allocation dot grid background inspired by `android思维导图`'s `MindMapCanvas`. */
internal fun DrawScope.drawBlueprintDotGrid(
    offset: Offset,
    scale: Float,
    dotColor: Color,
    stepDp: Float = 22f
) {
    val rawStep = stepDp * density * scale
    if (rawStep < 4f) return
    val step = if (rawStep < 14f) rawStep * 2f else rawStep
    val startX = floor((-offset.x) / step) * step + offset.x
    val startY = floor((-offset.y) / step) * step + offset.y
    val cols = ceil((size.width - startX) / step).toInt() + 1
    val rows = ceil((size.height - startY) / step).toInt() + 1
    if (cols <= 0 || rows <= 0) return
    val radius = (1.15f * density * min(1.2f, max(0.75f, scale)))
    for (r in 0 until rows) {
        val y = startY + r * step
        if (y < -radius || y > size.height + radius) continue
        for (c in 0 until cols) {
            val x = startX + c * step
            if (x < -radius || x > size.width + radius) continue
            drawCircle(color = dotColor, radius = radius, center = Offset(x, y))
        }
    }
}
