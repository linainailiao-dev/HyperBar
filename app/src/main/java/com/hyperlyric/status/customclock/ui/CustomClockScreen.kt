package com.hyperlyric.status.customclock.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color as AndroidColor
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import com.hyperlyric.status.common.config.ConfigRepository
import com.hyperlyric.status.common.ui.Md3Switch
import com.hyperlyric.status.customclock.model.CharTintTarget
import com.hyperlyric.status.customclock.model.ClockAnchor
import com.hyperlyric.status.customclock.model.ClockEdge
import com.hyperlyric.status.customclock.model.moveComponent
import com.hyperlyric.status.customclock.model.ClockNode
import com.hyperlyric.status.customclock.model.ClockReadings
import com.hyperlyric.status.customclock.model.ClockNodeType
import com.hyperlyric.status.customclock.model.CompiledClockConfig
import com.hyperlyric.status.customclock.model.CustomClockCompiler
import com.hyperlyric.status.customclock.model.CustomClockConfig
import com.hyperlyric.status.customclock.model.CustomClockFormatter
import com.hyperlyric.status.customclock.model.CustomClockGraph
import com.hyperlyric.status.customclock.model.CustomClockPresets
import com.hyperlyric.status.customclock.project.ClockEditHistory
import com.hyperlyric.status.customclock.project.ClockProject
import com.hyperlyric.status.customclock.project.ClockProjectTransfer
import com.hyperlyric.status.customclock.model.WeekdayLocale
import com.hyperlyric.status.customclock.model.roundHalf
import com.hyperlyric.status.customclock.renderer.CustomClockDrawable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val COLOR_SWATCHES = listOf(
    "#FFFFFF", "#151922", "#FF5B6E", "#FF4D4F", "#FFB020", "#FFE066",
    "#34D399", "#7AF0C5", "#38BDF8", "#76C7FF", "#2F7BFF", "#A78BFA", "#FF8FA3"
)

/** Observe without consuming: drag, pinch and slider recognizers keep first refusal. */
private class EditGestures {
    private var serial = 0L
    var current: Long? = null
        private set

    fun watch() = Modifier.pointerInput(this) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            current = ++serial
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                } while (event.changes.any { it.pressed })
            } finally { current = null }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ClockProjectEditor(
    project: ClockProject,
    live: Boolean,
    repository: ConfigRepository,
    onDraft: (CustomClockGraph) -> Unit,
    onSave: (CustomClockGraph, Boolean) -> Unit,
    onFullscreenChanged: (Boolean) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val dens = LocalDensity.current.density
    var history by remember { mutableStateOf(ClockEditHistory(project.draft ?: project.graph)) }
    val graph = history.graph
    val dirty = graph != project.graph
    // Pointer previews are observed separately, never inserted into history or the auto-draft.
    val dragPreview = remember { mutableStateOf<ClockNode?>(null) }
    if (live) {
        val scope = rememberCoroutineScope()
        LifecycleStartEffect(repository, project.id) {
            val preview = repository.clockPreview(project.id)
            val job = scope.launch {
                snapshotFlow { history.graph to dragPreview.value }.conflate().collect {
                    // Sample the latest pointer at most 25 times/s. Unlike debounce, ongoing
                    // drags are visible; releasing, cancelling or undoing sends the final state.
                    preview.update(history.graph, dragPreview.value)
                    delay(40L)
                }
            }
            onStopOrDispose {
                job.cancel()
                preview.restore()
            }
        }
    }
    val gestures = remember { EditGestures() }
    val onUpdate: ((CustomClockConfig) -> CustomClockConfig) -> Unit = remember {
        { transform ->
            val current = CustomClockConfig(presetId = project.id, graph = history.graph)
            history = history.edit(transform(current).graph, gestures.current)
        }
    }
    var blueprint by rememberSaveable { mutableStateOf(graph.edges.isEmpty()) }
    var leaving by remember { mutableStateOf(false) }
    fun exit() {
        if (history.graph != project.graph) {
            leaving = true
        } else {
            // Undo may have brought us back to the saved state inside the debounce window.
            onDraft(history.graph)
            onBack()
        }
    }
    BackHandler { exit() }

    // Flush the last edit when leaving the app, not just after the debounce interval.
    val latestDraft by rememberUpdatedState(onDraft)
    LaunchedEffect(graph, project.graph, leaving) {
        if (!leaving && (project.draft ?: project.graph) != graph) {
            delay(400)
            if (!leaving) latestDraft(graph)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (!leaving) latestDraft(history.graph) }
    if (leaving) {
        AlertDialog(
            onDismissRequest = { leaving = false },
            title = { Text("离开编辑器？") },
            text = {
                Text(if (live) "保存会更新状态栏。保留草稿或放弃修改会恢复上次应用的时钟。"
                    else "保留草稿后，下次编辑会从这里继续。保存不会切换状态栏时钟。")
            },
            confirmButton = { TextButton(onClick = { onDraft(history.graph); onBack() }) { Text("保留草稿") } },
            dismissButton = {
                TextButton(onClick = { onDraft(project.graph); onBack() }) {
                    Text("放弃修改", color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = { onSave(history.graph, false); onBack() }) { Text("保存") }
            }
        )
    }

    var selectedNodeId by remember {
        mutableStateOf(
            graph.nodes.firstOrNull { it.type == ClockNodeType.TIME }?.id
                ?: graph.nodes.firstOrNull { it.type.isPositionSource }?.id
        )
    }
    var selectedEdge by remember { mutableStateOf<ClockEdge?>(null) }
    var pendingWire by remember { mutableStateOf<BlueprintPort?>(null) }
    val preset = CustomClockPresets.byId(project.templateId)
    var wallpaper by remember { mutableStateOf(if (preset.previewDark) PreviewWallpaper.DARK else PreviewWallpaper.LIGHT) }
    var chargeOverride by remember { mutableStateOf<Boolean?>(null) }
    var showLyric by remember { mutableStateOf(true) }
    var nudgeStep by remember { mutableFloatStateOf(0.5f) }
    var snapEnabled by rememberSaveable { mutableStateOf(true) }

    var isFullscreen by remember { mutableStateOf(false) }
    var stageOpen by rememberSaveable { mutableStateOf(true) }
    var showLibrary by remember { mutableStateOf(false) }
    var libraryTab by rememberSaveable { mutableStateOf(ClockCardTab.BASIC) }
    val heights = remember { mutableStateMapOf<String, Float>() }
    var showInspectorSheet by remember { mutableStateOf(false) }
    var showJsonDialog by remember { mutableStateOf(false) }

    // Blueprint viewport camera state (adapted from android思维导图)
    var canvasSize by remember(isFullscreen) { mutableStateOf(IntSize.Zero) }
    var panOffset by remember { mutableStateOf(Offset(20f, 16f)) }
    var bpScale by remember { mutableFloatStateOf(0.58f) }

    // Remember initial positions per node ID for one-tap reset
    val initPositions = remember {
        mutableStateMapOf<String, Pair<Float, Float>>().apply {
            graph.nodes.filter { it.type.isPositionSource }.forEach { put(it.id, it.oxDp to it.oyDp) }
        }
    }

    val (compiled, readings) = rememberClockPreview(graph, chargeOverride)
    val chargingPreview = chargeOverride ?: readings.charging
    val clock = rememberClockTime(compiled.tickPeriodMs)

    BackHandler(enabled = isFullscreen && !showLibrary) {
        isFullscreen = false
    }

    fun fitBlueprint(target: CustomClockGraph = graph, sizeOverride: IntSize = canvasSize, fullscreen: Boolean = isFullscreen) {
        if (sizeOverride == IntSize.Zero || target.nodes.isEmpty()) return
        val minX = target.nodes.minOf { it.x }
        val minY = target.nodes.minOf { it.y }
        val maxX = target.nodes.maxOf { it.x + BLUEPRINT_NODE_WIDTH_DP }
        val maxY = target.nodes.maxOf { it.y + (heights[it.id] ?: CustomClockCompiler.estimatedHeightDp(it)) }
        val worldW = max(120f, maxX - minX) * dens
        val worldH = max(120f, maxY - minY) * dens
        val viewport = blueprintViewport(sizeOverride, dens, fullscreen)
        val fitScale = min(viewport.width / worldW, viewport.height / worldH).coerceIn(0.22f, 1.05f)
        bpScale = fitScale
        panOffset = Offset(
            x = viewport.center.x - (minX * dens + worldW / 2f) * fitScale,
            y = viewport.center.y - (minY * dens + worldH / 2f) * fitScale
        )
    }

    fun mutateNode(nodeId: String, transform: (ClockNode) -> ClockNode) {
        onUpdate { cfg ->
            cfg.copy(
                graph = cfg.graph.copy(
                    nodes = cfg.graph.nodes.map { if (it.id == nodeId) transform(it).normalized() else it }
                )
            )
        }
    }

    fun moveNode(nodeId: String, x: Float, y: Float) {
        onUpdate { cfg -> cfg.copy(graph = cfg.graph.moveComponent(nodeId, x, y)) }
    }

    fun nudgeNode(nodeId: String, dxDp: Float, dyDp: Float) {
        val node = history.graph.nodeById(nodeId) ?: return
        moveNode(nodeId, node.oxDp + dxDp, node.oyDp + dyDp)
    }

    val connectPorts = remember(onUpdate, context) {
        val submit = blueprintConnector(onUpdate) { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
        val connect: (ClockEdge) -> Unit = { edge ->
            pendingWire = null
            selectedEdge = null
            submit(edge)
        }
        connect
    }

    fun arrangeBlueprint() {
        val arranged = CustomClockCompiler.autoLayout(graph) { node ->
            heights[node.id] ?: CustomClockCompiler.estimatedHeightDp(node)
        }
        onUpdate { it.copy(graph = arranged) }
        fitBlueprint(arranged)
    }

    fun addNode(type: ClockNodeType, keepOpen: Boolean): Boolean {
        if (canvasSize == IntSize.Zero) return false
        if (history.graph.nodes.size >= ClockProjectTransfer.MAX_NODES) {
            Toast.makeText(context, "每张蓝图最多 ${ClockProjectTransfer.MAX_NODES} 个节点", Toast.LENGTH_SHORT).show()
            return false
        }
        val oldGraph = history.graph
        val viewport = blueprintViewport(canvasSize, dens, isFullscreen)
        // Allocate from the current editing snapshot, not a potentially stale recomposition.
        onUpdate { cfg ->
            val addition = planBlueprintAddition(type, cfg.graph, heights, viewport, panOffset, bpScale, dens)
                ?: return@onUpdate cfg
            val node = addition.node
            if (type.isPositionSource) initPositions[node.id] = node.oxDp to node.oyDp
            selectedNodeId = node.id
            selectedEdge = null
            pendingWire = null
            panOffset = addition.pan
            bpScale = addition.scale
            cfg.copy(graph = cfg.graph.copy(nodes = cfg.graph.nodes + node))
        }
        if (oldGraph === history.graph) return false
        if (!keepOpen) Toast.makeText(context, "已添加「${type.cardTitle}」，拖动圆点连线", Toast.LENGTH_SHORT).show()
        return true
    }

    fun stepHistory(redo: Boolean) {
        history = if (redo) history.redo() else history.undo()
        selectedEdge = null
        pendingWire = null
        if (history.graph.nodeById(selectedNodeId) == null) {
            selectedNodeId = history.graph.nodes.firstOrNull { it.type.isPositionSource }?.id
        }
    }

    @Composable
    fun HistoryActions() {
        for (redo in listOf(false, true)) {
            val label = if (redo) "重做" else "撤销"
            IconButton(
                onClick = { stepHistory(redo) },
                enabled = if (redo) history.canRedo else history.canUndo,
                modifier = Modifier.width(40.dp).semantics { contentDescription = label }
            ) { Text(if (redo) "↷" else "↶", fontSize = 24.sp) }
        }
    }

    if (showJsonDialog) {
        val jsonText = remember(graph, chargingPreview) {
            CustomClockCompiler.toPreviewJsonString(graph, chargingPreview)
        }
        AlertDialog(
            onDismissRequest = { showJsonDialog = false },
            title = { Text("渲染结果 JSON（非项目文件）", fontWeight = FontWeight.Bold) },
            text = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp)
                ) {
                    Text(
                        text = jsonText,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("HyperBarClockJson", jsonText))
                    Toast.makeText(context, "已复制 JSON", Toast.LENGTH_SHORT).show()
                }) { Text("复制") }
            },
            dismissButton = {
                TextButton(onClick = { showJsonDialog = false }) { Text("关闭") }
            }
        )
    }

    if (showInspectorSheet && isFullscreen) {
        val selNode = graph.nodeById(selectedNodeId)
        if (selNode != null) {
            ModalBottomSheet(onDismissRequest = { showInspectorSheet = false }) {
                ClockDialogStatusBar(isFullscreen)
                Column(
                    modifier = Modifier
                        .fillMaxWidth().then(gestures.watch())
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp)
                        .padding(bottom = 24.dp)
                ) {
                    NodeInspectorCard(
                        node = selNode,
                        fullscreen = isFullscreen,
                        onUpdateNode = { transform -> mutateNode(selNode.id, transform) }
                    )
                }
            }
        } else {
            showInspectorSheet = false
        }
    }

    if (showLibrary) {
        ClockCardLibrary(
            fullscreen = isFullscreen, tab = libraryTab, onTab = { libraryTab = it },
            onAdd = ::addNode, onDismiss = { showLibrary = false }
        ) { MiniLiveClockBadge(compiled, wallpaper, readings, clock) }
    }

    @Composable
    fun MoreActions(fullscreen: Boolean = false) {
        var expanded by remember { mutableStateOf(false) }
        Box {
            IconButton(onClick = { expanded = true }) {
                Icon(Icons.Rounded.MoreVert, "更多操作",
                    tint = if (fullscreen) Color.White else MaterialTheme.colorScheme.onSurface)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                DropdownMenuItem(text = { Text("保存并应用") }, enabled = compiled.hasDisplayContent, onClick = {
                    expanded = false
                    onSave(history.graph, true)
                })
                if (fullscreen) {
                    DropdownMenuItem(text = { Text("撤销") }, enabled = history.canUndo, onClick = {
                        expanded = false; stepHistory(false)
                    })
                    DropdownMenuItem(text = { Text("重做") }, enabled = history.canRedo, onClick = {
                        expanded = false; stepHistory(true)
                    })
                }
                DropdownMenuItem(text = { Text("查看渲染 JSON") }, onClick = {
                    expanded = false
                    showJsonDialog = true
                })
                DropdownMenuItem(text = { Text(if (snapEnabled) "关闭拖拽吸附" else "开启拖拽吸附") }, onClick = {
                    expanded = false
                    snapEnabled = !snapEnabled
                })
            }
        }
    }

    @Composable
    fun ComponentStage(inBlueprint: Boolean) {
        CustomClockPreviewCard(
            blueprint = inBlueprint,
            clock = clock,
            onDragPreview = { dragPreview.value = it },
            graph = graph,
            compiled = compiled,
            readings = readings,
            selectedNodeId = selectedNodeId,
            wallpaper = wallpaper,
            chargingPreview = chargingPreview,
            showLyric = showLyric,
            nudgeStep = nudgeStep,
            snapEnabled = snapEnabled,
            onToggleSnap = { snapEnabled = !snapEnabled },
            onMoveNode = ::moveNode,
            onArrange = { next -> onUpdate { cfg -> cfg.copy(graph = next) } },
            onSelectNode = { id ->
                selectedNodeId = id
                selectedEdge = null
                pendingWire = null
            },
            onWallpaperChange = { wallpaper = it },
            onChargingToggle = { chargeOverride = it },
            onFollowCharging = if (chargeOverride == null) null else ({ chargeOverride = null }),
            onLyricToggle = { showLyric = it },
            onNudgeStepChange = { nudgeStep = it },
            onNudgeNode = ::nudgeNode,
            onCenterYNode = { id -> history.graph.nodeById(id)?.let { moveNode(id, it.oxDp, 0f) } },
            onResetNodePos = { id ->
                val (ix, iy) = initPositions[id] ?: (0f to 0f)
                moveNode(id, ix, iy)
            }
        )
    }

    @Composable
    fun BlueprintCanvasHost(modifier: Modifier, fullscreen: Boolean) {
        var interacting by remember { mutableStateOf(false) }
        val fade by animateFloatAsState(if (interacting) 0.32f else 1f, label = "蓝图工具透明度")
        Column(modifier.background(Color(0xFF101521))) {
            if (stageOpen) {
                Box(Modifier.fillMaxWidth().padding(6.dp)) { ComponentStage(inBlueprint = true) }
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                CustomClockBlueprintCanvas(
                    graph = graph,
                    panOffset = panOffset,
                    scale = bpScale,
                    selectedNodeId = selectedNodeId,
                    selectedEdge = selectedEdge,
                    pendingWire = pendingWire,
                    chargingPreview = chargingPreview,
                    nudgeStep = nudgeStep,
                    snapEnabled = snapEnabled,
                    fullscreen = fullscreen,
                    heights = heights,
                    onInteracting = { interacting = it },
                    onCanvasSize = { size ->
                        val shouldFit = size != canvasSize
                        canvasSize = size
                        if (shouldFit) fitBlueprint(graph, size, fullscreen = fullscreen)
                    },
                    onTransform = { centroid, pan, zoom ->
                        val next = (bpScale * zoom).coerceIn(0.22f, 2.6f)
                        val ratio = next / bpScale
                        panOffset = Offset(
                            x = centroid.x - (centroid.x - panOffset.x) * ratio + pan.x,
                            y = centroid.y - (centroid.y - panOffset.y) * ratio + pan.y
                        )
                        bpScale = next
                    },
                    onSelectNode = { id ->
                        selectedNodeId = id
                        pendingWire = null
                    },
                    onMoveNode = { id, dxDp, dyDp ->
                        mutateNode(id) { n -> n.copy(x = n.x + dxDp, y = n.y + dyDp) }
                    },
                    onDeleteNode = { id ->
                        heights.remove(id)
                        if (selectedNodeId == id) selectedNodeId = null
                        if (pendingWire?.nodeId == id) pendingWire = null
                        selectedEdge = null
                        onUpdate { cfg ->
                            cfg.copy(
                                graph = cfg.graph.copy(
                                    nodes = cfg.graph.nodes.filterNot { it.id == id },
                                    edges = cfg.graph.edges.filterNot { it.fromId == id || it.toId == id }
                                )
                            )
                        }
                    },
                    onPortTap = { port ->
                        val other = pendingWire
                        val edge = other?.edgeTo(port)
                        when {
                            edge != null -> connectPorts(edge)
                            other == port -> pendingWire = null
                            other == null || other.isOut == port.isOut -> pendingWire = port
                            else -> Toast.makeText(context, "请选择另一张卡片上亮起的同色圆点", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onConnectPorts = connectPorts,
                    onSelectEdge = { selectedEdge = it },
                    onDeleteEdge = { edge ->
                        onUpdate { cfg ->
                            cfg.copy(graph = cfg.graph.copy(edges = cfg.graph.edges.filterNot { it == edge }))
                        }
                        selectedEdge = null
                    },
                    onToggleChargingPreview = { chargeOverride = it },
                    onNudgeNode = ::nudgeNode,
                    modifier = Modifier.fillMaxSize()
                )
                // Siblings, not children of the transformed/hit-tested canvas.
                if (canvasSize != IntSize.Zero) {
                    BlueprintNavigator(
                        graph, heights, blueprintViewport(canvasSize, dens, fullscreen),
                        panOffset, bpScale, selectedNodeId, fullscreen, onPan = { panOffset = it },
                        modifier = Modifier.align(Alignment.TopEnd)
                            .padding(top = 10.dp, end = 10.dp).alpha(fade)
                    )
                }
                val bottom = if (fullscreen && selectedNodeId != null) 70.dp else 12.dp
                if (fullscreen) {
                    Column(Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = bottom).alpha(fade),
                        verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        DarkActionChip("整理", onClick = ::arrangeBlueprint)
                        DarkActionChip("适应") { fitBlueprint() }
                    }
                }
                FloatingActionButton(
                    onClick = { showLibrary = true }, shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = bottom)
                        .size(52.dp).alpha(fade)
                ) { Icon(Icons.Rounded.Add, "添加卡片", Modifier.size(28.dp)) }
            }
        }
    }

    if (isFullscreen) {
        DisposableEffect(Unit) {
            onFullscreenChanged(true)
            onDispose { onFullscreenChanged(false) }
        }
        Column(
            modifier = Modifier
                .fillMaxSize().then(gestures.watch())
                .background(Color(0xFF101521))
                .systemBarsPadding()
                .displayCutoutPadding()
        ) {
            // Both the stage and toolbar sit outside the transformed wiring surface.
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xD8141A29),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                shadowElevation = 8.dp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color.White.copy(alpha = 0.1f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { isFullscreen = false }
                    ) {
                        Text(
                            text = "退出全屏",
                            color = Color.White,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                    }

                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        DarkActionChip(if (stageOpen) "收起组件画布" else "展开组件画布", accent = stageOpen) {
                            stageOpen = !stageOpen
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        DarkActionChip(if (live) "同步保存" else "保存", accent = true) { onSave(history.graph, false) }
                        MoreActions(fullscreen = true)
                    }
                }
            }

            Box(Modifier.fillMaxWidth().weight(1f)) {
                BlueprintCanvasHost(modifier = Modifier.fillMaxSize(), fullscreen = true)
                // Floating bottom quick bar for selected node inspector + position nudge
                val selNode = graph.nodeById(selectedNodeId)
                if (selNode != null) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xDE141A29),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                        shadowElevation = 8.dp,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(start = 10.dp, end = 10.dp, bottom = 10.dp)
                    ) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = selNode.type.cardTitle,
                                color = Color.White,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                            if (selNode.type.isPositionSource) {
                                listOf(
                                    "←" to Offset(-nudgeStep, 0f),
                                    "↑" to Offset(0f, -nudgeStep),
                                    "↓" to Offset(0f, nudgeStep),
                                    "→" to Offset(nudgeStep, 0f)
                                ).forEach { (sym, delta) ->
                                    Box(
                                        modifier = Modifier
                                            .size(width = 30.dp, height = 27.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(Color.White.copy(alpha = 0.10f))
                                            .clickable { nudgeNode(selNode.id, delta.x, delta.y) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(sym, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                Text(
                                    text = "${selNode.oxDp},${selNode.oyDp}",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    color = Color(0xFF9FB4DC)
                                )
                            }
                            DarkActionChip(if (snapEnabled) "吸附开" else "吸附关", accent = snapEnabled) {
                                snapEnabled = !snapEnabled
                            }
                            DarkActionChip("调参", accent = true) { showInspectorSheet = true }
                        }
                    }
                }
            }
        }
        return
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                navigationIcon = {
                    IconButton(onClick = ::exit) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Column {
                        Text(
                            text = project.name,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                        )
                        Text(
                            text = when {
                                live && compiled.layers.isEmpty() -> "未连接输出 · 暂停同步"
                                live && !compiled.hasDisplayContent -> "显示内容为空 · 暂停同步"
                                live && dirty -> "实时同步 · 未保存"
                                live -> "实时同步 · 已保存"
                                dirty -> "编辑中 · 未保存"
                                else -> "已保存"
                            },
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    HistoryActions()
                    TextButton(onClick = { onSave(history.graph, false) }) {
                        Text("保存", fontWeight = FontWeight.SemiBold)
                    }
                    MoreActions()
                }
            )
        }
    ) { padding ->
        val layoutScroll = rememberScrollState()
        val blueprintScroll = rememberScrollState()
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .then(gestures.watch())
                .verticalScroll(if (blueprint) blueprintScroll else layoutScroll)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (!blueprint) ComponentStage(inBlueprint = false)

            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Row(Modifier.fillMaxWidth().padding(4.dp)) {
                    listOf("布局", "蓝图").forEachIndexed { index, label ->
                        val selected = blueprint == (index == 1)
                        Surface(
                            onClick = { blueprint = index == 1; pendingWire = null },
                            modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp),
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
                        ) {
                            Box(Modifier.height(40.dp), contentAlignment = Alignment.Center) {
                                Text(label, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                                        else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            if (!blueprint) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    graph.nodes.filterNot { it.type.isPositionSource }.forEach { item ->
                        FilterChip(selected = selectedNodeId == item.id, onClick = { selectedNodeId = item.id },
                            label = { Text(item.type.cardTitle) })
                    }
                }
                if (compiled.layers.isEmpty()) {
                    TextButton(onClick = { blueprint = true }) { Text("还没有显示图层，去蓝图连到状态栏输出 →") }
                }
            }
            if (blueprint) Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { stageOpen = !stageOpen }, modifier = Modifier.weight(1f)) {
                            Text(if (stageOpen) "收起组件画布" else "展开组件画布",
                                fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        TextButton(onClick = ::arrangeBlueprint) { Text("整理") }
                        TextButton(onClick = { fitBlueprint() }) { Text("适应") }
                        TextButton(onClick = { isFullscreen = true }) { Text("全屏", fontWeight = FontWeight.Bold) }
                    }

                    BlueprintCanvasHost(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(if (stageOpen) 538.dp else 380.dp)
                            .padding(horizontal = 6.dp)
                            .padding(bottom = 6.dp)
                            .clip(RoundedCornerShape(14.dp)),
                        fullscreen = false
                    )
                }
            }

            // Selected Node Inspector Card
            val selNode = graph.nodeById(selectedNodeId)
            if (selNode != null) {
                NodeInspectorCard(
                    node = selNode,
                    onUpdateNode = { transform -> mutateNode(selNode.id, transform) }
                )
            }

            Spacer(Modifier.height(18.dp))
        }
    }
}

@Composable
private fun DarkActionChip(label: String, accent: Boolean = false, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(9.dp),
        color = if (accent) Color(0xFF2563EB) else Color.White.copy(alpha = 0.11f),
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
        )
    }
}

@Composable
private fun MiniLiveClockBadge(
    compiled: CompiledClockConfig, wallpaper: PreviewWallpaper, readings: ClockReadings, clock: State<Long>
) {
    val dens = LocalDensity.current.density
    val drawable = remember { CustomClockDrawable() }
    val nowMs by clock
    val tintArgb = if (wallpaper.darkText) AndroidColor.parseColor("#12151D") else AndroidColor.WHITE
    val widthDp = remember(compiled, dens, nowMs, readings) {
        drawable.config = compiled
        drawable.readings = readings
        drawable.density = dens
        drawable.replacementWidthPx(nowMs)?.let { (it / dens).coerceIn(18f, 140f) }
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Brush.linearGradient(wallpaper.colors))
            .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        if (widthDp == null) Text(if (compiled.hasDisplayContent) "当前隐藏" else "暂无内容",
            color = Color(tintArgb), fontSize = 11.sp)
        else Canvas(modifier = Modifier.width(widthDp.dp).height(26.dp)) {
            drawable.config = compiled
            drawable.readings = readings
            drawable.density = density
            drawable.systemTintColor = tintArgb
            drawable.drawInto(drawContext.canvas.nativeCanvas, 0f, 0f, size.width, size.height, nowMs)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NodeInspectorCard(
    node: ClockNode,
    fullscreen: Boolean = false,
    onUpdateNode: ((ClockNode) -> ClockNode) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            var expanded by remember(node.id) { mutableStateOf(true) }
            Row(
                modifier = Modifier.fillMaxWidth().clickable(enabled = !fullscreen) { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("节点参数 · ${node.type.cardTitle}（${node.id}）", modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
                if (!fullscreen) Icon(
                    if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                    if (expanded) "收起参数" else "展开参数"
                )
            }
            if (!expanded) return@Column

            when (node.type) {
                ClockNodeType.TIME -> {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("HH:mm", "H:mm", "HH:mm:ss", "hh:mm a", "HH", "mm").forEach { fmt ->
                            FilterChip(
                                selected = node.format == fmt,
                                onClick = { onUpdateNode { it.copy(format = fmt) } },
                                label = { Text(fmt, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = node.format,
                        onValueChange = { v -> onUpdateNode { it.copy(format = v.take(128)) } },
                        label = { Text("自定义时间格式") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    SourceTypographySliders(node, onUpdateNode)
                }

                ClockNodeType.DATE -> {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("MM/dd", "M/d", "MM-dd", "M月d日", "MM.dd").forEach { fmt ->
                            FilterChip(
                                selected = node.format == fmt,
                                onClick = { onUpdateNode { it.copy(format = fmt) } },
                                label = { Text(fmt, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = node.format,
                        onValueChange = { v -> onUpdateNode { it.copy(format = v.take(128)) } },
                        label = { Text("自定义日期格式") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    SourceTypographySliders(node, onUpdateNode)
                }

                ClockNodeType.WEEKDAY -> {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("EEE" to "周六/Sat", "EEEE" to "星期六", "E" to "六").forEach { (fmt, lbl) ->
                            FilterChip(
                                selected = node.format == fmt,
                                onClick = { onUpdateNode { it.copy(format = fmt) } },
                                label = { Text(lbl, fontSize = 11.sp) }
                            )
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        WeekdayLocale.entries.forEach { loc ->
                            FilterChip(
                                selected = node.locale == loc,
                                onClick = { onUpdateNode { it.copy(locale = loc) } },
                                label = { Text(loc.label, fontSize = 11.sp) }
                            )
                        }
                    }
                    SourceTypographySliders(node, onUpdateNode)
                }

                ClockNodeType.COUNTDOWN -> {
                    CountdownInspector(node.countdown, fullscreen = fullscreen) { setting ->
                        onUpdateNode { it.copy(countdown = setting) }
                    }
                    SourceTypographySliders(node, onUpdateNode)
                }

                ClockNodeType.CPU_TEMP, ClockNodeType.BATTERY_TEMP, ClockNodeType.CPU_USAGE, ClockNodeType.GPU_USAGE,
                ClockNodeType.POWER, ClockNodeType.MEMORY_AVAILABLE, ClockNodeType.MEMORY_USAGE,
                ClockNodeType.CPU_FREQ, ClockNodeType.GPU_FREQ, ClockNodeType.REFRESH_RATE -> {
                    ClockMetricInspector(node, onUpdateNode)
                    SourceTypographySliders(node, onUpdateNode)
                }

                ClockNodeType.PROGRESS, ClockNodeType.SPARKLINE -> ClockChartInspector(node, onUpdateNode)

                ClockNodeType.LUNAR, ClockNodeType.SOLAR_TERM, ClockNodeType.FESTIVAL -> {
                    if (node.type != ClockNodeType.LUNAR) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for ((key, label) in listOf("next" to "当天或倒数", "today" to "仅当天")) {
                                FilterChip(
                                    selected = if (key == "today") node.format == key else node.format != "today",
                                    onClick = { onUpdateNode { it.copy(format = key) } },
                                    label = { Text(label) }
                                )
                            }
                        }
                        Text("选择「仅当天」后，遇到对应日期才显示。", style = MaterialTheme.typography.bodySmall)
                    }
                    SourceTypographySliders(node, onUpdateNode)
                }

                ClockNodeType.TEXT -> {
                    OutlinedTextField(
                        value = node.text,
                        onValueChange = { v -> onUpdateNode { it.copy(text = v.take(256)) } },
                        label = { Text("文字内容（支持换行 \\n）") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    SourceTypographySliders(node, onUpdateNode)
                }

                ClockNodeType.COLOR -> {
                    ColorPalettePicker("颜色", node.colorHex) { hex -> onUpdateNode { it.copy(colorHex = hex) } }
                }

                ClockNodeType.GRADIENT -> {
                    ColorPalettePicker("起始色", node.colorHex) { hex -> onUpdateNode { it.copy(colorHex = hex) } }
                    ColorPalettePicker("结束色", node.colorHex2) { hex -> onUpdateNode { it.copy(colorHex2 = hex) } }
                }

                ClockNodeType.SYSTEM_COLOR -> {
                    Text(
                        "自动跟随状态栏深浅反色，无需额外设置。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                ClockNodeType.CHARGE_COLOR -> {
                    ColorPalettePicker("未充电默认色（可由左侧连线覆盖）", node.colorHex) { hex ->
                        onUpdateNode { it.copy(colorHex = hex) }
                    }
                    ColorPalettePicker("充电中颜色（可由左侧连线覆盖）", node.chargeHex) { hex ->
                        onUpdateNode { it.copy(chargeHex = hex) }
                    }
                }

                ClockNodeType.FIRST_CHAR -> {
                    LabeledSlider("首字个数", node.firstCharCount.toFloat(), 0f..4f, 3, "${node.firstCharCount}") { v ->
                        onUpdateNode { it.copy(firstCharCount = v.roundToInt()) }
                    }
                    LabeledSlider("首字缩放", node.firstCharScale, 0.85f..1.4f, 10, "${"%.2f".format(node.firstCharScale)}×") { v ->
                        onUpdateNode { it.copy(firstCharScale = (v * 20f).roundToInt() / 20f) }
                    }
                    LabeledSlider("首字字重", node.firstCharWeight.toFloat(), 300f..900f, 11, "${node.firstCharWeight}") { v ->
                        onUpdateNode { it.copy(firstCharWeight = (v / 50f).roundToInt() * 50) }
                    }
                    ColorPalettePicker("默认首字色（未连线时生效）", node.colorHex) { hex ->
                        onUpdateNode { it.copy(colorHex = hex) }
                    }
                }

                ClockNodeType.CHAR_TINT -> {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CharTintTarget.entries.forEach { t ->
                            FilterChip(
                                selected = node.tintTarget == t,
                                onClick = { onUpdateNode { it.copy(tintTarget = t) } },
                                label = { Text(t.label, fontSize = 11.5.sp) }
                            )
                        }
                    }
                    ColorPalettePicker("默认染色（未连线时生效）", node.colorHex) { hex ->
                        onUpdateNode { it.copy(colorHex = hex) }
                    }
                }

                ClockNodeType.PILL -> {
                    LabeledSlider("圆角 (dp)", node.pillRadiusDp, 0f..12f, 23, "${node.pillRadiusDp}") { v ->
                        onUpdateNode { it.copy(pillRadiusDp = roundHalf(v)) }
                    }
                    LabeledSlider("左右边距 (dp)", node.pillPadXDp, 0f..10f, 19, "${node.pillPadXDp}") { v ->
                        onUpdateNode { it.copy(pillPadXDp = roundHalf(v)) }
                    }
                    LabeledSlider("上下边距 (dp)", node.pillPadYDp, 0f..6f, 11, "${node.pillPadYDp}") { v ->
                        onUpdateNode { it.copy(pillPadYDp = roundHalf(v)) }
                    }
                    ColorPalettePicker("默认底色（未连线时生效）", node.colorHex) { hex ->
                        onUpdateNode { it.copy(colorHex = hex) }
                    }
                }

                ClockNodeType.OUTPUT -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("自动贴合实际宽度", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "按文字和胶囊占位，保留手动移动留出的间距",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Md3Switch(
                            checked = node.autoWidth,
                            onCheckedChange = { auto -> onUpdateNode { it.copy(autoWidth = auto) } }
                        )
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ClockAnchor.entries.forEach { a ->
                            FilterChip(
                                selected = node.align == a,
                                onClick = { onUpdateNode { it.copy(align = a) } },
                                label = { Text("${a.label}基准", fontSize = 11.5.sp) }
                            )
                        }
                    }
                    if (!node.autoWidth) {
                        LabeledSlider("固定占用宽度 (dp)", node.widthDp, 28f..150f, 0, "${node.widthDp.roundToInt()}dp") { v ->
                            onUpdateNode { it.copy(widthDp = v.roundToInt().toFloat()) }
                        }
                    }
                    LabeledSlider("整体缩放", node.scale, 0.7f..1.4f, 13, "${"%.2f".format(node.scale)}×") { v ->
                        onUpdateNode { it.copy(scale = (v * 20f).roundToInt() / 20f) }
                    }
                }
            }
            if (node.type.isPositionSource) ClockRuleInspector(node, onUpdateNode)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceTypographySliders(
    node: ClockNode,
    onUpdateNode: ((ClockNode) -> ClockNode) -> Unit
) {
    LabeledSlider("字号 (dp)", node.sizeDp, 6f..20f, 27, "${node.sizeDp}dp") { v ->
        onUpdateNode { it.copy(sizeDp = roundHalf(v)) }
    }
    LabeledSlider("字重", node.weight.toFloat(), 300f..900f, 11, "${node.weight}") { v ->
        onUpdateNode { it.copy(weight = (v / 50f).roundToInt() * 50) }
    }
    LabeledSlider("透明度", node.opacity, 0.2f..1f, 15, "${(node.opacity * 100).roundToInt()}%") { v ->
        onUpdateNode { it.copy(opacity = (v * 20f).roundToInt() / 20f) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ClockAnchor.entries.forEach { a ->
            FilterChip(
                selected = node.anchor == a,
                onClick = { onUpdateNode { it.copy(anchor = a) } },
                label = { Text("${a.label}对齐", fontSize = 11.sp) }
            )
        }
    }
    ColorPalettePicker("默认主色（未连线时生效）", node.colorHex) { hex ->
        onUpdateNode { it.copy(colorHex = hex) }
    }
}

@Composable
internal fun LabeledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    readout: String,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(readout, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
        }
        Slider(value = value.coerceIn(range), onValueChange = onValueChange, valueRange = range, steps = steps)
    }
}

private val HEX_INPUT = Regex("#?(?:[0-9A-Fa-f]{3}|[0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})")

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColorPalettePicker(
    label: String,
    hex: String,
    onPick: (String) -> Unit
) {
    var input by remember(hex, label) { mutableStateOf(hex) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            COLOR_SWATCHES.forEach { sw ->
                val active = hex.equals(sw, ignoreCase = true)
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(Color(CustomClockFormatter.parseHexColor(sw)))
                        .border(
                            width = if (active) 2.5.dp else 1.dp,
                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                            shape = CircleShape
                        )
                        .clickable { input = sw; onPick(sw) }
                )
            }
        }
        OutlinedTextField(
            value = input,
            onValueChange = { value ->
                input = value.trim().take(9)
                if (HEX_INPUT.matches(input)) onPick(input)
            },
            isError = !HEX_INPUT.matches(input),
            label = { Text(if (HEX_INPUT.matches(input)) "HEX 色值（如 #FF5B6E）" else "输入 3、6 或 8 位色值后生效") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
