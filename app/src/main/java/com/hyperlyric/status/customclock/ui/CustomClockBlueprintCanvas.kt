package com.hyperlyric.status.customclock.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.hyperlyric.status.customclock.model.ClockBox
import com.hyperlyric.status.customclock.model.ClockDrag
import com.hyperlyric.status.customclock.model.CustomClockCompiler
import com.hyperlyric.status.customclock.model.ClockSnap
import com.hyperlyric.status.customclock.model.ClockEdge
import com.hyperlyric.status.customclock.model.ClockNode
import com.hyperlyric.status.customclock.model.ClockNodeCategory
import com.hyperlyric.status.customclock.model.ClockNodeType
import com.hyperlyric.status.customclock.model.ClockPortType
import com.hyperlyric.status.customclock.model.CustomClockFormatter
import com.hyperlyric.status.customclock.model.CustomClockGraph
import kotlin.math.max
import kotlin.math.roundToInt

private const val PORT_MARGIN_DP = 20f
private const val SOCKET_BOX_DP = 28f

internal val LayerWireColor = Color(0xFF2DD4BF)
internal val ColorWireColor = Color(0xFFFF5B6E)

private data class DragWireState(
    val start: PortLocation,
    val currentWorldDp: Offset,
    val snappedTarget: PortLocation? = null
)

private data class NodeDrag(val id: String, val motion: ClockDrag, val snap: ClockSnap = ClockSnap())

private fun categoryHeaderColor(cat: ClockNodeCategory): Color = when (cat) {
    ClockNodeCategory.SOURCE -> Color(0xFF0F766E)
    ClockNodeCategory.COLOR -> Color(0xFFBE123C)
    ClockNodeCategory.MODIFIER -> Color(0xFF6D28D9)
    ClockNodeCategory.OUTPUT -> Color(0xFF1D4ED8)
}

/**
 * Interactive infinite node-wire blueprint canvas adapted from `android思维导图`'s `MindMapCanvas` & `CardNode`:
 * - Viewport-level port hits and pinch, then card controls, then unclaimed canvas pan.
 * - Unrestricted 2D card dragging with transient drag offset (zero IPC/disk stalls mid-drag) and automatic
 *   2-finger yield so pinch-zoom works seamlessly even when a finger lands on a card.
 * - Real port drag-to-connect with immediate down-consume, live top-layer preview wire, and magnetic snap.
 */
@Composable
internal fun CustomClockBlueprintCanvas(
    graph: CustomClockGraph,
    panOffset: Offset,
    scale: Float,
    selectedNodeId: String?,
    selectedEdge: ClockEdge?,
    pendingWire: BlueprintPort?,
    chargingPreview: Boolean,
    nudgeStep: Float,
    snapEnabled: Boolean,
    fullscreen: Boolean,
    heights: MutableMap<String, Float>,
    onInteracting: (Boolean) -> Unit,
    onCanvasSize: (IntSize) -> Unit,
    onTransform: (centroid: Offset, panChange: Offset, zoomChange: Float) -> Unit,
    onSelectNode: (String?) -> Unit,
    onMoveNode: (String, Float, Float) -> Unit,
    onDeleteNode: (String) -> Unit,
    onPortTap: (BlueprintPort) -> Unit,
    onConnectPorts: (ClockEdge) -> Unit,
    onSelectEdge: (ClockEdge?) -> Unit,
    onDeleteEdge: (ClockEdge) -> Unit,
    onToggleChargingPreview: (Boolean) -> Unit,
    onNudgeNode: (nodeId: String, dx: Float, dy: Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val dens = LocalDensity.current.density
    val nodesById = graph.index.nodes
    val wirePath = remember { Path() }
    var dragWire by remember { mutableStateOf<DragWireState?>(null) }
    val nodeDrag = remember { ClockDragSession<NodeDrag>() }
    val draggingNodeId = nodeDrag.current?.id
    val alignment = nodeDrag.current?.snap ?: ClockSnap()
    val draggingDeltaDp = Offset(alignment.dx, alignment.dy)
    val currentOnInteracting by rememberUpdatedState(onInteracting)

    val currentGraph by rememberUpdatedState(graph)
    val currentNodesById by rememberUpdatedState(nodesById)
    val currentPan by rememberUpdatedState(panOffset)
    val currentScale by rememberUpdatedState(scale)
    val currentPending by rememberUpdatedState(pendingWire)
    val currentPorts by rememberUpdatedState(remember(graph.nodes) { blueprintPorts(graph) })
    val currentSelected by rememberUpdatedState(selectedNodeId)
    val currentOnTransform by rememberUpdatedState(onTransform)
    val currentOnSelectNode by rememberUpdatedState(onSelectNode)
    val currentOnSelectEdge by rememberUpdatedState(onSelectEdge)
    val currentOnMoveNode by rememberUpdatedState(onMoveNode)
    val currentOnConnect by rememberUpdatedState(onConnectPorts)
    val currentOnPortTap by rememberUpdatedState(onPortTap)

    fun dragDeltaFor(nodeId: String): Offset =
        if (draggingNodeId == nodeId) draggingDeltaDp else Offset.Zero

    Box(
        modifier = modifier
            .clipToBounds()
            .background(Color(0xFF101521))
            .onSizeChanged(onCanvasSize)
            .drawBehind {
                drawBlueprintDotGrid(panOffset, scale, Color(0x3098B2E6))
            }
            .pointerInput(dens) {
                awaitEachGesture {
                    // Hit-test once in untransformed viewport pixels, before card drag or parent scroll.
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (down.isConsumed) return@awaitEachGesture
                    val downPos = down.position
                    val downWorld = toBlueprintDp(downPos, currentPan, currentScale, dens)
                    val start = hitBlueprintPort(currentPorts, downWorld, currentScale, selectedNodeId = currentSelected)
                    var handledByChild = false
                    if (start != null) {
                        down.consume()
                        currentOnSelectEdge(null)
                        dragWire = DragWireState(start, start.worldDp)
                    } else {
                        handledByChild = awaitPointerEvent(PointerEventPass.Main).changes.any { it.isConsumed }
                    }
                    val slop = viewConfiguration.touchSlop * 0.65f
                    var moved = false
                    var multi = false
                    var interacting = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pressedCount = event.changes.count { it.pressed }
                            if (!interacting && (pressedCount >= 2 || event.changes.any {
                                    it.id == down.id && (it.position - downPos).getDistance() > slop
                                })) {
                                interacting = true
                                currentOnInteracting(true)
                            }
                            if (pressedCount >= 2) {
                                multi = true
                                dragWire = null
                                nodeDrag.finish(released = false)
                            }
                            if (multi) {
                                // A second finger cancels wiring, including when it starts on another card.
                                val focus = event.calculateCentroid(useCurrent = false)
                                if (pressedCount > 0 && focus != Offset.Unspecified) {
                                    currentOnTransform(focus, event.calculatePan(), event.calculateZoom())
                                }
                                event.changes.forEach { it.consume() }
                                if (pressedCount == 0) break
                                continue
                            }
                            if (start != null) {
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (change.isConsumed) break
                                change.consume()
                                if ((change.position - downPos).getDistance() > slop) moved = true
                                // Use the actual release position, not a delta accumulated from the dot centre.
                                val world = toBlueprintDp(change.position, currentPan, currentScale, dens)
                                val target = if (moved) hitBlueprintPort(
                                    currentPorts, world, currentScale, start.port, currentSelected
                                ) else null
                                if (!change.pressed) {
                                    if (!moved) currentOnPortTap(start.port)
                                    else if (target != null) start.port.edgeTo(target.port)?.let(currentOnConnect)
                                    break
                                }
                                if (moved) dragWire = DragWireState(start, world, target)
                                continue
                            }

                            // The normal pass lets card controls consume first. Keep observing for pinch.
                            val main = awaitPointerEvent(PointerEventPass.Main)
                            if (main.changes.any { it.isConsumed }) handledByChild = true
                            if (pressedCount == 0) break
                            if (handledByChild) continue
                            val change = main.changes.firstOrNull { it.id == down.id } ?: break
                            val total = change.position - downPos
                            if (!moved && total.getDistance() <= slop) continue
                            val delta = if (moved) change.positionChange() else total
                            moved = true
                            currentOnTransform(change.previousPosition, delta, 1f)
                            change.consume()
                        }
                    } finally {
                        if (interacting) currentOnInteracting(false)
                        dragWire = null
                    }
                    if (start == null && !moved && !multi && !handledByChild) {
                        if (currentPending != null) {
                            currentOnSelectNode(null)
                        } else {
                            // Bézier control distances are clamped in raw px by the drawing code.
                            val pointPx = downWorld * dens
                            var bestDist = 14f * dens / currentScale
                            var hitEdge: ClockEdge? = null
                            for (e in currentGraph.edges) {
                                val fn = currentNodesById[e.fromId] ?: continue
                                val tn = currentNodesById[e.toId] ?: continue
                                val fi = fn.type.outputs.indexOfFirst { it.id == e.fromPort }
                                val ti = tn.type.inputs.indexOfFirst { it.id == e.toPort }
                                if (fi < 0 || ti < 0) continue
                                val a = portWorldOffsetDp(fn, true, fi) * dens
                                val b = portWorldOffsetDp(tn, false, ti) * dens
                                val distance = distanceToBlueprintWire(pointPx, a, b)
                                if (distance < bestDist) {
                                    bestDist = distance
                                    hitEdge = e
                                }
                            }
                            currentOnSelectEdge(hitEdge)
                            if (hitEdge == null) currentOnSelectNode(null)
                        }
                    }
                }
            }
    ) {
        // Wires layer (world transform matching android思维导图)
        Canvas(modifier = Modifier.fillMaxSize()) {
            val d = density
            val baseStroke = 2.6f * d
            val selStroke = 4.2f * d
            val haloStroke = 9f * d
            val dash = PathEffect.dashPathEffect(floatArrayOf(6f * d, 5f * d))
            withTransform({
                translate(left = panOffset.x, top = panOffset.y)
                scale(scaleX = scale, scaleY = scale, pivot = Offset.Zero)
            }) {
                for (edge in graph.edges) {
                    val fn = nodesById[edge.fromId] ?: continue
                    val tn = nodesById[edge.toId] ?: continue
                    val outDef = fn.type.outputs
                    val inDef = tn.type.inputs
                    val fi = outDef.indexOfFirst { it.id == edge.fromPort }
                    val ti = inDef.indexOfFirst { it.id == edge.toPort }
                    if (fi < 0 || ti < 0) continue
                    val start = portWorldOffsetDp(fn, sideIsOut = true, portIndex = fi, dragDeltaDp = dragDeltaFor(fn.id)) * d
                    val end = portWorldOffsetDp(tn, sideIsOut = false, portIndex = ti, dragDeltaDp = dragDeltaFor(tn.id)) * d
                    val color = if (outDef[fi].type == ClockPortType.COLOR) ColorWireColor else LayerWireColor
                    val isSel = edge == selectedEdge
                    val isRelated = selectedNodeId != null && (edge.fromId == selectedNodeId || edge.toId == selectedNodeId)
                    buildBlueprintWirePath(start, end, wirePath)
                    if (isSel || isRelated) {
                        drawPath(
                            path = wirePath,
                            color = (if (isSel) Color(0xFFFFD166) else color).copy(alpha = 0.25f),
                            style = Stroke(width = haloStroke, cap = StrokeCap.Round)
                        )
                    }
                    drawPath(
                        path = wirePath,
                        color = if (isSel) Color(0xFFFFD166) else color,
                        style = Stroke(
                            width = if (isSel) selStroke else baseStroke,
                            cap = StrokeCap.Round,
                            pathEffect = if (isSel) dash else null
                        )
                    )
                }
            }
        }

        // World-transformed Node layer
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    translationX = panOffset.x
                    translationY = panOffset.y
                    scaleX = scale
                    scaleY = scale
                }
        ) {
            graph.nodes.forEach { node ->
                key(node.id) {
                    val liveDelta = dragDeltaFor(node.id)
                    BlueprintNodeCard(
                        node = node,
                        dragDeltaDp = liveDelta,
                        scale = scale,
                        selected = node.id == selectedNodeId,
                        dragging = node.id == draggingNodeId,
                        pendingWire = pendingWire,
                        dragWire = dragWire,
                        chargingPreview = chargingPreview,
                        nudgeStep = nudgeStep,
                        onHeight = { heights[node.id] = it },
                        onSelect = {
                            onSelectEdge(null)
                            onSelectNode(node.id)
                        },
                        onStartNodeDrag = {
                            onSelectEdge(null)
                            onSelectNode(node.id)
                            val bounds = graph.nodes.map { item ->
                                ClockBox(item.id, item.x, item.y, item.x + BLUEPRINT_NODE_WIDTH_DP,
                                    item.y + (heights[item.id] ?: CustomClockCompiler.estimatedHeightDp(item)))
                            }
                            val motion = ClockDrag(bounds.first { it.id == node.id }, bounds,
                                if (snapEnabled) 4f / scale else 0f)
                            nodeDrag.current = NodeDrag(node.id, motion)
                        },
                        onMoveNodeDrag = { dxDp, dyDp ->
                            val active = nodeDrag.current
                            if (active?.id == node.id) {
                                nodeDrag.current = active.copy(snap = active.motion.move(dxDp, dyDp))
                            }
                        },
                        onEndNodeDrag = { released ->
                            if (nodeDrag.current?.id == node.id) {
                                val committed = nodeDrag.finish(released)?.snap
                                if (committed != null && (committed.dx != 0f || committed.dy != 0f)) {
                                    currentOnMoveNode(node.id, committed.dx, committed.dy)
                                }
                            }
                        },
                        onDelete = { onDeleteNode(node.id) },
                        onToggleCharging = onToggleChargingPreview,
                        onNudge = { dx, dy -> onNudgeNode(node.id, dx, dy) }
                    )
                }
            }

            // Midpoint disconnect chip when a wire is selected
            if (selectedEdge != null) {
                val fn = nodesById[selectedEdge.fromId]
                val tn = nodesById[selectedEdge.toId]
                val fi = fn?.type?.outputs?.indexOfFirst { it.id == selectedEdge.fromPort } ?: -1
                val ti = tn?.type?.inputs?.indexOfFirst { it.id == selectedEdge.toPort } ?: -1
                if (fn != null && tn != null && fi >= 0 && ti >= 0) {
                    val midDp = blueprintWireMidpoint(
                        portWorldOffsetDp(fn, sideIsOut = true, portIndex = fi, dragDeltaDp = dragDeltaFor(fn.id)),
                        portWorldOffsetDp(tn, sideIsOut = false, portIndex = ti, dragDeltaDp = dragDeltaFor(tn.id))
                    )
                    Surface(
                        color = Color(0xFFE5484D),
                        shape = RoundedCornerShape(99.dp),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                        shadowElevation = 6.dp,
                        modifier = Modifier
                            .zIndex(40f)
                            .wrapContentSize(align = Alignment.TopStart, unbounded = true)
                            .offset {
                                IntOffset(
                                    ((midDp.x - 32f) * dens).roundToInt(),
                                    ((midDp.y - 12f) * dens).roundToInt()
                                )
                            }
                            .clickable { onDeleteEdge(selectedEdge) }
                    ) {
                        Text(
                            text = "× 断开",
                            color = Color.White,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }

        if (draggingNodeId != null) {
            Canvas(Modifier.fillMaxSize().zIndex(40f)) {
                alignment.guideX?.let {
                    val x = panOffset.x + it * density * scale
                    drawLine(LayerWireColor, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                }
                alignment.guideY?.let {
                    val y = panOffset.y + it * density * scale
                    drawLine(LayerWireColor, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                }
            }
        }

        // Top overlay canvas so the active dragged wire always floats crisply above node cards.
        dragWire?.let { dw ->
            Canvas(modifier = Modifier.fillMaxSize().zIndex(50f)) {
                val d = density
                val dash = PathEffect.dashPathEffect(floatArrayOf(6f * d, 5f * d))
                withTransform({
                    translate(left = panOffset.x, top = panOffset.y)
                    scale(scaleX = scale, scaleY = scale, pivot = Offset.Zero)
                }) {
                    val endWorld = dw.snappedTarget?.worldDp ?: dw.currentWorldDp
                    val startPx = (if (dw.start.port.isOut) dw.start.worldDp else endWorld) * d
                    val endPx = (if (dw.start.port.isOut) endWorld else dw.start.worldDp) * d
                    val wireColor = if (dw.start.port.portType == ClockPortType.COLOR) ColorWireColor else LayerWireColor
                    buildBlueprintWirePath(startPx, endPx, wirePath)
                    drawPath(
                        path = wirePath,
                        color = (if (dw.snappedTarget != null) Color(0xFFFFD166) else wireColor).copy(alpha = 0.30f),
                        style = Stroke(width = 9f * d, cap = StrokeCap.Round)
                    )
                    drawPath(
                        path = wirePath,
                        color = if (dw.snappedTarget != null) Color(0xFFFFD166) else wireColor,
                        style = Stroke(
                            width = 3.4f * d,
                            cap = StrokeCap.Round,
                            pathEffect = if (dw.snappedTarget != null) null else dash
                        )
                    )
                }
            }
        }

        // Bottom canvas hint / wiring state pill
        Surface(
            color = Color(0xB80A0F1A),
            shape = RoundedCornerShape(99.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
            modifier = Modifier
                .align(if (fullscreen) Alignment.BottomCenter else Alignment.BottomStart)
                .padding(
                    start = if (fullscreen) 76.dp else 8.dp, end = 74.dp,
                    bottom = if (!fullscreen) 10.dp else if (selectedNodeId == null) 22.dp else 80.dp
                )
        ) {
            val activeSnap = dragWire?.snappedTarget != null
            Text(
                text = when {
                    activeSnap -> "松手即可完成连线"
                    dragWire != null -> "拖向亮起的圆点松手连线"
                    pendingWire != null -> "点另一端同色圆点连接 · 点空白取消"
                    fullscreen -> "拖空白平移 · 双指缩放"
                    else -> "按住圆点拖线 · 拖空白平移 · 双指缩放"
                },
                fontSize = 10.sp,
                maxLines = if (fullscreen) 2 else 1,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 13.sp,
                color = when {
                    activeSnap -> Color(0xFFFFE066)
                    dragWire != null || pendingWire != null -> Color(0xFF93C5FD)
                    else -> Color(0xDCE6F0FF)
                },
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun BlueprintNodeCard(
    node: ClockNode,
    dragDeltaDp: Offset,
    scale: Float,
    selected: Boolean,
    dragging: Boolean,
    pendingWire: BlueprintPort?,
    dragWire: DragWireState?,
    chargingPreview: Boolean,
    nudgeStep: Float,
    onHeight: (Float) -> Unit,
    onSelect: () -> Unit,
    onStartNodeDrag: () -> Unit,
    onMoveNodeDrag: (Float, Float) -> Unit,
    onEndNodeDrag: (released: Boolean) -> Unit,
    onDelete: () -> Unit,
    onToggleCharging: (Boolean) -> Unit,
    onNudge: (Float, Float) -> Unit
) {
    val dens = LocalDensity.current.density
    val marginPx = PORT_MARGIN_DP * dens
    val headerColor = categoryHeaderColor(node.type.category)
    val rows = max(node.type.inputs.size, node.type.outputs.size)

    val currentScale by rememberUpdatedState(scale)
    val currentDragWire by rememberUpdatedState(dragWire)
    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentOnStartDrag by rememberUpdatedState(onStartNodeDrag)
    val currentOnMoveDrag by rememberUpdatedState(onMoveNodeDrag)
    val currentOnEndDrag by rememberUpdatedState(onEndNodeDrag)

    Box(
        modifier = Modifier
            .zIndex(if (dragging) 15f else if (selected) 10f else 4f)
            .wrapContentSize(align = Alignment.TopStart, unbounded = true)
            .offset {
                IntOffset(
                    ((node.x + dragDeltaDp.x) * dens - marginPx).roundToInt(),
                    ((node.y + dragDeltaDp.y) * dens).roundToInt()
                )
            }
            .width((BLUEPRINT_NODE_WIDTH_DP + PORT_MARGIN_DP * 2f).dp)
    ) {
        // Card surface with smooth single-finger drag + tap; yields cleanly to 2-finger canvas pinch-zoom.
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = Color(0xF0181F2E),
            border = BorderStroke(
                width = if (selected || dragging) 2.dp else 1.dp,
                color = if (selected || dragging) Color(0xFF60A5FA) else Color.White.copy(alpha = 0.14f)
            ),
            shadowElevation = if (selected || dragging) 10.dp else 4.dp,
            modifier = Modifier
                .padding(horizontal = PORT_MARGIN_DP.dp)
                .width(BLUEPRINT_NODE_WIDTH_DP.dp)
                .onSizeChanged { onHeight(it.height / dens) }
                .pointerInput(node.id, dens) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (down.isConsumed || currentDragWire != null) return@awaitEachGesture
                        val touchSlop = viewConfiguration.touchSlop
                        val dragSlop = touchSlop * 0.55f
                        var dragStarted = false
                        var totalPan = Offset.Zero
                        var released = false
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                // A pinch, a substituted pointer or a consumed change cancels the card.
                                val change = event.changes.singleOrNull() ?: break
                                if (change.id != down.id || change.isConsumed || currentDragWire != null) break
                                if (change.changedToUp()) {
                                    released = true
                                    if (!dragStarted) currentOnSelect()
                                    change.consume()
                                    break
                                }
                                if (!change.pressed) break
                                val delta = change.positionChange()
                                val movement = if (dragStarted) delta else {
                                    totalPan += delta
                                    if (totalPan.getDistance() * currentScale.coerceAtLeast(0.05f) <= dragSlop) {
                                        if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.isConsumed }) break
                                        continue
                                    }
                                    dragStarted = true
                                    currentOnStartDrag()
                                    totalPan
                                }
                                if (movement != Offset.Zero) {
                                    val d = dens.coerceAtLeast(1f)
                                    currentOnMoveDrag(movement.x / d, movement.y / d)
                                }
                                change.consume()
                            }
                        } finally {
                            if (dragStarted) currentOnEndDrag(released)
                        }
                    }
                }
        ) {
            Column {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(HEADER_HEIGHT_DP.dp)
                        .background(headerColor.copy(alpha = 0.92f))
                        .padding(start = 10.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = node.type.cardTitle,
                        color = Color.White,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (node.type != ClockNodeType.OUTPUT) {
                        Box(
                            modifier = Modifier
                                .size(19.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(Color.Black.copy(alpha = 0.22f))
                                .clickable(onClick = onDelete),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "删除",
                                tint = Color.White,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }

                // Body
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = BODY_TOP_PAD_DP.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(0.dp)
                ) {
                    for (i in 0 until rows) {
                        val inp = node.type.inputs.getOrNull(i)
                        val out = node.type.outputs.getOrNull(i)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(PORT_ROW_HEIGHT_DP.dp)
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = inp?.label.orEmpty(),
                                color = Color(0xFFB3C0DC),
                                fontSize = 10.sp
                            )
                            Text(
                                text = out?.label.orEmpty(),
                                color = Color(0xFFB3C0DC),
                                fontSize = 10.sp
                            )
                        }
                    }

                    // Compact node summary + inline micro-nudge for source cards
                    NodeCompactSummary(
                        node = node,
                        chargingPreview = chargingPreview,
                        nudgeStep = nudgeStep,
                        onToggleCharging = onToggleCharging,
                        onNudge = { dx, dy ->
                            onSelect()
                            onNudge(dx, dy)
                        }
                    )
                }
            }
        }

        // Visual dots only. One viewport-level handler owns all overlapping touch targets.
        val active = dragWire?.start?.port ?: pendingWire
        for (side in 0..1) {
            val isOut = side == 1
            val ports = if (isOut) node.type.outputs else node.type.inputs
            ports.forEachIndexed { index, def ->
                val port = BlueprintPort(node.id, def.id, isOut, def.type)
                val snapped = dragWire?.snappedTarget?.port == port
                val highlighted = snapped || active == port || active?.accepts(port) == true
                val inset = PORT_MARGIN_DP - SOCKET_BOX_DP / 2f
                PortSocket(
                    color = if (def.type == ClockPortType.COLOR) ColorWireColor else LayerWireColor,
                    highlighted = highlighted,
                    snapped = snapped,
                    dimmed = active != null && !highlighted,
                    modifier = Modifier
                        .align(if (isOut) Alignment.TopEnd else Alignment.TopStart)
                        .offset(
                            x = (if (isOut) -inset else inset).dp,
                            y = (portRowCenterDp(index) - SOCKET_BOX_DP / 2f).dp
                        )
                )
            }
        }
    }
}

@Composable
private fun PortSocket(
    color: Color,
    highlighted: Boolean,
    snapped: Boolean,
    dimmed: Boolean,
    modifier: Modifier
) {
    Box(
        modifier = modifier
            .size(SOCKET_BOX_DP.dp)
            .zIndex(if (snapped) 30f else 20f),
        contentAlignment = Alignment.Center
    ) {
        if (highlighted) {
            val haloSize = if (snapped) 26.dp else 21.dp
            val haloColor = if (snapped) Color(0x88FFD166) else Color(0x6660A5FA)
            val borderColor = if (snapped) Color(0xFFFFE066) else Color(0xFF93C5FD)
            Box(
                modifier = Modifier
                    .size(haloSize)
                    .clip(CircleShape)
                    .background(haloColor)
                    .border(1.8.dp, borderColor, CircleShape)
            )
        }
        Box(
            modifier = Modifier
                .size(if (snapped) 15.dp else 13.5.dp)
                .clip(CircleShape)
                .background(if (dimmed) color.copy(alpha = 0.28f) else color)
                .border(2.dp, Color(0xFF0E131D), CircleShape)
        )
    }
}

@Composable
private fun NodeCompactSummary(
    node: ClockNode,
    chargingPreview: Boolean,
    nudgeStep: Float,
    onToggleCharging: (Boolean) -> Unit,
    onNudge: (Float, Float) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 9.dp, end = 9.dp, top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        when (node.type) {
            ClockNodeType.TIME, ClockNodeType.DATE, ClockNodeType.COUNTDOWN, ClockNodeType.TEXT, ClockNodeType.WEEKDAY,
            ClockNodeType.CPU_TEMP, ClockNodeType.BATTERY_TEMP, ClockNodeType.CPU_USAGE, ClockNodeType.GPU_USAGE,
            ClockNodeType.POWER, ClockNodeType.MEMORY_AVAILABLE, ClockNodeType.MEMORY_USAGE,
            ClockNodeType.CPU_FREQ, ClockNodeType.GPU_FREQ, ClockNodeType.REFRESH_RATE,
            ClockNodeType.LUNAR, ClockNodeType.SOLAR_TERM, ClockNodeType.FESTIVAL,
            ClockNodeType.PROGRESS, ClockNodeType.SPARKLINE -> {
                val desc = when (node.type) {
                    ClockNodeType.TEXT -> "\"${node.text}\""
                    ClockNodeType.COUNTDOWN -> "${node.countdown.title} · ${node.countdown.style.label}"
                    ClockNodeType.WEEKDAY -> "${node.format} · ${node.locale.label}"
                    ClockNodeType.LUNAR -> "农历月日"
                    ClockNodeType.SOLAR_TERM, ClockNodeType.FESTIVAL -> if (node.format == "today") "仅当天" else "当天或倒数"
                    ClockNodeType.PROGRESS, ClockNodeType.SPARKLINE ->
                        "${node.chart.metric.label} · ${node.chart.widthDp}×${node.chart.heightDp}dp"
                    else -> node.type.metric?.let { it.format(it.example, node.format) + " · 示例" } ?: node.format
                }
                Text(
                    text = buildString {
                        if (node.locked) append("已锁定 · ")
                        if (node.groupId.isNotEmpty()) append("已编组 · ")
                        if (node.visibility != com.hyperlyric.status.customclock.model.ClockVisibility.ALWAYS) append("${node.visibility.label} · ")
                        append(desc)
                        if (node.type != ClockNodeType.PROGRESS && node.type != ClockNodeType.SPARKLINE) append(" · ${node.sizeDp}dp  ${node.weight}")
                    },
                    color = Color(0xFFE4ECFF),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "x:${node.oxDp}  y:${node.oyDp}  (${node.anchor.label})",
                    color = Color(0xFF93A3C4),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    listOf(
                        "←" to Offset(-nudgeStep, 0f),
                        "↑" to Offset(0f, -nudgeStep),
                        "↓" to Offset(0f, nudgeStep),
                        "→" to Offset(nudgeStep, 0f)
                    ).forEach { (sym, delta) ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(21.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(Color.White.copy(alpha = 0.08f))
                                .border(0.8.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(5.dp))
                                .clickable(enabled = !node.locked) { onNudge(delta.x, delta.y) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(sym, color = Color(0xFFE8F0FF), fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            ClockNodeType.COLOR -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(Color(CustomClockFormatter.parseHexColor(node.colorHex)))
                            .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(5.dp))
                    )
                    Text(node.colorHex.uppercase(), color = Color(0xFFE4ECFF), fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                }
            }
            ClockNodeType.GRADIENT -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(14.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    Color(CustomClockFormatter.parseHexColor(node.colorHex)),
                                    Color(CustomClockFormatter.parseHexColor(node.colorHex2))
                                )
                            )
                        )
                        .border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(5.dp))
                )
            }
            ClockNodeType.SYSTEM_COLOR -> {
                Text("随壁纸自动黑/白", color = Color(0xFF93A3C4), fontSize = 9.5.sp)
            }
            ClockNodeType.CHARGE_COLOR -> {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (chargingPreview) Color(0x3334D399) else Color.White.copy(alpha = 0.08f))
                        .clickable { onToggleCharging(!chargingPreview) }
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = if (chargingPreview) "⚡ 预览充电中" else "预览：未充电",
                        color = if (chargingPreview) Color(0xFF6EE7B7) else Color(0xFFCBD5E1),
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            ClockNodeType.FIRST_CHAR -> {
                Text(
                    "前 ${node.firstCharCount} 字 · ${"%.2f".format(node.firstCharScale)}× · ${node.firstCharWeight}",
                    color = Color(0xFFE4ECFF),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.5.sp
                )
            }
            ClockNodeType.CHAR_TINT -> {
                Text(
                    "目标：${node.tintTarget.label}",
                    color = Color(0xFFE4ECFF),
                    fontSize = 9.5.sp
                )
            }
            ClockNodeType.PILL -> {
                Text(
                    "圆角 ${node.pillRadiusDp} · 边距 ${node.pillPadXDp}",
                    color = Color(0xFFE4ECFF),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.5.sp
                )
            }
            ClockNodeType.OUTPUT -> {
                val wLabel = if (node.autoWidth) "自动贴合宽" else "固定 ${node.widthDp.roundToInt()}dp"
                Text(
                    "$wLabel · ${"%.2f".format(node.scale)}× · ${node.align.label}对齐",
                    color = Color(0xFFE4ECFF),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.5.sp
                )
            }
        }
    }
}
