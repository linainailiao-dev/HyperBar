package com.hyperlyric.status.lyric.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hyperlyric.status.common.ipc.SystemUiStatus
import com.hyperlyric.status.common.ui.ConfigSliderRow
import com.hyperlyric.status.common.ui.ConfigSwitchRow
import com.hyperlyric.status.common.ui.Md3Switch
import com.hyperlyric.status.common.ui.SectionCard
import com.hyperlyric.status.lyric.color.LyricColorPanel
import com.hyperlyric.status.lyric.island.IslandAvoidanceMode
import com.hyperlyric.status.lyric.island.LeftIslandSettingsCard
import com.hyperlyric.status.lyric.model.AnimationMode
import com.hyperlyric.status.lyric.model.LyricConfig
import com.hyperlyric.status.lyric.model.TimedLyricTrack
import com.hyperlyric.status.lyric.preview.DemoTracks
import com.hyperlyric.status.lyric.preview.InteractiveStatusBarPreviewCard
import com.hyperlyric.status.lyric.preview.PreviewWallpaper
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun LyricSettingsScreen(
    config: LyricConfig,
    status: SystemUiStatus,
    onUpdate: ((LyricConfig) -> LyricConfig) -> Unit,
    onRefresh: () -> Unit,
    onRematch: () -> Boolean,
    onStartTest: (Int, TimedLyricTrack) -> Boolean,
    onStopTest: () -> Boolean,
    isTestingRealStatusBar: Boolean,
    onTestingChanged: (Boolean) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    fun failed(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()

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
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回主页"
                        )
                    }
                },
                title = {
                    Column {
                        Text(
                            text = "状态栏双语歌词",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                        )
                        Text(
                            text = "时钟位双语对照 · 多源融合",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = {
                        onUpdate { LyricConfig() }
                    }) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "恢复默认歌词配置",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Md3Switch(
                        checked = config.enabled,
                        onCheckedChange = { enabled ->
                            onUpdate { it.copy(enabled = enabled) }
                        },
                        modifier = Modifier.padding(end = 12.dp)
                    )
                }
            )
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
                    lyricEnabled = config.enabled,
                    isTestingRealStatusBar = isTestingRealStatusBar,
                    onRefresh = onRefresh,
                    onRematchLyric = { if (!onRematch()) failed("重匹歌词请求未能发出") },
                    onToggleRealTest = {
                        if (isTestingRealStatusBar) {
                            if (onStopTest()) onTestingChanged(false) else failed("停止测试请求未能发出")
                        } else {
                            if (onStartTest(previewSongIndex, activeTrack)) onTestingChanged(true)
                            else failed("歌词测试未能发出")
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
                        if (isTestingRealStatusBar && !onStartTest(idx, DemoTracks.tracks[idx])) {
                            failed("未能切换状态栏测试歌曲")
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

            item {
                LeftIslandSettingsCard(config.leftIsland) { change ->
                    onUpdate { it.copy(leftIsland = change(it.leftIsland)) }
                }
            }

            // Standard and 3D effects share one persisted selection.
            item {
                SectionCard(title = "歌词动画与无限滚动", badge = "${AnimationMode.entries.size} 种模式") {
                    for (is3d in listOf(true, false)) {
                        Text(
                            text = if (is3d) "3D 歌词" else "经典动画与滚动",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AnimationMode.entries.filter { it.is3d == is3d }.forEach { mode ->
                                val selected = config.animationMode == mode
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        onUpdate { it.copy(animationMode = mode) }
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
                        if (config.animationMode.is3d == is3d) {
                            Text(
                                text = config.animationMode.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    ConfigSliderRow(
                        label = "切句动画时长",
                        valueText = "${config.swapDurationMs} ms",
                        value = config.swapDurationMs.toFloat(),
                        valueRange = 180f..600f,
                        onValueChange = { v ->
                            val snapped = (v / 20f).roundToInt() * 20
                            onUpdate { it.copy(swapDurationMs = snapped) }
                        }
                    )
                    ConfigSliderRow(
                        label = "无限滚动速度",
                        valueText = "${config.scrollSpeedDpPerSec.roundToInt()} dp/s",
                        value = config.scrollSpeedDpPerSec,
                        valueRange = 20f..90f,
                        onValueChange = { v ->
                            val snapped = (v / 2f).roundToInt() * 2f
                            onUpdate { it.copy(scrollSpeedDpPerSec = snapped) }
                        }
                    )
                }
            }

            item {
                LyricColorPanel(config) { colors ->
                    onUpdate { it.copy(lyricColors = colors) }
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
                            onUpdate { it.copy(mainTextSizeSp = snapped) }
                        }
                    )
                    ConfigSliderRow(
                        label = "翻译字号",
                        valueText = "${"%.1f".format(config.subTextSizeSp)} sp",
                        value = config.subTextSizeSp,
                        valueRange = 7.5f..11.0f,
                        onValueChange = { v ->
                            val snapped = (v * 2f).roundToInt() / 2f
                            onUpdate { it.copy(subTextSizeSp = snapped) }
                        }
                    )
                    ConfigSliderRow(
                        label = "主歌词粗细",
                        valueText = formatFontWeight(config.mainFontWeight),
                        value = config.mainFontWeight.toFloat(),
                        valueRange = 300f..900f,
                        onValueChange = { v ->
                            val snapped = ((v / 50f).roundToInt() * 50).coerceIn(300, 900)
                            onUpdate { it.copy(mainFontWeight = snapped) }
                        }
                    )
                    ConfigSliderRow(
                        label = "翻译粗细",
                        valueText = formatFontWeight(config.subFontWeight),
                        value = config.subFontWeight.toFloat(),
                        valueRange = 300f..900f,
                        onValueChange = { v ->
                            val snapped = ((v / 50f).roundToInt() * 50).coerceIn(300, 900)
                            onUpdate { it.copy(subFontWeight = snapped) }
                        }
                    )
                    ConfigSliderRow(
                        label = "双行间距",
                        valueText = "${"%.1f".format(config.lineGapDp)} dp",
                        value = config.lineGapDp,
                        valueRange = 0f..4.0f,
                        onValueChange = { v ->
                            val snapped = (v * 2f).roundToInt() / 2f
                            onUpdate { it.copy(lineGapDp = snapped) }
                        }
                    )
                    ConfigSliderRow(
                        label = "歌词区最大宽度",
                        valueText = "${config.maxWidthDp} dp",
                        value = config.maxWidthDp.toFloat(),
                        valueRange = 96f..200f,
                        onValueChange = { v ->
                            val snapped = (v / 4f).roundToInt() * 4
                            onUpdate { it.copy(maxWidthDp = snapped) }
                        }
                    )
                    ConfigSliderRow(
                        label = "翻译透明度",
                        valueText = "${(config.subOpacity * 100).roundToInt()}%",
                        value = config.subOpacity,
                        valueRange = 0.50f..1.0f,
                        onValueChange = { v ->
                            val snapped = (v * 50f).roundToInt() / 50f
                            onUpdate { it.copy(subOpacity = snapped) }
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
                        onCheckedChange = { c -> onUpdate { it.copy(karaokeEnabled = c) } }
                    )
                    ConfigSwitchRow(
                        title = "柔光玻璃微底胶囊",
                        subtitle = "随壁纸深浅自动适配半透边框底色",
                        checked = config.glassPillEnabled,
                        onCheckedChange = { c -> onUpdate { it.copy(glassPillEnabled = c) } }
                    )
                    ConfigSwitchRow(
                        title = "长句滚动跟随歌词进度",
                        subtitle = "唱到显示区中部后才平滑跟随滚动，不提前滚走（横向无限跑马灯模式除外）",
                        checked = config.syncScrollToLyric,
                        onCheckedChange = { c -> onUpdate { it.copy(syncScrollToLyric = c) } }
                    )
                    ConfigSwitchRow(
                        title = "无时间轴长句无缝无限滚动",
                        subtitle = "车载/通知单行歌词或关闭进度跟随时，超长句首尾无缝跑马灯",
                        checked = config.infiniteMarquee,
                        onCheckedChange = { c -> onUpdate { it.copy(infiniteMarquee = c) } }
                    )
                    ConfigSwitchRow(
                        title = "显示双语翻译行",
                        subtitle = "关闭后仅居中单行显示主歌词",
                        checked = config.showTranslation,
                        onCheckedChange = { c -> onUpdate { it.copy(showTranslation = c) } }
                    )
                }
            }

            // 5. HyperOS 4 Clock Replacement & Island Avoidance
            item {
                SectionCard(title = "HyperOS 4 状态栏交互与避让", badge = "SystemUI") {
                    ConfigSwitchRow(
                        title = "显示歌词时隐藏时钟",
                        subtitle = "歌词与时间在同侧时隐藏时钟释放空间；分居两侧时自动保留时间",
                        checked = config.hideClock,
                        onCheckedChange = { c -> onUpdate { it.copy(hideClock = c) } }
                    )
                    ConfigSwitchRow(
                        title = "隐藏/恢复时钟平滑过渡",
                        subtitle = "关闭则瞬切显示或恢复时钟",
                        checked = config.animateClockSwitch,
                        onCheckedChange = { c -> onUpdate { it.copy(animateClockSwitch = c) } }
                    )
                    ConfigSwitchRow(
                        title = "显示歌词时隐藏左侧通知图标",
                        subtitle = "腾出挖孔左侧全部空间，歌词结束后自动恢复",
                        checked = config.hideNotificationIcons,
                        onCheckedChange = { c -> onUpdate { it.copy(hideNotificationIcons = c) } }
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
                                onClick = { onUpdate { it.copy(islandAvoidanceMode = mode) } },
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
                        title = "在线双语词库",
                        subtitle = "切歌时在线匹配逐字歌词与翻译，优先使用当前播放器的词源",
                        checked = config.enableOnlineLookup,
                        onCheckedChange = { c -> onUpdate { it.copy(enableOnlineLookup = c) } }
                    )
                    ConfigSwitchRow(
                        title = "系统通知栏歌词通道",
                        subtitle = "拦截状态栏歌词通知，用于实时歌词兜底展示",
                        checked = config.enableNotificationLyric,
                        onCheckedChange = { c -> onUpdate { it.copy(enableNotificationLyric = c) } }
                    )
                    ConfigSwitchRow(
                        title = "车载蓝牙歌词通道",
                        subtitle = "识别 MediaMetadata.TITLE 动态刷新，车载/蓝牙自动兜底",
                        checked = config.enableCarLyric,
                        onCheckedChange = { c -> onUpdate { it.copy(enableCarLyric = c) } }
                    )
                    ConfigSwitchRow(
                        title = "兼容外部歌词协议",
                        subtitle = "接收 SuperLyric / Lyric_Server / 自定义广播推送（最高优先级）",
                        checked = config.enableExternalProtocol,
                        onCheckedChange = { c -> onUpdate { it.copy(enableExternalProtocol = c) } }
                    )
                    Text(
                        text = "通知和车载歌词用于实时兜底，不按到达时间自动改写时间轴。需要微调时请使用下方手动偏移。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))
                    ConfigSliderRow(
                        label = "手动时间轴偏移",
                        valueText = "${if (config.lyricOffsetMs >= 0) "+" else ""}${config.lyricOffsetMs} ms",
                        value = config.lyricOffsetMs.toFloat(),
                        valueRange = -3000f..3000f,
                        onValueChange = { v ->
                            val snapped = (v / 100f).roundToInt() * 100
                            onUpdate { it.copy(lyricOffsetMs = snapped) }
                        }
                    )
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

private fun formatFontWeight(weight: Int): String {
    val label = when {
        weight <= 350 -> "细体"
        weight <= 450 -> "常规"
        weight <= 550 -> "中等"
        weight <= 650 -> "半粗"
        weight <= 750 -> "粗体"
        weight <= 850 -> "特粗"
        else -> "极粗"
    }
    return "$weight · $label"
}
