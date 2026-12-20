package com.hyperlyric.status.customclock.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import com.hyperlyric.status.customclock.model.CharTintTarget
import com.hyperlyric.status.customclock.model.ClockChart
import com.hyperlyric.status.customclock.model.ClockMetric
import com.hyperlyric.status.customclock.model.ClockWarning
import com.hyperlyric.status.customclock.model.defaultThreshold
import com.hyperlyric.status.customclock.model.isTemperature
import com.hyperlyric.status.customclock.model.isChart
import com.hyperlyric.status.customclock.model.ClockNode
import com.hyperlyric.status.customclock.model.ClockNodeType
import com.hyperlyric.status.customclock.model.CustomClockCompiler
import com.hyperlyric.status.customclock.model.CustomClockGraph
import kotlin.math.abs
import kotlin.math.min

/** Keep the canvas camera independent of the status-bar text offsets (oxDp, oyDp). */
internal data class BlueprintAddition(val node: ClockNode, val pan: Offset, val scale: Float)

// The toolbar and component stage have their own measured space. Reserve only floating controls.
internal fun blueprintViewport(size: IntSize, density: Float, fullscreen: Boolean): Rect {
    val inset = min(18f * density, size.width * 0.15f)
    val top = min(16f * density, size.height * 0.27f)
    val bottom = min((if (fullscreen) 140f else 74f) * density, size.height * 0.48f)
    return Rect(inset, top, size.width - inset, size.height - bottom)
}

internal fun planBlueprintAddition(
    type: ClockNodeType, graph: CustomClockGraph, heights: Map<String, Float>,
    viewport: Rect, pan: Offset, scale: Float, density: Float
): BlueprintAddition? {
    val node = newClockCard(type, graph) ?: return null
    val width = BLUEPRINT_NODE_WIDTH_DP
    val height = maxOf(CustomClockCompiler.estimatedHeightDp(node),
        graph.nodes.filter { it.type == type }.maxOfOrNull { heights[it.id] ?: 0f } ?: 0f)
    val center = toBlueprintDp(viewport.center, pan, scale, density)
    val target = center - Offset(width / 2f, height / 2f)
    val fit = min(viewport.width / width, viewport.height / height) / density
    val nextScale = min(scale, fit).coerceAtLeast(0.22f)
    val unit = nextScale * density
    val roomX = ((viewport.width / unit - width) / 2f).coerceAtLeast(0f)
    val roomY = ((viewport.height / unit - height) / 2f).coerceAtLeast(0f)

    // Each existing card excludes an open rectangle of possible top-left positions.
    // Try the center and both sides of every rectangle. At each X, scan the sorted
    // intervals in both directions to find the closest free Y, even in a packed graph.
    val blocks = graph.nodes.map { other ->
        val h = heights[other.id] ?: CustomClockCompiler.estimatedHeightDp(other)
        Rect(other.x - width - 28f, other.y - height - 16f, other.x + width + 28f, other.y + h + 16f)
    }.sortedBy { it.top }
    val byBottom = blocks.sortedByDescending { it.bottom }
    val xs = buildSet {
        add(target.x)
        for (block in blocks) { add(block.left); add(block.right) }
    }
    var best = target
    var bestPan = Float.POSITIVE_INFINITY
    var bestDistance = Float.POSITIVE_INFINITY
    for (x in xs) {
        var down = target.y
        for (r in blocks) {
            if (x > r.left && x < r.right && down > r.top && down < r.bottom) down = r.bottom
        }
        var up = target.y
        for (r in byBottom) {
            if (x > r.left && x < r.right && up > r.top && up < r.bottom) up = r.top
        }
        val y = if (down - target.y <= target.y - up) down else up
        val delta = Offset(x, y) - target
        val travel = Offset((abs(delta.x) - roomX).coerceAtLeast(0f),
            (abs(delta.y) - roomY).coerceAtLeast(0f)).getDistanceSquared()
        val distance = delta.getDistanceSquared()
        if (travel < bestPan || (travel == bestPan && distance < bestDistance)) {
            best = Offset(x, y)
            bestPan = travel
            bestDistance = distance
        }
    }
    // If the visible area is full, reveal the new card with the smallest possible pan.
    val shift = best - target
    val allowed = Offset(shift.x.coerceIn(-roomX, roomX), shift.y.coerceIn(-roomY, roomY))
    val nextPan = if (bestPan == 0f && nextScale == scale) pan
        else viewport.center - (center + shift - allowed) * unit
    return BlueprintAddition(node.copy(x = best.x, y = best.y), nextPan, nextScale)
}

private fun newClockCard(type: ClockNodeType, graph: CustomClockGraph): ClockNode? {
    val existingIds = graph.nodes.map { it.id }.toSet()
    var idx = 1
    while ("${type.key}_$idx" in existingIds) idx++
    val id = "${type.key}_$idx"
    return when (type) {
        ClockNodeType.TIME -> ClockNode(id = id, type = type, format = "HH:mm", sizeDp = 13f, weight = 700)
        ClockNodeType.DATE -> ClockNode(id = id, type = type, format = "MM/dd", sizeDp = 8f, weight = 600, oyDp = 7f)
        ClockNodeType.WEEKDAY -> ClockNode(id = id, type = type, format = "EEE", sizeDp = 8f, weight = 650, oxDp = 28f, oyDp = 7f, colorHex = "#76C7FF")
        ClockNodeType.COUNTDOWN -> ClockNode(
            id = id, type = type, sizeDp = 8f, weight = 650,
            oxDp = if (CustomClockCompiler.compile(graph).layers.isEmpty()) 0f else 56f, colorHex = "#FF754F"
        )
        ClockNodeType.TEXT -> ClockNode(id = id, type = type, text = "·", sizeDp = 10f, weight = 750, oxDp = 24f, colorHex = "#FFB020")
        ClockNodeType.LUNAR, ClockNodeType.SOLAR_TERM, ClockNodeType.FESTIVAL -> {
            val index = graph.nodes.count { it.type == ClockNodeType.LUNAR ||
                it.type == ClockNodeType.SOLAR_TERM || it.type == ClockNodeType.FESTIVAL }
            ClockNode(id, type, format = "next", sizeDp = 8f, weight = 600,
                oxDp = if (graph.nodes.none { it.type.isPositionSource }) 0f else (50f + (index / 2) * 54f).coerceAtMost(120f),
                oyDp = if (index % 2 == 0) -5f else 5f, colorHex = "#FFE09B")
        }
        ClockNodeType.CPU_TEMP, ClockNodeType.BATTERY_TEMP, ClockNodeType.CPU_USAGE, ClockNodeType.GPU_USAGE,
        ClockNodeType.POWER, ClockNodeType.MEMORY_AVAILABLE, ClockNodeType.MEMORY_USAGE,
        ClockNodeType.CPU_FREQ, ClockNodeType.GPU_FREQ, ClockNodeType.REFRESH_RATE,
        ClockNodeType.PROGRESS, ClockNodeType.SPARKLINE -> {
            val index = graph.nodes.count { it.metric != null }
            val start = if (graph.nodes.any { it.type.isPositionSource && it.metric == null }) 52f else 0f
            val metric = type.metric
            val temp = metric?.isTemperature == true
            val chart = if (type == ClockNodeType.PROGRESS) {
                ClockChart.forMetric(ClockMetric.MEMORY_USAGE).copy(heightDp = 5f)
            } else ClockChart.DEFAULT
            ClockNode(
                id = id, type = type, format = if (type.metric != null && type.metric != ClockMetric.POWER) "label" else "value",
                sizeDp = 8f, weight = 650,
                oxDp = (start + (index / 2) * 46f).coerceAtMost(120f),
                oyDp = if (index % 2 == 0) -5f else 5f,
                colorHex = if (temp) "#FFB020" else "#7AF0C5",
                warning = if (metric != null && temp) ClockWarning(metric.defaultThreshold) else null,
                chart = if (type.isChart) chart else ClockChart.DEFAULT
            )
        }
        ClockNodeType.COLOR -> ClockNode(id = id, type = type, colorHex = "#FF5B6E")
        ClockNodeType.GRADIENT -> ClockNode(id = id, type = type, colorHex = "#7AF0C5", colorHex2 = "#72C4FF")
        ClockNodeType.SYSTEM_COLOR -> ClockNode(id = id, type = type)
        ClockNodeType.CHARGE_COLOR -> ClockNode(id = id, type = type, colorHex = "#38BDF8", chargeHex = "#34D399")
        ClockNodeType.FIRST_CHAR -> ClockNode(id = id, type = type, colorHex = "#FF5B6E")
        ClockNodeType.CHAR_TINT -> ClockNode(id = id, type = type, tintTarget = CharTintTarget.COLON, colorHex = "#9DB5E5")
        ClockNodeType.PILL -> ClockNode(id = id, type = type, colorHex = "#FF4D4F")
        ClockNodeType.OUTPUT -> null
    }
}
