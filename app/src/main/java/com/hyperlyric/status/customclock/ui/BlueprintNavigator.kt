package com.hyperlyric.status.customclock.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hyperlyric.status.customclock.model.ClockNode
import com.hyperlyric.status.customclock.model.ClockNodeCategory
import com.hyperlyric.status.customclock.model.ClockPortType
import com.hyperlyric.status.customclock.model.CustomClockCompiler
import com.hyperlyric.status.customclock.model.CustomClockGraph
import kotlin.math.roundToInt

/** Same unscaled world pixels as the wire layer. Keep this transform fixed until pointer-up. */
internal class NavigatorProjection(
    val origin: Offset, val ratio: Float,
    private val viewport: Rect, private val startPan: Offset, private val scale: Float
) {
    fun project(worldPx: Offset) = origin + worldPx * ratio
    fun frame(pan: Offset = startPan) = Rect(
        project((viewport.topLeft - pan) / scale), project((viewport.bottomRight - pan) / scale)
    )
    fun panTo(point: Offset) = viewport.center - (point - origin) * (scale / ratio)
    fun panBy(delta: Offset) = startPan - delta * (scale / ratio)
}

private fun ClockNode.mapHeight(heights: Map<String, Float>): Float =
    heights[id]?.takeIf { it.isFinite() && it > 0f } ?: CustomClockCompiler.estimatedHeightDp(this)

/** Fit the union, not just the cards: an entirely lost viewport must still be visible. */
internal fun navigatorProjection(
    graph: CustomClockGraph, heights: Map<String, Float>, viewport: Rect, pan: Offset,
    scale: Float, density: Float, area: Rect
): NavigatorProjection? {
    if (viewport.isEmpty || area.isEmpty || !scale.isFinite() || scale <= 0f ||
        !density.isFinite() || density <= 0f) return null
    val first = (viewport.topLeft - pan) / scale
    val last = (viewport.bottomRight - pan) / scale
    var left = first.x
    var top = first.y
    var right = last.x
    var bottom = last.y
    for (node in graph.nodes) {
        left = minOf(left, node.x * density)
        top = minOf(top, node.y * density)
        right = maxOf(right, (node.x + BLUEPRINT_NODE_WIDTH_DP) * density)
        bottom = maxOf(bottom, (node.y + node.mapHeight(heights)) * density)
    }
    val bounds = Rect(left, top, right, bottom)
    val ratio = minOf(area.width / bounds.width, area.height / bounds.height)
    if (!ratio.isFinite() || ratio <= 0f) return null
    return NavigatorProjection(area.center - bounds.center * ratio, ratio, viewport, pan, scale)
}

@Composable
internal fun BlueprintNavigator(
    graph: CustomClockGraph,
    heights: Map<String, Float>,
    viewport: Rect,
    pan: Offset,
    scale: Float,
    selectedNodeId: String?,
    fullscreen: Boolean,
    onPan: (Offset) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember(fullscreen) { mutableStateOf(fullscreen) }
    Surface(
        modifier = modifier, shape = RoundedCornerShape(12.dp), color = Color(0xED101928),
        contentColor = Color(0xFFE1EDFF), border = BorderStroke(1.dp, Color(0x4093C5FD))
    ) {
        Column {
            Row(
                Modifier.width(if (expanded) 148.dp else 76.dp).height(36.dp)
                    .clickable(role = Role.Button, onClickLabel = if (expanded) "收起" else "展开") {
                        expanded = !expanded
                    }.padding(horizontal = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("小地图", fontSize = 11.sp, maxLines = 1)
                if (expanded && scale.isFinite()) {
                    Text("${(scale * 100).roundToInt()}%", color = Color(0xFF93C5FD), fontSize = 11.sp)
                }
                Icon(if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null, modifier = Modifier.size(17.dp))
            }
            if (!expanded) return@Column

            val d = LocalDensity.current.density
            var size by remember { mutableStateOf(IntSize.Zero) }
            val inset = 8f * d
            val area = Rect(inset, inset, size.width - inset, size.height - inset)
            var frozen by remember { mutableStateOf<NavigatorProjection?>(null) }
            val map = frozen ?: navigatorProjection(graph, heights, viewport, pan, scale, d, area)
            val latestMap by rememberUpdatedState(map)
            val latestPanTo by rememberUpdatedState(onPan)
            val cards = remember(graph.nodes, selectedNodeId) { graph.nodes.sortedBy { it.id == selectedNodeId } }
            val wires = remember(graph, d) {
                val nodes = graph.nodes.associateBy { it.id }
                graph.edges.mapNotNull { edge ->
                    val from = nodes[edge.fromId] ?: return@mapNotNull null
                    val to = nodes[edge.toId] ?: return@mapNotNull null
                    val outIndex = from.type.outputs.indexOfFirst { it.id == edge.fromPort }
                    val inIndex = to.type.inputs.indexOfFirst { it.id == edge.toPort }
                    if (outIndex < 0 || inIndex < 0) return@mapNotNull null
                    val path = buildBlueprintWirePath(portWorldOffsetDp(from, true, outIndex) * d,
                        portWorldOffsetDp(to, false, inIndex) * d)
                    path to if (from.type.outputs[outIndex].type == ClockPortType.COLOR) ColorWireColor else LayerWireColor
                }
            }
            val height = (viewport.height / d - 36f).coerceIn(48f, 90f).dp
            Canvas(
                contentDescription = "点按小地图定位，拖动取景框平移蓝图",
                modifier = Modifier.size(148.dp, height).clipToBounds().onSizeChanged { size = it }
                    .pointerInput(viewport, scale, d, size) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            val start = latestMap ?: return@awaitEachGesture
                            down.consume()
                            val grabbed = start.frame().inflate(5.dp.toPx()).contains(down.position)
                            var moved = false
                            frozen = start
                            try {
                                while (true) {
                                    val change = awaitPointerEvent().changes.singleOrNull() ?: break
                                    if (change.id != down.id || change.isConsumed) break
                                    change.consume()
                                    val delta = change.position - down.position
                                    if (delta.getDistance() > viewConfiguration.touchSlop * 0.6f) moved = true
                                    if (moved && grabbed) latestPanTo(start.panBy(delta))
                                    if (!change.pressed) {
                                        if (!moved) latestPanTo(start.panTo(down.position))
                                        break
                                    }
                                }
                            } finally {
                                frozen = null
                            }
                        }
                    }
            ) {
                if (map == null) return@Canvas
                withTransform({
                    translate(map.origin.x, map.origin.y)
                    scale(map.ratio, map.ratio, pivot = Offset.Zero)
                }) {
                    val unit = d / map.ratio
                    for ((path, color) in wires) drawPath(path, color, style = Stroke(unit))
                    for (node in cards) {
                        val selected = node.id == selectedNodeId
                        val color = if (selected) Color(0xFFFFD166) else when (node.type.category) {
                            ClockNodeCategory.SOURCE -> Color(0xFF269E96)
                            ClockNodeCategory.COLOR -> Color(0xFFDB4160)
                            ClockNodeCategory.MODIFIER -> Color(0xFF9467E7)
                            ClockNodeCategory.OUTPUT -> Color(0xFF5187EF)
                        }
                        val width = maxOf(BLUEPRINT_NODE_WIDTH_DP * d, 2f * unit)
                        val heightPx = maxOf(node.mapHeight(heights) * d, 2f * unit)
                        drawRoundRect(color, Offset(node.x, node.y) * d, Size(width, heightPx), CornerRadius(2f * unit))
                    }
                }
                val frame = map.frame(pan)
                drawRect(Color(0x2393C5FD), frame.topLeft, frame.size)
                drawRect(Color(0xFFD6EDFF), frame.topLeft, frame.size, style = Stroke(1.5.dp.toPx()))
                if (maxOf(frame.width, frame.height) < 6.dp.toPx()) {
                    drawCircle(Color.White, 3.dp.toPx(), frame.center, style = Stroke(1.dp.toPx()))
                }
            }
        }
    }
}
