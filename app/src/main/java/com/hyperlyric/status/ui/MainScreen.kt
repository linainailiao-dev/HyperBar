package com.hyperlyric.status.ui

import android.graphics.Color as AndroidColor
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hyperlyric.status.ModuleStatus
import com.hyperlyric.status.data.ConfigRepository
import com.hyperlyric.status.data.DemoTracks
import com.hyperlyric.status.lyric.LyricRepository
import com.hyperlyric.status.model.AnimationMode
import com.hyperlyric.status.model.IslandAvoidanceMode
import com.hyperlyric.status.model.LyricConfig
import com.hyperlyric.status.model.SystemUiStatus
import com.hyperlyric.status.ui.view.BilingualLyricView
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private enum class PreviewWallpaper(val label: String, val darkText: Boolean) {
    DARK("深色壁纸", false),
    LIGHT("浅色反色", true),
    CRIMSON("音乐深红", false)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainScreen(configRepository: ConfigRepository) {
    val context = LocalContext.current
    val config by configRepository.configFlow.collectAsStateWithLifecycle()
    val status by configRepository.statusFlow.collectAsStateWithLifecycle()
    val lyricRepo = remember(context) { LyricRepository.getInstance(context) }

    var cacheCount by remember { mutableIntStateOf(lyricRepo.getCachedCount()) }
    var isTestingRealStatusBar by remember { mutableStateOf(false) }

    // Interactive in-app preview state
    var previewSongIndex by remember { mutableIntStateOf(0) }
    var previewLineIndex by remember { mutableIntStateOf(0) }
    var previewPlaying by remember { mutableStateOf(true) }
    var previewWallpaper by remember { mutableStateOf(PreviewWallpaper.DARK) }
    var previewIsland by remember { mutableStateOf(false) }
    var previewKaraokeProgress by remember { mutableFloatStateOf(0f) }
    var previewCharProgress by remember { mutableFloatStateOf(-1f) }

    val activeTrack = DemoTracks.tracks[previewSongIndex]
    val activeLine = activeTrack.lines[previewLineIndex % activeTrack.lines.size]

    // Drive smooth in-app preview ticker matching real word-level singing progress
    LaunchedEffect(previewSongIndex, previewLineIndex, previewPlaying) {
        if (!previewPlaying) return@LaunchedEffect
        val lineDur = activeLine.durationMs.coerceAtLeast(1800L)
        val startMs = System.currentTimeMillis()
        while (previewPlaying) {
            val elapsed = System.currentTimeMillis() - startMs
            val simPos = activeLine.timeMs + elapsed
            val sample = activeTrack.computeLineProgress(previewLineIndex % activeTrack.lines.size, simPos)
            previewKaraokeProgress = sample.ratio
            previewCharProgress = sample.charProgress
            if (elapsed >= lineDur) {
                previewLineIndex = (previewLineIndex + 1) % activeTrack.lines.size
                break
            }
            delay(40L)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Hyper 状态栏歌词",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "HyperOS 4 · 时钟位双语对照 · 多源融合",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { configRepository.saveConfig(LyricConfig()) }) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "恢复默认配置",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = config.enabled,
                        onCheckedChange = { enabled ->
                            configRepository.updateConfig { it.copy(enabled = enabled) }
                        }
                    )
                }
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Live SystemUI Hook Diagnostics & Real Status Bar Test
            item {
                ActivationStatusCard(
                    status = status,
                    isTestingRealStatusBar = isTestingRealStatusBar,
                    onRefresh = { configRepository.pingSystemUi() },
                    onRematchLyric = { configRepository.rematchCurrentTrackLyric() },
                    onToggleRealTest = {
                        if (isTestingRealStatusBar) {
                            configRepository.stopTestLyricOnStatusBar()
                            isTestingRealStatusBar = false
                        } else {
                            configRepository.sendTestLyricToStatusBar(previewSongIndex, activeTrack)
                            isTestingRealStatusBar = true
                        }
                    }
                )
            }

            // 2. Native BilingualLyricView Interactive Status Bar Preview
            item {
                InteractiveStatusBarPreviewCard(
                    config = config,
                    songIndex = previewSongIndex,
                    lineIndex = previewLineIndex,
                    playing = previewPlaying,
                    karaokeProgress = previewKaraokeProgress,
                    charProgress = previewCharProgress,
                    wallpaper = previewWallpaper,
                    islandShowing = previewIsland,
                    onSelectSong = { idx ->
                        previewSongIndex = idx
                        previewLineIndex = 0
                        if (isTestingRealStatusBar) {
                            configRepository.sendTestLyricToStatusBar(idx, DemoTracks.tracks[idx])
                        }
                    },
                    onSelectWallpaper = { previewWallpaper = it },
                    onToggleIsland = { previewIsland = !previewIsland },
                    onPrevLine = {
                        val size = activeTrack.lines.size
                        previewLineIndex = (previewLineIndex - 1 + size) % size
                    },
                    onTogglePlay = { previewPlaying = !previewPlaying },
                    onNextLine = {
                        previewLineIndex = (previewLineIndex + 1) % activeTrack.lines.size
                    }
                )
            }

            // 3. 12 Animations & Infinite Scroll Controls
            item {
                SectionCard(title = "切换歌词动画与无限滚动", badge = "12 种原生动效") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AnimationMode.entries.forEach { mode ->
                            val selected = config.animationMode == mode
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    configRepository.updateConfig { it.copy(animationMode = mode) }
                                    previewLineIndex = (previewLineIndex + 1) % activeTrack.lines.size
                                },
                                label = { Text(mode.label, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = config.animationMode.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    ConfigSliderRow(
                        label = "切句动画时长",
                        valueText = "${config.swapDurationMs} ms",
                        value = config.swapDurationMs.toFloat(),
                        valueRange = 180f..600f,
                        onValueChange = { v ->
                            val snapped = (v / 20f).roundToInt() * 20
                            configRepository.updateConfig { it.copy(swapDurationMs = snapped) }
                        }
                    )
                    ConfigSliderRow(
                        label = "无限滚动速度",
                        valueText = "${config.scrollSpeedDpPerSec.roundToInt()} dp/s",
                        value = config.scrollSpeedDpPerSec,
                        valueRange = 20f..90f,
                        onValueChange = { v ->
                            val snapped = (v / 2f).roundToInt() * 2f
                            configRepository.updateConfig { it.copy(scrollSpeedDpPerSec = snapped) }
                        }
                    )
                }
            }

            // 4. Typography & Visual Appearance
            item {
                SectionCard(title = "双语排版与外观细节", badge = "实时热生效") {
                    ConfigSliderRow(
                        label = "主歌词字号",
                        valueText = "${"%.1f".format(config.mainTextSizeSp)} sp",
                        value = config.mainTextSizeSp,
                        valueRange = 9.5f..13.5f,
                        onValueChange = { v ->
                            val snapped = (v * 2f).roundToInt() / 2f
                            configRepository.updateConfig { it.copy(mainTextSizeSp = snapped) }
                        }
                    )
                    ConfigSliderRow(
                        label = "翻译字号",
                        valueText = "${"%.1f".format(config.subTextSizeSp)} sp",
                        value = config.subTextSizeSp,
                        valueRange = 7.5f..11.0f,
                        onValueChange = { v ->
                            val snapped = (v * 2f).roundToInt() / 2f
                            configRepository.updateConfig { it.copy(subTextSizeSp = snapped) }
                        }
                    )
                    ConfigSliderRow(
                        label = "双行间距",
                        valueText = "${"%.1f".format(config.lineGapDp)} dp",
                        value = config.lineGapDp,
                        valueRange = 0f..4.0f,
                        onValueChange = { v ->
                            val snapped = (v * 2f).roundToInt() / 2f
                            configRepository.updateConfig { it.copy(lineGapDp = snapped) }
                        }
                    )
                    ConfigSliderRow(
                        label = "歌词区最大宽度",
                        valueText = "${config.maxWidthDp} dp",
                        value = config.maxWidthDp.toFloat(),
                        valueRange = 96f..200f,
                        onValueChange = { v ->
                            val snapped = (v / 4f).roundToInt() * 4
                            configRepository.updateConfig { it.copy(maxWidthDp = snapped) }
                        }
                    )
                    ConfigSliderRow(
                        label = "翻译透明度",
                        valueText = "${(config.subOpacity * 100).roundToInt()}%",
                        value = config.subOpacity,
                        valueRange = 0.50f..1.0f,
                        onValueChange = { v ->
                            val snapped = (v * 50f).roundToInt() / 50f
                            configRepository.updateConfig { it.copy(subOpacity = snapped) }
                        }
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                    )
                    ConfigSwitchRow(
                        title = "主歌词逐字卡拉OK进度高亮",
                        subtitle = "配合 YRC 逐字时间轴或句内平滑渐变高亮",
                        checked = config.karaokeEnabled,
                        onCheckedChange = { c -> configRepository.updateConfig { it.copy(karaokeEnabled = c) } }
                    )
                    ConfigSwitchRow(
                        title = "柔光玻璃微底胶囊",
                        subtitle = "随壁纸深浅自动适配半透边框底色",
                        checked = config.glassPillEnabled,
                        onCheckedChange = { c -> configRepository.updateConfig { it.copy(glassPillEnabled = c) } }
                    )
                    ConfigSwitchRow(
                        title = "长句滚动跟随歌词进度",
                        subtitle = "唱到显示区中部后才平滑跟随滚动，不提前滚走（横向无限跑马灯模式除外）",
                        checked = config.syncScrollToLyric,
                        onCheckedChange = { c -> configRepository.updateConfig { it.copy(syncScrollToLyric = c) } }
                    )
                    ConfigSwitchRow(
                        title = "无时间轴长句无缝无限滚动",
                        subtitle = "车载/通知单行歌词或关闭进度跟随时，超长句首尾无缝跑马灯",
                        checked = config.infiniteMarquee,
                        onCheckedChange = { c -> configRepository.updateConfig { it.copy(infiniteMarquee = c) } }
                    )
                    ConfigSwitchRow(
                        title = "显示双语翻译行",
                        subtitle = "关闭后仅居中单行显示主歌词",
                        checked = config.showTranslation,
                        onCheckedChange = { c -> configRepository.updateConfig { it.copy(showTranslation = c) } }
                    )
                }
            }

            // 5. HyperOS 4 Clock Replacement & Island Avoidance
            item {
                SectionCard(title = "HyperOS 4 状态栏交互与避让", badge = "SystemUI") {
                    ConfigSwitchRow(
                        title = "显示歌词时隐藏时钟",
                        subtitle = "强制将 MiuiClock 设为 GONE 释放左侧完整空间",
                        checked = config.hideClock,
                        onCheckedChange = { c -> configRepository.updateConfig { it.copy(hideClock = c) } }
                    )
                    ConfigSwitchRow(
                        title = "隐藏/恢复时钟平滑过渡",
                        subtitle = "关闭则瞬切显示或恢复时钟",
                        checked = config.animateClockSwitch,
                        onCheckedChange = { c -> configRepository.updateConfig { it.copy(animateClockSwitch = c) } }
                    )
                    ConfigSwitchRow(
                        title = "显示歌词时隐藏左侧通知图标",
                        subtitle = "腾出挖孔左侧全部空间，歌词结束后自动恢复",
                        checked = config.hideNotificationIcons,
                        onCheckedChange = { c -> configRepository.updateConfig { it.copy(hideNotificationIcons = c) } }
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "超级岛 (HyperIsland) 避让策略",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IslandAvoidanceMode.entries.forEach { mode ->
                            FilterChip(
                                selected = config.islandAvoidanceMode == mode,
                                onClick = { configRepository.updateConfig { it.copy(islandAvoidanceMode = mode) } },
                                label = { Text(mode.label, fontSize = 12.sp) }
                            )
                        }
                    }
                    Text(
                        text = config.islandAvoidanceMode.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 6. Multi-Source Hybrid Lyric Engine
            item {
                SectionCard(title = "多源混合歌词引擎", badge = "免 Hook 音乐 App") {
                    ConfigSwitchRow(
                        title = "在线双语词库与缓存（推荐主力）",
                        subtitle = "优先拉取酷狗 KRC / 网易云 YRC 真实逐字时间轴+中文翻译，兜底 LRCLIB 并本地缓存",
                        checked = config.enableOnlineLookup,
                        onCheckedChange = { c -> configRepository.updateConfig { it.copy(enableOnlineLookup = c) } }
                    )
                    ConfigSwitchRow(
                        title = "系统通知栏歌词通道",
                        subtitle = "拦截魅族/MIUI 状态栏歌词通知，离线兜底并参与校准",
                        checked = config.enableNotificationLyric,
                        onCheckedChange = { c -> configRepository.updateConfig { it.copy(enableNotificationLyric = c) } }
                    )
                    ConfigSwitchRow(
                        title = "车载蓝牙歌词通道",
                        subtitle = "识别 MediaMetadata.TITLE 动态刷新，车载/蓝牙自动兜底",
                        checked = config.enableCarLyric,
                        onCheckedChange = { c -> configRepository.updateConfig { it.copy(enableCarLyric = c) } }
                    )
                    ConfigSwitchRow(
                        title = "兼容外部歌词协议",
                        subtitle = "接收 SuperLyric / Lyric_Server / 自定义广播推送（最高优先级）",
                        checked = config.enableExternalProtocol,
                        onCheckedChange = { c -> configRepository.updateConfig { it.copy(enableExternalProtocol = c) } }
                    )
                    ConfigSwitchRow(
                        title = "通知/车载歌词自动校准时间轴",
                        subtitle = "命中在线双语词库时自动对齐 Live/前奏偏差",
                        checked = config.enableAutoCalibration,
                        onCheckedChange = { c -> configRepository.updateConfig { it.copy(enableAutoCalibration = c) } }
                    )
                    Spacer(Modifier.height(6.dp))
                    ConfigSliderRow(
                        label = "手动时间轴偏移",
                        valueText = "${if (config.lyricOffsetMs >= 0) "+" else ""}${config.lyricOffsetMs} ms",
                        value = config.lyricOffsetMs.toFloat(),
                        valueRange = -3000f..3000f,
                        onValueChange = { v ->
                            val snapped = (v / 100f).roundToInt() * 100
                            configRepository.updateConfig { it.copy(lyricOffsetMs = snapped) }
                        }
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(
                                text = "本地双语歌词缓存：$cacheCount 首",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "已缓存歌曲离线秒开，不消耗流量",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                lyricRepo.clearCache()
                                cacheCount = lyricRepo.getCachedCount()
                            }
                        ) {
                            Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("清空", fontSize = 12.sp)
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActivationStatusCard(
    status: SystemUiStatus,
    isTestingRealStatusBar: Boolean,
    onRefresh: () -> Unit,
    onRematchLyric: () -> Unit,
    onToggleRealTest: () -> Unit
) {
    val active = status.connected && status.statusBarBound
    val selfHooked = remember { ModuleStatus.isSelfHooked() }
    val statusColor = if (active) Color(0xFF2ED573) else Color(0xFFFFB020)

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.35f))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(
                        imageVector = if (active) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(26.dp)
                    )
                    Column {
                        Text(
                            text = if (active) "已激活并注入 SystemUI (PID: ${status.systemUiPid})" else "未检测到 SystemUI Hook 心跳",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (active) {
                                "当前源：${status.activeSource}" +
                                    (if (status.currentTrackTitle.isNotBlank()) " · ${status.currentTrackTitle}" else "") +
                                    (if (status.calibrationOffsetMs != 0L) " · 自动校准 ${status.calibrationOffsetMs}ms" else "")
                            } else if (selfHooked) {
                                "模块已激活，请确认作用域勾选了「系统界面 (com.android.systemui)」并重启设备"
                            } else {
                                "请在 JingMatrix/Vector 或 LSPosed 中启用模块，作用域仅勾选「系统界面」后重启"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "刷新状态")
                }
            }

            if (active) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HookBadge("状态栏挂载", status.statusBarBound)
                    HookBadge("MiuiClock", status.clockHooked)
                    HookBadge("明暗反色", status.darkHooked)
                    HookBadge("超级岛监听", status.islandHooked)
                    HookBadge("通知歌词", status.notifHooked)
                    HookBadge("MediaSession", status.mediaHooked)
                }
                if (status.islandDebugInfo.isNotBlank()) {
                    Text(
                        text = "超级岛实时状态：${status.islandDebugInfo}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
                if (status.syncDebugInfo.isNotBlank()) {
                    Text(
                        text = "对轴诊断：${status.syncDebugInfo}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (status.currentMainLine.isNotBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            Text(
                                text = status.currentMainLine,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (status.currentSubLine.isNotBlank()) {
                                Text(
                                    text = status.currentSubLine,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            if (status.lastError.isNotBlank()) {
                Text(
                    text = "最近诊断日志：${status.lastError}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onToggleRealTest,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isTestingRealStatusBar) Color(0xFFD94A5A) else MaterialTheme.colorScheme.primary
                    )
                ) {
                    Icon(
                        imageVector = if (isTestingRealStatusBar) Icons.Rounded.Close else Icons.AutoMirrored.Rounded.Send,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (isTestingRealStatusBar) "停止测试" else "状态栏测试",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp
                    )
                }
                OutlinedButton(
                    onClick = onRematchLyric,
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("重匹歌词", fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun HookBadge(name: String, ok: Boolean) {
    val bg = if (ok) Color(0xFF173628) else Color(0xFF332619)
    val fg = if (ok) Color(0xFF4BE38E) else Color(0xFFFFB020)
    Surface(color = bg, shape = RoundedCornerShape(8.dp)) {
        Text(
            text = "${if (ok) "✓" else "!"} $name",
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun InteractiveStatusBarPreviewCard(
    config: LyricConfig,
    songIndex: Int,
    lineIndex: Int,
    playing: Boolean,
    karaokeProgress: Float,
    charProgress: Float,
    wallpaper: PreviewWallpaper,
    islandShowing: Boolean,
    onSelectSong: (Int) -> Unit,
    onSelectWallpaper: (PreviewWallpaper) -> Unit,
    onToggleIsland: () -> Unit,
    onPrevLine: () -> Unit,
    onTogglePlay: () -> Unit,
    onNextLine: () -> Unit
) {
    val track = DemoTracks.tracks[songIndex]
    val line = track.lines[lineIndex % track.lines.size]
    val hiddenByIsland = islandShowing && config.islandAvoidanceMode == IslandAvoidanceMode.HIDE
    val showLyric = config.enabled && playing && !hiddenByIsland

    val bgBrush = when (wallpaper) {
        PreviewWallpaper.DARK -> Brush.horizontalGradient(listOf(Color(0xFF121A30), Color(0xFF1E2948), Color(0xFF101524)))
        PreviewWallpaper.LIGHT -> Brush.horizontalGradient(listOf(Color(0xFFE7EFFA), Color(0xFFF4ECDF), Color(0xFFE3ECFA)))
        PreviewWallpaper.CRIMSON -> Brush.horizontalGradient(listOf(Color(0xFF28161E), Color(0xFF3A1D29), Color(0xFF1A1116)))
    }
    val fgColor = if (wallpaper.darkText) Color(0xFF14171F) else Color.White
    val fgColorInt = if (wallpaper.darkText) AndroidColor.rgb(20, 23, 31) else AndroidColor.WHITE

    SectionCard(title = "原生视图实时预览", badge = "同款渲染器") {
        // Simulated HyperOS 4 Status Bar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(bgBrush)
                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp)
        ) {
            // Left container (Clock / Native BilingualLyricView)
            Row(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxWidth(if (islandShowing) 0.37f else 0.46f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!showLyric || !config.hideClock) {
                    Text(
                        text = "01:08",
                        color = fgColor,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(end = 6.dp)
                    )
                }

                AndroidView(
                    factory = { ctx ->
                        BilingualLyricView(ctx).apply {
                            layoutParams = FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.WRAP_CONTENT,
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                Gravity.CENTER_VERTICAL
                            )
                        }
                    },
                    update = { view ->
                        view.visibility = if (showLyric) View.VISIBLE else View.GONE
                        view.setTintColor(fgColorInt)
                        view.setIslandConstraint(active = islandShowing && config.islandAvoidanceMode == IslandAvoidanceMode.SHRINK)
                        view.applyConfig(config)
                        view.setTrackLinesForVerticalMode(track.lines, lineIndex)
                        if (showLyric) {
                            view.updateLyricLine(
                                main = line.main,
                                sub = line.sub,
                                durationMs = line.durationMs,
                                animate = true,
                                lineIndex = lineIndex,
                                isTimed = true
                            )
                            view.updateLineProgress(karaokeProgress, isTimed = true, charProgress = charProgress)
                        }
                    },
                    modifier = Modifier.height(40.dp)
                )
            }

            // Center punch hole / HyperIsland pill
            Box(modifier = Modifier.align(Alignment.Center)) {
                if (islandShowing) {
                    Row(
                        modifier = Modifier
                            .height(22.dp)
                            .clip(RoundedCornerShape(99.dp))
                            .background(Color(0xEB0C0E13))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(99.dp))
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF4D8DFF))
                        )
                        Text("02:14", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(13.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF07080B))
                            .border(1.dp, Color.White.copy(alpha = 0.15f), CircleShape)
                    )
                }
            }

            // Right system status indicators
            Row(
                modifier = Modifier.align(Alignment.CenterEnd),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text("5G", color = fgColor, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Box(
                    modifier = Modifier
                        .border(1.dp, fgColor, RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                ) {
                    Text("86", color = fgColor, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // Song + Wallpaper + Island quick switches
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("日+中", "英+中", "韩+中").forEachIndexed { idx, label ->
                FilterChip(
                    selected = songIndex == idx,
                    onClick = { onSelectSong(idx) },
                    label = { Text(label, fontSize = 11.sp) }
                )
            }
            Spacer(Modifier.weight(1f))
            FilterChip(
                selected = islandShowing,
                onClick = onToggleIsland,
                label = { Text("模拟超级岛", fontSize = 11.sp) }
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PreviewWallpaper.entries.forEach { wp ->
                FilterChip(
                    selected = wallpaper == wp,
                    onClick = { onSelectWallpaper(wp) },
                    label = { Text(wp.label, fontSize = 11.sp) }
                )
            }
        }

        // Playback controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(onClick = onPrevLine, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, contentDescription = null, modifier = Modifier.size(16.dp))
                Text("上一句", fontSize = 12.sp)
            }
            Button(onClick = onTogglePlay, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)) {
                Icon(
                    imageVector = if (playing) Icons.Rounded.Close else Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(if (playing) "暂停(恢复时钟)" else "播放(隐藏时钟)", fontSize = 12.sp)
            }
            OutlinedButton(onClick = onNextLine, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                Text("下一句", fontSize = 12.sp)
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    badge: String,
    content: @Composable () -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = 12.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.8f),
                    shape = RoundedCornerShape(99.dp)
                ) {
                    Text(
                        text = badge,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
            content()
        }
    }
}

@Composable
private fun ConfigSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(valueText, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.onSurface)
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary
            )
        )
    }
}

@Composable
private fun ConfigSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
