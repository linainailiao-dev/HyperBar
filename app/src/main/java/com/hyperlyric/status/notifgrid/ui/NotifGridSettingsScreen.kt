package com.hyperlyric.status.notifgrid.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hyperlyric.status.common.ipc.SystemUiStatus
import com.hyperlyric.status.common.ui.ConfigSliderRow
import com.hyperlyric.status.common.ui.ConfigSwitchRow
import com.hyperlyric.status.common.ui.Md3Switch
import com.hyperlyric.status.common.ui.SectionCard
import com.hyperlyric.status.notifgrid.model.NotifGridConfig
import com.hyperlyric.status.notifgrid.model.NotifGridMode
import com.hyperlyric.status.notifgrid.preview.NotifGridPreviewCard
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun NotifGridSettingsScreen(
    grid: NotifGridConfig,
    coexistWithLyrics: Boolean,
    status: SystemUiStatus,
    onUpdate: ((NotifGridConfig) -> NotifGridConfig) -> Unit,
    onRefresh: () -> Unit,
    onCoexistChange: (Boolean) -> Unit,
    onBack: () -> Unit
) {
    var sampleCount by remember { mutableIntStateOf(6) }
    var previewLight by remember { mutableStateOf(false) }
    var previewIsland by remember { mutableStateOf(true) }
    var previewCoexist by remember { mutableStateOf(coexistWithLyrics) }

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
                            text = "状态栏通知四宫格",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                        )
                        Text(
                            text = "四个一组 2×2 紧凑折叠",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = {
                        onUpdate { NotifGridConfig(enabled = it.enabled) }
                    }) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "恢复默认通知四宫格配置",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Md3Switch(
                        checked = grid.enabled,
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
            // 1. Live SystemUI Hook Status for Notification Grid
            item {
                val active = status.connected && status.notifGridHooked
                val tint = if (active) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    border = BorderStroke(1.dp, tint.copy(alpha = 0.35f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = if (active) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                                contentDescription = null,
                                tint = tint,
                                modifier = Modifier.size(24.dp)
                            )
                            Column {
                                Text(
                                    text = if (active) "通知容器 Hook 已就绪" else "等待 SystemUI 挂载通知容器",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = status.notifGridDebugInfo.ifBlank {
                                        if (grid.enabled) "已开启，收到通知后自动以 2×2 宫格渲染" else "当前已关闭（使用系统原生单排图标）"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        IconButton(onClick = onRefresh) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "刷新诊断")
                        }
                    }
                }
            }

            // 2. Interactive 2x2 vs Native Preview Card
            item {
                NotifGridPreviewCard(
                    grid = grid,
                    sampleCount = sampleCount,
                    lightMode = previewLight,
                    islandShowing = previewIsland,
                    lyricCoexist = previewCoexist,
                    onDecCount = { sampleCount = (sampleCount - 1).coerceAtLeast(0) },
                    onIncCount = { sampleCount = (sampleCount + 1).coerceAtMost(12) },
                    onPresetCount = { sampleCount = it },
                    onToggleLight = { previewLight = !previewLight },
                    onToggleIsland = { previewIsland = !previewIsland },
                    onToggleCoexist = { previewCoexist = !previewCoexist }
                )
            }

            // 3. Grouping Mode Selection
            item {
                SectionCard(title = "宫格分组模式", badge = "4 种样式") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        NotifGridMode.entries.forEach { mode ->
                            FilterChip(
                                selected = grid.mode == mode,
                                onClick = {
                                    onUpdate { it.copy(mode = mode) }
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
                        text = grid.mode.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 4. Size & Coexistence Tuning
            item {
                SectionCard(title = "尺寸微调与共存策略", badge = "实时热生效") {
                    ConfigSwitchRow(
                        title = "仅 2 条通知时单行排布 (1×2)",
                        subtitle = "关闭则始终按标准 2×2 网格从左上开始填充",
                        checked = grid.compactTwoIcons,
                        onCheckedChange = { c ->
                            onUpdate { it.copy(compactTwoIcons = c) }
                        }
                    )
                    ConfigSwitchRow(
                        title = "放歌词时与状态栏歌词同屏共存",
                        subtitle = "开启后显示歌词时不再隐藏左侧通知区，两者并排且自动避让超级岛",
                        checked = coexistWithLyrics,
                        onCheckedChange = { coexist ->
                            previewCoexist = coexist
                            onCoexistChange(coexist)
                        }
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                    )
                    ConfigSliderRow(
                        label = "单个小图标尺寸",
                        valueText = "${"%.1f".format(grid.miniIconSizeDp)} dp",
                        value = grid.miniIconSizeDp,
                        valueRange = 7.0f..11.0f,
                        onValueChange = { v ->
                            val snapped = (v * 2f).roundToInt() / 2f
                            onUpdate { it.copy(miniIconSizeDp = snapped) }
                        }
                    )
                    ConfigSliderRow(
                        label = "宫格内图标间距",
                        valueText = "${"%.1f".format(grid.cellGapDp)} dp",
                        value = grid.cellGapDp,
                        valueRange = 1.0f..3.5f,
                        onValueChange = { v ->
                            val snapped = (v * 2f).roundToInt() / 2f
                            onUpdate { it.copy(cellGapDp = snapped) }
                        }
                    )
                    ConfigSliderRow(
                        label = "组与组之间间距",
                        valueText = "${"%.1f".format(grid.groupGapDp)} dp",
                        value = grid.groupGapDp,
                        valueRange = 3.0f..10.0f,
                        onValueChange = { v ->
                            val snapped = (v * 2f).roundToInt() / 2f
                            onUpdate { it.copy(groupGapDp = snapped) }
                        }
                    )
                    if (grid.mode != NotifGridMode.SINGLE_BADGE) {
                        ConfigSliderRow(
                            label = "最多显示宫格组数",
                            valueText = "${grid.maxGroups} 组（最多 ${grid.maxGroups * 4} 条）",
                            value = grid.maxGroups.toFloat(),
                            valueRange = 1f..3f,
                            onValueChange = { v ->
                                val snapped = v.roundToInt().coerceIn(1, 3)
                                onUpdate { it.copy(maxGroups = snapped) }
                            }
                        )
                    }
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}
