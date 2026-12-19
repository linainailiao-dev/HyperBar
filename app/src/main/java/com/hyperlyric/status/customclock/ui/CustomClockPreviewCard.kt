package com.hyperlyric.status.customclock.ui

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.unit.sp
import com.hyperlyric.status.customclock.model.ClockReadings
import com.hyperlyric.status.customclock.model.ClockNode
import com.hyperlyric.status.customclock.model.CompiledClockConfig
import com.hyperlyric.status.customclock.model.CustomClockGraph
import com.hyperlyric.status.customclock.renderer.CustomClockDrawable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

enum class PreviewWallpaper(val label: String, val darkText: Boolean, val colors: List<Color>) {
    DARK("深色", false, listOf(Color(0xFF0C1428), Color(0xFF1A2442), Color(0xFF281F3F))),
    LIGHT("浅色", true, listOf(Color(0xFFE7F0FC), Color(0xFFF7F9FC), Color(0xFFEAEFF7))),
    SUNSET("渐变", false, listOf(Color(0xFF26335A), Color(0xFF7B4A73), Color(0xFFD98763))),
    OLED("纯黑", false, listOf(Color(0xFF000000), Color(0xFF050608)))
}

/**
 * 1:1 status bar preview + magnified drag stage + thumb-friendly D-pad nudge bar
 * for fine-tuning selected time / date / weekday / text nodes in 0.5dp / 1dp / 2dp steps.
 */
@Composable
internal fun CustomClockPreviewCard(
    blueprint: Boolean,
    onDragPreview: (ClockNode?) -> Unit,
    graph: CustomClockGraph,
    compiled: CompiledClockConfig,
    readings: ClockReadings,
    selectedNodeId: String?,
    wallpaper: PreviewWallpaper,
    chargingPreview: Boolean,
    showLyric: Boolean,
    nudgeStep: Float,
    snapEnabled: Boolean,
    onToggleSnap: () -> Unit,
    onMoveNode: (String, Float, Float) -> Unit,
    onSelectNode: (String) -> Unit,
    onWallpaperChange: (PreviewWallpaper) -> Unit,
    onChargingToggle: (Boolean) -> Unit,
    onLyricToggle: (Boolean) -> Unit,
    onNudgeStepChange: (Float) -> Unit,
    onNudgeNode: (nodeId: String, dxDp: Float, dyDp: Float) -> Unit,
    onCenterYNode: (nodeId: String) -> Unit,
    onResetNodePos: (nodeId: String) -> Unit
) {
    val dens = LocalDensity.current.density
    val drawable = remember { CustomClockDrawable() }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(compiled.hasSeconds) {
        while (true) {
            nowMs = System.currentTimeMillis()
            val delayMs = if (compiled.hasSeconds) {
                1000L - Math.floorMod(nowMs, 1000L)
            } else {
                60_000L - Math.floorMod(nowMs, 60_000L)
            }
            delay(delayMs.coerceAtLeast(100L))
        }
    }

    val tintArgb = if (wallpaper.darkText) AndroidColor.parseColor("#12151D") else AndroidColor.WHITE
    val inkColor = if (wallpaper.darkText) Color(0xFF12151D) else Color.White
    val mutedColor = inkColor.copy(alpha = 0.68f)
    val wpBrush = remember(wallpaper) { Brush.linearGradient(wallpaper.colors) }

    val sourceNodes = remember(graph.nodes) { graph.nodes.filter { it.type.isPositionSource } }
    val linkedIds = remember(compiled.layers) { compiled.layers.map { it.nodeId }.toSet() }
    val selectedSource = sourceNodes.firstOrNull { it.id == selectedNodeId }

    val touch = remember { mutableStateOf(Offset.Zero) }
    var drag by remember { mutableStateOf<PreviewDrag?>(null) }
    var stageWidth by remember { mutableStateOf(0) }
    val activeDrag = drag
    val moving = activeDrag?.movedNode()
    // Mirror movement without creating an undo entry for every pointer event.
    val display = if (moving == null) compiled else compiled.copy(layers = compiled.layers.map {
        if (it.nodeId == moving.id) it.copy(
            oxDp = moving.oxDp, oyDp = moving.oyDp, restXDp = moving.restXDp
        ) else it
    })
    val time = activeDrag?.time ?: nowMs
    val values = activeDrag?.readings ?: readings
    val stage = remember(display, values, time, dens, stageWidth, activeDrag?.start) {
        drawable.config = display
        drawable.readings = values
        val (boxes, width, origin) = drawable.stageMetrics(dens, time)
        val unit = dens * display.scale
        val fit = ((stageWidth - 16f * dens) / width).coerceIn(0.5f, 3.1f)
        ClockStage(boxes, width, origin, activeDrag?.start?.zoom ?: fit, unit)
    }
    val currentStage by rememberUpdatedState(stage)
    val currentNodes by rememberUpdatedState(sourceNodes)
    val currentSelected by rememberUpdatedState(selectedSource)
    val currentSelect by rememberUpdatedState(onSelectNode)
    val currentCommit by rememberUpdatedState(onMoveNode)
    val currentPreview by rememberUpdatedState(onDragPreview)
    DisposableEffect(dens, snapEnabled) {
        onDispose {
            if (drag != null) { drag = null; currentPreview(null) }
        }
    }
    val currentTime by rememberUpdatedState(nowMs)
    val currentReadings by rememberUpdatedState(readings)

    Surface(
        shape = RoundedCornerShape(if (blueprint) 14.dp else 22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(if (blueprint) 4.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(if (blueprint) 4.dp else 9.dp)
        ) {
            // 1:1 Realistic Status Bar
            if (!blueprint) Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(wpBrush)
                    .border(1.dp, Color.White.copy(alpha = if (wallpaper.darkText) 0.5f else 0.1f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp)
            ) {
                // Punch hole camera cutout
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF06070A))
                        .border(1.dp, Color.White.copy(alpha = 0.1f), CircleShape)
                        .align(Alignment.Center)
                )

                Row(
                    modifier = Modifier.fillMaxWidth().align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f).padding(end = 16.dp)
                    ) {
                        val clockWidthDp = (stage.width / dens).coerceIn(16f, 180f)
                        Canvas(
                            modifier = Modifier
                                .width(clockWidthDp.dp)
                                .height(30.dp)
                        ) {
                            drawable.config = display
                            drawable.readings = values
                            drawable.density = density
                            drawable.systemTintColor = tintArgb
                            drawable.drawInto(
                                canvas = drawContext.canvas.nativeCanvas,
                                left = 0f,
                                top = 0f,
                                width = size.width,
                                height = size.height,
                                nowMs = time
                            )
                        }
                        if (showLyric) {
                            Text(
                                text = "♪ 夜曲 · 周杰伦",
                                fontSize = 10.5.sp,
                                color = mutedColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.padding(start = 16.dp)
                    ) {
                        Text(
                            text = "5GA",
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = inkColor
                        )
                        Box(
                            modifier = Modifier
                                .width(22.dp)
                                .height(11.dp)
                                .border(
                                    1.2.dp,
                                    if (chargingPreview) Color(0xFF34D399) else inkColor,
                                    RoundedCornerShape(3.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (chargingPreview) "⚡86" else "86",
                                fontSize = 7.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (chargingPreview) Color(0xFF34D399) else inkColor
                            )
                        }
                    }
                }
            }

            // Magnified interactive drag stage
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (blueprint) 136.dp else 122.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(wpBrush)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                    .onSizeChanged { stageWidth = it.width }
                    .pointerInput(Unit) {
                        // The drag detector reports the position *after* touch slop. Hit-test the original press.
                        awaitEachGesture {
                            touch.value = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures { point ->
                            currentStage.hit(point, size, currentSelected?.id)?.let(currentSelect)
                        }
                    }
                    .pointerInput(dens, snapEnabled) {
                        detectDragGestures(
                            onDragStart = {
                                drag = currentStage.startDrag(touch.value, size, currentSelected?.id, currentNodes,
                                    snapEnabled, dens, currentTime, currentReadings)
                                drag?.let { currentSelect(it.node.id) }
                            },
                            onDragCancel = { drag = null; currentPreview(null) },
                            onDragEnd = {
                                drag?.movedNode()?.let { currentCommit(it.id, it.oxDp, it.oyDp) }
                                drag = null
                                currentPreview(null)
                            }
                        ) { change, amount ->
                            val session = drag ?: return@detectDragGestures
                            change.consume()
                            val next = session.move(amount)
                            drag = next
                            currentPreview(next.movedNode())
                        }
                    }
            ) {
                Canvas(modifier = Modifier.matchParentSize()) {
                    // Subtle grid
                    val step = 14.dp.toPx()
                    var gx = step
                    while (gx < size.width) {
                        drawLine(Color(0x2890B4FF), Offset(gx, 0f), Offset(gx, size.height), strokeWidth = 1f)
                        gx += step
                    }
                    var gy = step
                    while (gy < size.height) {
                        drawLine(Color(0x2890B4FF), Offset(0f, gy), Offset(size.width, gy), strokeWidth = 1f)
                        gy += step
                    }

                    // Freeze the reference frame while dragging, even when auto-width changes.
                    val zoom = stage.zoom
                    val origin = activeDrag?.start?.origin ?: stage.origin
                    val boxLeft = center.x + (origin - stage.origin - stage.width / 2f) * zoom
                    val boxH = 30f * density * zoom
                    val boxTop = center.y - boxH / 2f
                    drawRect(
                        color = Color(0x8860A5FA),
                        topLeft = Offset(boxLeft, boxTop),
                        size = Size(stage.width * zoom, boxH),
                        style = Stroke(width = 1.4f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
                    )
                    drawable.config = display
                    drawable.readings = values
                    drawable.density = density
                    drawable.systemTintColor = tintArgb
                    withTransform({ scale(zoom, zoom, Offset.Zero) }) {
                        drawable.drawInto(drawContext.canvas.nativeCanvas, boxLeft / zoom, boxTop / zoom,
                            stage.width, boxH / zoom, time)
                    }
                    val unit = stage.unit * zoom
                    val zeroX = center.x + origin * zoom
                    val guide = if (wallpaper.darkText) Color(0xFF045CC2) else Color(0xFF54F3CF)
                    stage.boxes.firstOrNull { it.id == selectedSource?.id }?.let { box ->
                        drawRect(guide.copy(alpha = 0.6f), Offset(zeroX + box.left * unit, center.y + box.top * unit),
                            Size((box.right - box.left) * unit, (box.bottom - box.top) * unit), style = Stroke(0.7.dp.toPx()))
                    }
                    activeDrag?.snap?.guideX?.let {
                        val x = zeroX + it * unit
                        drawLine(guide, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                    }
                    activeDrag?.snap?.guideY?.let {
                        val y = center.y + it * unit
                        drawLine(guide, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                    }
                }
                if (stage.boxes.isEmpty()) {
                    Text("请在蓝图中将组件连到状态栏输出", color = inkColor,
                        fontSize = 12.sp, modifier = Modifier.align(Alignment.Center))
                }

                // HUD coordinates
                Surface(
                    color = Color(0xA60B101B),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                ) {
                    val measuredW = stage.width / dens
                    val widthTag = "${"%.1f".format(measuredW)}dp"
                    val target = moving ?: selectedSource
                    val label = if (target != null) {
                        "${target.type.title} x:${target.oxDp} y:${target.oyDp} · 占位 $widthTag"
                    } else {
                        "实际占位 $widthTag · 拖动文字调整位置"
                    }
                    Text(
                        text = label,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = Color(0xFFE2ECFF),
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }

                // Quick wallpaper dots & preview toggles at top right
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .background(Color(0x880A0E18))
                        .padding(horizontal = 6.dp, vertical = 3.dp)
                ) {
                    MiniToggleChip(if (snapEnabled) "吸附开" else "吸附关", snapEnabled, onToggleSnap)
                    PreviewWallpaper.entries.forEach { wp ->
                        Box(
                            modifier = Modifier
                                .size(14.dp)
                                .clip(CircleShape)
                                .background(Brush.linearGradient(wp.colors))
                                .border(
                                    width = if (wp == wallpaper) 2.dp else 1.dp,
                                    color = if (wp == wallpaper) Color(0xFF60A5FA) else Color.White.copy(alpha = 0.45f),
                                    shape = CircleShape
                                )
                                .clickable { onWallpaperChange(wp) }
                        )
                    }
                    Spacer(Modifier.width(2.dp))
                    MiniToggleChip("⚡", chargingPreview) { onChargingToggle(!chargingPreview) }
                    if (!blueprint) MiniToggleChip("词", showLyric) { onLyricToggle(!showLyric) }
                }
            }

            // Target selector pills + Thumb-friendly Nudge D-pad bar
            if (!blueprint || sourceNodes.isNotEmpty()) Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(horizontal = 8.dp, vertical = if (blueprint) 3.dp else 7.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    sourceNodes.forEach { n ->
                        val active = n.id == selectedSource?.id
                        val linked = n.id in linkedIds
                        val suffix = when (n.type.key) {
                            "time", "date" -> if (n.format.isNotBlank()) " ${n.format}" else ""
                            "text" -> if (n.text.isNotBlank()) " ${n.text}" else ""
                            else -> ""
                        }
                        Surface(
                            shape = RoundedCornerShape(99.dp),
                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerLowest,
                            border = BorderStroke(
                                1.dp,
                                if (active) MaterialTheme.colorScheme.primary
                                else if (linked) MaterialTheme.colorScheme.outlineVariant
                                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(99.dp))
                                .clickable { onSelectNode(n.id) }
                        ) {
                            Text(
                                text = "${n.type.title}$suffix${if (linked) "" else "(未连)"}",
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (active) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurface.copy(alpha = if (linked) 1f else 0.55f),
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                if (!blueprint) Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        val targetId = selectedSource?.id
                        NudgeArrowButton("←", enabled = targetId != null) {
                            if (targetId != null) onNudgeNode(targetId, -nudgeStep, 0f)
                        }
                        NudgeArrowButton("↑", enabled = targetId != null) {
                            if (targetId != null) onNudgeNode(targetId, 0f, -nudgeStep)
                        }
                        NudgeArrowButton("↓", enabled = targetId != null) {
                            if (targetId != null) onNudgeNode(targetId, 0f, nudgeStep)
                        }
                        NudgeArrowButton("→", enabled = targetId != null) {
                            if (targetId != null) onNudgeNode(targetId, nudgeStep, 0f)
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf(0.5f, 1f, 2f).forEach { s ->
                            val active = nudgeStep == s
                            Surface(
                                shape = RoundedCornerShape(7.dp),
                                color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLowest,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(7.dp))
                                    .clickable { onNudgeStepChange(s) }
                            ) {
                                Text(
                                    text = if (s == 0.5f) "0.5" else s.roundToInt().toString(),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                                )
                            }
                        }
                        SmallActionPill("Y居中", enabled = selectedSource != null) {
                            selectedSource?.let { onCenterYNode(it.id) }
                        }
                        SmallActionPill("复位", enabled = selectedSource != null) {
                            selectedSource?.let { onResetNodePos(it.id) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniToggleChip(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(99.dp))
            .background(if (active) Color(0xCC2563EB) else Color(0x44FFFFFF))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 1.dp)
    ) {
        Text(label, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
    }
}

@Composable
private fun NudgeArrowButton(
    symbol: String,
    enabled: Boolean,
    onStep: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val currentStep by rememberUpdatedState(onStep)
    var pressed by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(9.dp),
        color = if (!enabled) MaterialTheme.colorScheme.surfaceContainer
        else if (pressed) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(
            1.dp,
            if (pressed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier
            .size(width = 34.dp, height = 30.dp)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onPress = {
                        pressed = true
                        currentStep()
                        val job = scope.launch {
                            delay(280L)
                            while (true) {
                                currentStep()
                                delay(70L)
                            }
                        }
                        try {
                            tryAwaitRelease()
                        } finally {
                            job.cancel()
                            pressed = false
                        }
                    }
                )
            }
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = symbol,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
            )
        }
    }
}

@Composable
private fun SmallActionPill(label: String, enabled: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Text(
            text = label,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f),
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
        )
    }
}
