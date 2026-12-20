package com.hyperlyric.status.customclock.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hyperlyric.status.customclock.model.ClockMetric
import com.hyperlyric.status.customclock.model.ClockReadings
import com.hyperlyric.status.customclock.model.CustomClockCompiler
import com.hyperlyric.status.customclock.model.CustomClockPresets
import com.hyperlyric.status.customclock.project.ClockProject
import com.hyperlyric.status.customclock.renderer.CustomClockDrawable
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun ClockProject.wallpaper() =
    if (CustomClockPresets.byId(templateId).previewDark) PreviewWallpaper.DARK else PreviewWallpaper.LIGHT

// Read the shared time in the drawing phase. Minute-only cards skip second ticks.
internal class ProjectPreview(val drawable: CustomClockDrawable, val wallpaper: PreviewWallpaper, time: State<Long>) {
    val ink = if (wallpaper.darkText) Color(0xFF12151D) else Color.White
    val brush = Brush.linearGradient(wallpaper.colors)
    private val period = drawable.config.tickPeriodMs
    val now by derivedStateOf(structuralEqualityPolicy()) {
        if (period == 0L) 0L else time.value / period * period
    }
    val width by derivedStateOf(structuralEqualityPolicy()) { drawable.replacementWidthPx(now)?.toFloat() ?: 0f }
    init { drawable.systemTintColor = ink.toArgb() }
}

@Composable
internal fun rememberProjectPreview(
    project: ClockProject, clock: State<Long>,
    wallpaper: PreviewWallpaper = project.wallpaper(), charging: Boolean = false
): ProjectPreview {
    val pxPerDp = LocalDensity.current.density
    return remember(project.graph, clock, pxPerDp, wallpaper, charging) {
        val drawable = CustomClockDrawable().apply {
            config = CustomClockCompiler.compile(project.graph, charging)
            // Gallery thumbnails never start one sampler per project. Label these as examples.
            readings = ClockReadings(
                cpuTemp = ClockMetric.CPU_TEMP.example, batteryTemp = ClockMetric.BATTERY_TEMP.example,
                cpuUsage = ClockMetric.CPU_USAGE.example, gpuUsage = ClockMetric.GPU_USAGE.example,
                charging = charging, power = if (charging) 126 else ClockMetric.POWER.example,
                memoryAvailable = ClockMetric.MEMORY_AVAILABLE.example, memoryUsage = ClockMetric.MEMORY_USAGE.example,
                cpuFreq = ClockMetric.CPU_FREQ.example, gpuFreq = ClockMetric.GPU_FREQ.example,
                refreshRate = ClockMetric.REFRESH_RATE.example
            )
            density = pxPerDp
        }
        ProjectPreview(drawable, wallpaper, clock)
    }
}

@Composable
internal fun ClockProjectThumbnail(project: ClockProject, modifier: Modifier = Modifier) {
    val time = remember { mutableLongStateOf(System.currentTimeMillis()) }
    ProjectArtwork(rememberProjectPreview(project, time), modifier.size(108.dp, 68.dp))
}

@Composable
internal fun ProjectArtwork(preview: ProjectPreview, modifier: Modifier, badges: Boolean = false) {
    Box(modifier.clip(RoundedCornerShape(15.dp)).background(preview.brush)
        .padding(start = 8.dp, end = 8.dp, top = if (badges) 22.dp else 0.dp),
        contentAlignment = Alignment.Center) {
        if (preview.width <= 0f) {
            val config = preview.drawable.config
            val message = when {
                config.layers.isEmpty() -> "未连接输出"
                !config.hasDisplayContent -> "显示内容为空"
                else -> "当前条件下已隐藏"
            }
            Text(message, style = MaterialTheme.typography.labelMedium, color = preview.ink.copy(alpha = .7f))
        } else Canvas(Modifier.matchParentSize()) {
            val w = preview.width
            val zoom = minOf(size.width / w, size.height / 34.dp.toPx(), 3.5f)
            scale(zoom) {
                preview.drawable.drawInto(drawContext.canvas.nativeCanvas, center.x - w / 2f,
                    0f, w, size.height, preview.now)
            }
        }
    }
}

@Composable
private fun StatusBarSample(preview: ProjectPreview, lyric: Boolean, charging: Boolean) {
    val battery = when {
        !charging -> preview.ink
        preview.wallpaper.darkText -> Color(0xFF006B43)
        else -> Color(0xFF69F0BC)
    }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(preview.brush)
        .padding(horizontal = 14.dp).heightIn(min = 42.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (preview.width > 0f) Canvas(Modifier.width((preview.width / preview.drawable.density).dp).height(30.dp).clipToBounds()) {
                preview.drawable.drawInto(drawContext.canvas.nativeCanvas, 0f, 0f, preview.width, size.height, preview.now)
            }
            if (lyric) Text("♪  听见风的声音", color = preview.ink.copy(alpha = .8f), fontSize = 11.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text("5G", color = preview.ink, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        Text(if (charging) "↯ 86" else "86", color = battery, fontSize = 9.sp, lineHeight = 11.sp,
            fontWeight = FontWeight.Bold, modifier = Modifier.border(1.dp, battery, RoundedCornerShape(4.dp))
                .padding(horizontal = 4.dp, vertical = 1.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ClockProjectDetail(
    project: ClockProject, usage: ProjectUsage?, clock: State<Long>,
    onEdit: () -> Unit, onApply: () -> Unit, onDismiss: () -> Unit
) {
    var wallpaper by rememberSaveable(project.id) { mutableStateOf(project.wallpaper()) }
    var charging by rememberSaveable { mutableStateOf(false) }
    var lyric by rememberSaveable { mutableStateOf(true) }
    val preview = rememberProjectPreview(project, clock, wallpaper, charging)
    val compiled = preview.drawable.config
    val timeFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    fun date(ms: Long) = if (ms > 0L) timeFormat.format(Date(ms)) else "—"
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)
            .padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(project.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (usage != null) Text(usage.label, Modifier.padding(start = 8.dp), color = colors.primary,
                    style = MaterialTheme.typography.labelLarge)
            }
            if (project.draft != null) Text("预览与应用均使用已保存版本，编辑可继续草稿。",
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            StatusBarSample(preview, lyric, charging)
            ProjectArtwork(preview, Modifier.fillMaxWidth().height(132.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ProjectMenu("壁纸 · ${wallpaper.label}") {
                    PreviewWallpaper.entries.forEach { option(it.label) { wallpaper = it } }
                }
                FilterChip(charging, { charging = !charging }, { Text("充电") })
                FilterChip(lyric, { lyric = !lyric }, { Text("歌词") })
            }
            val dpWidth = "%.1f".format(preview.width / preview.drawable.density)
            Text("预览占宽 $dpWidth dp  ·  ${project.graph.nodes.size} 节点  ·  ${compiled.layers.size} 图层",
                style = MaterialTheme.typography.titleSmall)
            if (compiled.layers.isEmpty()) Text("请先编辑蓝图，连接状态栏输出。", color = colors.error,
                style = MaterialTheme.typography.bodySmall)
            else if (!compiled.hasDisplayContent) Text("请先填写文字或时间格式。", color = colors.error,
                style = MaterialTheme.typography.bodySmall)
            else if (compiled.metrics.isNotEmpty()) Text("监测数值为示例，进入编辑器可查看本机读数。",
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            Text("创建于  ${date(project.createdAtMs)}\n修改于  ${date(project.updatedAtMs)}",
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onEdit, Modifier.weight(1f)) { Text(if (project.draft == null) "编辑" else "编辑草稿") }
                Button(onApply, Modifier.weight(1f), enabled = usage != ProjectUsage.ACTIVE && compiled.hasDisplayContent) {
                    Text(if (usage == ProjectUsage.ACTIVE) "使用中" else "应用")
                }
            }
        }
    }
}
