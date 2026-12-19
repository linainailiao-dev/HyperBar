package com.hyperlyric.status.customclock.ui

import androidx.compose.ui.geometry.Offset
import com.hyperlyric.status.customclock.model.ClockEdge
import com.hyperlyric.status.customclock.model.ClockNode
import com.hyperlyric.status.customclock.model.ClockPortType
import com.hyperlyric.status.customclock.model.CustomClockCompiler
import com.hyperlyric.status.customclock.model.CustomClockConfig
import com.hyperlyric.status.customclock.model.CustomClockGraph
import kotlin.math.abs

internal const val BLUEPRINT_NODE_WIDTH_DP = 178f
internal const val HEADER_HEIGHT_DP = 29f
internal const val BODY_TOP_PAD_DP = 6f
internal const val PORT_ROW_HEIGHT_DP = 22f

internal data class BlueprintPort(
    val nodeId: String,
    val portId: String,
    val isOut: Boolean,
    val portType: ClockPortType
) {
    fun accepts(other: BlueprintPort): Boolean =
        isOut != other.isOut && nodeId != other.nodeId && portType == other.portType

    fun edgeTo(other: BlueprintPort): ClockEdge? {
        if (!accepts(other)) return null
        val from = if (isOut) this else other
        val to = if (isOut) other else this
        return ClockEdge(from.nodeId, from.portId, to.nodeId, to.portId)
    }
}

/** Retained by the canvas across edits. Never capture a composition-time graph here. */
internal fun blueprintConnector(
    onUpdate: ((CustomClockConfig) -> CustomClockConfig) -> Unit,
    onRejected: (String) -> Unit
): (ClockEdge) -> Unit = { edge ->
    onUpdate { current ->
        val graph = current.graph
        val next = CustomClockCompiler.connect(graph, edge.fromId, edge.fromPort, edge.toId, edge.toPort)
        when {
            next === graph -> current // Already connected.
            next != null -> current.copy(graph = next)
            else -> {
                val source = graph.nodeById(edge.fromId)?.type?.outputPort(edge.fromPort)
                val target = graph.nodeById(edge.toId)?.type?.inputPort(edge.toPort)
                onRejected(when {
                    source == null || target == null -> "节点或端口已变更，请重新连线"
                    source.type != target.type -> "请选择同色的图层或颜色端口"
                    else -> "这条连线会形成循环"
                })
                current
            }
        }
    }
}

internal data class PortLocation(val port: BlueprintPort, val worldDp: Offset)

internal fun portRowCenterDp(index: Int): Float =
    HEADER_HEIGHT_DP + BODY_TOP_PAD_DP + (index + 0.5f) * PORT_ROW_HEIGHT_DP

internal fun portWorldOffsetDp(
    node: ClockNode,
    sideIsOut: Boolean,
    portIndex: Int,
    dragDeltaDp: Offset = Offset.Zero
): Offset = Offset(
    x = node.x + dragDeltaDp.x + if (sideIsOut) BLUEPRINT_NODE_WIDTH_DP else 0f,
    y = node.y + dragDeltaDp.y + portRowCenterDp(portIndex)
)

internal fun blueprintPorts(graph: CustomClockGraph): List<PortLocation> = buildList {
    for (node in graph.nodes) {
        node.type.inputs.forEachIndexed { index, def ->
            add(PortLocation(BlueprintPort(node.id, def.id, false, def.type), portWorldOffsetDp(node, false, index)))
        }
        node.type.outputs.forEachIndexed { index, def ->
            add(PortLocation(BlueprintPort(node.id, def.id, true, def.type), portWorldOffsetDp(node, true, index)))
        }
    }
}

internal fun toBlueprintDp(pointPx: Offset, panPx: Offset, scale: Float, density: Float): Offset =
    (pointPx - panPx) / (scale * density).coerceAtLeast(0.01f)

/** Choose the closest socket, not the last overlapping child in Compose hit-test order. */
internal fun hitBlueprintPort(
    ports: List<PortLocation>,
    worldDp: Offset,
    scale: Float,
    start: BlueprintPort? = null,
    selectedNodeId: String? = null
): PortLocation? {
    val zoom = scale.coerceAtLeast(0.22f)
    // Keep small dots touchable, without stealing the header / delete button on zoomed-out cards.
    val radius = if (start == null) (19f / zoom).coerceIn(14f, 42f) else (29f / zoom).coerceIn(16f, 68f)
    var best: PortLocation? = null
    var bestSq = radius * radius
    for (candidate in ports) {
        val delta = worldDp - candidate.worldDp
        if (start == null && abs(delta.y) > 22f) continue
        val sq = delta.getDistanceSquared()
        if (sq > bestSq) continue
        if (sq == bestSq && best?.port?.nodeId == selectedNodeId && best != null) continue
        best = candidate
        bestSq = sq
    }
    // An incompatible dot immediately under the finger must not snap to the next row.
    return best?.takeIf { start == null || start.accepts(it.port) }
}
