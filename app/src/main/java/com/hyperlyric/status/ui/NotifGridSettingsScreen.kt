package com.hyperlyric.status.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hyperlyric.status.data.ConfigRepository
import com.hyperlyric.status.model.LyricConfig
import com.hyperlyric.status.model.NotifGridConfig
import com.hyperlyric.status.model.NotifGridMode
import com.hyperlyric.status.model.SystemUiStatus
import kotlin.math.min
import kotlin.math.roundToInt

private data class SampleNotifIcon(val label: String, val color: Color)

private val SAMPLE_NOTIF_ICONS = listOf(
    SampleNotifIcon("微", Color(0xFF07C160)),
    SampleNotifIcon("Q", Color(0xFF12B7F5)),
    SampleNotifIcon("淘", Color(0xFFFF5000)),
    SampleNotifIcon("美", Color(0xFFFFC300)),
    SampleNotifIcon("B", Color(0xFFFB7299)),
    SampleNotifIcon("博", Color(0xFFE6162D)),
    SampleNotifIcon("钉", Color(0xFF0089FF)),
    SampleNotifIcon("红", Color(0xFFFF2442)),
    SampleNotifIcon("信", Color(0xFF34C759)),
    SampleNotifIcon("历", Color(0xFFFF3B30)),
    SampleNotifIcon("邮", Color(0xFF5856D6)),
    SampleNotifIcon("下", Color(0xFF007AFF))
)

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun NotifGridSettingsScreen(
    config: LyricConfig,
    status: SystemUiStatus,
    configRepository: ConfigRepository,
    onBack: () -> Unit
) {
    val grid = config.notifGrid
    var sampleCount by remember { mutableIntStateOf(6) }
    var previewLight by remember { mutableStateOf(false) }
    var previewIsland by remember { mutableStateOf(true) }
    var previewCoexist by remember { mutableStateOf(!config.hideNotificationIcons) }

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
                        configRepository.updateConfig { it.copy(notifGrid = NotifGridConfig(enabled = it.notifGrid.enabled)) }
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
                            configRepository.updateConfig { it.copy(notifGrid = it.notifGrid.copy(enabled = enabled)) }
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
                        IconButton(onClick = { configRepository.pingSystemUi() }) {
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
                                    configRepository.updateConfig {
                                        it.copy(notifGrid = it.notifGrid.copy(mode = mode))
                                    }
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
                            configRepository.updateConfig { it.copy(notifGrid = it.notifGrid.copy(compactTwoIcons = c)) }
                        }
                    )
                    ConfigSwitchRow(
                        title = "放歌词时与状态栏歌词同屏共存",
                        subtitle = "开启后显示歌词时不再隐藏左侧通知区，两者并排且自动避让超级岛",
                        checked = !config.hideNotificationIcons,
                        onCheckedChange = { coexist ->
                            previewCoexist = coexist
                            configRepository.updateConfig { it.copy(hideNotificationIcons = !coexist) }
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
                            configRepository.updateConfig { it.copy(notifGrid = it.notifGrid.copy(miniIconSizeDp = snapped)) }
                        }
                    )
                    ConfigSliderRow(
                        label = "宫格内图标间距",
                        valueText = "${"%.1f".format(grid.cellGapDp)} dp",
                        value = grid.cellGapDp,
                        valueRange = 1.0f..3.5f,
                        onValueChange = { v ->
                            val snapped = (v * 2f).roundToInt() / 2f
                            configRepository.updateConfig { it.copy(notifGrid = it.notifGrid.copy(cellGapDp = snapped)) }
                        }
                    )
                    ConfigSliderRow(
                        label = "组与组之间间距",
                        valueText = "${"%.1f".format(grid.groupGapDp)} dp",
                        value = grid.groupGapDp,
                        valueRange = 3.0f..10.0f,
                        onValueChange = { v ->
                            val snapped = (v * 2f).roundToInt() / 2f
                            configRepository.updateConfig { it.copy(notifGrid = it.notifGrid.copy(groupGapDp = snapped)) }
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
                                configRepository.updateConfig { it.copy(notifGrid = it.notifGrid.copy(maxGroups = snapped)) }
                            }
                        )
                    }
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun NotifGridPreviewCard(
    grid: NotifGridConfig,
    sampleCount: Int,
    lightMode: Boolean,
    islandShowing: Boolean,
    lyricCoexist: Boolean,
    onDecCount: () -> Unit,
    onIncCount: () -> Unit,
    onPresetCount: (Int) -> Unit,
    onToggleLight: () -> Unit,
    onToggleIsland: () -> Unit,
    onToggleCoexist: () -> Unit
) {
    val bgBrush = if (lightMode) {
        Brush.horizontalGradient(listOf(Color(0xFFE9F0FA), Color(0xFFF3EFE8), Color(0xFFE5EEFA)))
    } else {
        Brush.horizontalGradient(listOf(Color(0xFF121A30), Color(0xFF1F2A48), Color(0xFF101624)))
    }
    val fgColor = if (lightMode) Color(0xFF121826) else Color.White
    val pillBg = if (lightMode) Color(0x160F172A) else Color(0x26FFFFFF)
    val pillBorder = if (lightMode) Color(0x220F172A) else Color(0x30FFFFFF)
    val items = SAMPLE_NOTIF_ICONS.take(sampleCount)

    // Estimate width savings
    val nativeWidthDp = if (sampleCount == 0) 0 else sampleCount * 15 + (sampleCount - 1) * 5
    val usePill = grid.mode == NotifGridMode.PILL_2X2 || grid.mode == NotifGridMode.SINGLE_BADGE
    val singleClusterDp = grid.miniIconSizeDp * 2f + grid.cellGapDp + if (usePill) 4.4f else 0f
    val gridWidthDp = when {
        sampleCount == 0 -> 0
        !grid.enabled -> nativeWidthDp
        grid.mode == NotifGridMode.SMART_HYBRID && sampleCount == 1 -> 15
        grid.mode == NotifGridMode.SINGLE_BADGE -> singleClusterDp.roundToInt()
        else -> {
            val shown = min(sampleCount, grid.maxGroups * 4)
            val groups = (shown + 3) / 4
            var w = groups * singleClusterDp + (groups - 1) * grid.groupGapDp
            if (sampleCount > shown) w += grid.groupGapDp + 19f
            w.roundToInt()
        }
    }
    val savedPct = if (nativeWidthDp > 0 && grid.enabled) {
        ((1f - gridWidthDp.toFloat() / nativeWidthDp.toFloat()) * 100f).roundToInt().coerceAtLeast(0)
    } else {
        0
    }

    SectionCard(
        title = "状态栏 2×2 宫格实时预览",
        badge = if (sampleCount == 0) "0 条通知" else if (grid.enabled) "省 $savedPct% 空间" else "原生平铺"
    ) {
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
            Row(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxWidth(if (islandShowing) 0.40f else 0.48f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (lyricCoexist) {
                    Column(modifier = Modifier.weight(1f, fill = false)) {
                        Text(
                            text = "夢ならばどれほど",
                            color = fgColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            lineHeight = 11.sp
                        )
                        Text(
                            text = "如果这一切都是梦",
                            color = fgColor.copy(alpha = 0.72f),
                            fontSize = 8.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            lineHeight = 9.sp
                        )
                    }
                } else {
                    Text(
                        text = "13:45",
                        color = fgColor,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                if (items.isNotEmpty()) {
                    if (!grid.enabled) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            items.take(3).forEach { ic ->
                                Box(
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(ic.color),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(ic.label, color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            if (items.size > 3) {
                                Box(
                                    modifier = Modifier
                                        .size(4.dp)
                                        .clip(CircleShape)
                                        .background(fgColor.copy(alpha = 0.75f))
                                )
                            }
                        }
                    } else {
                        ComposeNotifGridStrip(
                            items = items,
                            grid = grid,
                            fgColor = fgColor,
                            pillBg = pillBg,
                            pillBorder = pillBorder
                        )
                    }
                }
            }

            // Center cutout / Super Island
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

            // Right system icons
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
                    Text("91", color = fgColor, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // Width comparison strip
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "原生 $sampleCount 条约 ${nativeWidthDp}dp",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "→ 2×2 仅约 ${gridWidthDp}dp" + if (savedPct > 0) " (省 $savedPct%)" else "",
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                    color = if (savedPct > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Interactive count & scene chips
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = onDecCount,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text("-1", fontSize = 12.sp)
            }
            OutlinedButton(
                onClick = onIncCount,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(14.dp))
                Text("1", fontSize = 12.sp)
            }
            listOf(4, 8, 12).forEach { n ->
                FilterChip(
                    selected = sampleCount == n,
                    onClick = { onPresetCount(n) },
                    label = { Text("${n}条", fontSize = 11.sp) }
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChip(
                selected = islandShowing,
                onClick = onToggleIsland,
                label = { Text("模拟超级岛", fontSize = 11.sp) }
            )
            FilterChip(
                selected = lightMode,
                onClick = onToggleLight,
                label = { Text("浅色反色", fontSize = 11.sp) }
            )
            FilterChip(
                selected = lyricCoexist,
                onClick = onToggleCoexist,
                label = { Text("歌词共存", fontSize = 11.sp) }
            )
        }
    }
}

@Composable
private fun ComposeNotifGridStrip(
    items: List<SampleNotifIcon>,
    grid: NotifGridConfig,
    fgColor: Color,
    pillBg: Color,
    pillBorder: Color
) {
    if (grid.mode == NotifGridMode.SMART_HYBRID && items.size == 1) {
        Box(
            modifier = Modifier
                .size(15.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(items[0].color),
            contentAlignment = Alignment.Center
        ) {
            Text(items[0].label, color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold)
        }
        return
    }

    val usePill = grid.mode == NotifGridMode.PILL_2X2 || grid.mode == NotifGridMode.SINGLE_BADGE
    val miniDp = grid.miniIconSizeDp.dp
    val cellGap = grid.cellGapDp.dp
    val groupGap = grid.groupGapDp.dp

    if (grid.mode == NotifGridMode.SINGLE_BADGE) {
        val hasMore = items.size > 4
        val chunk = if (hasMore) items.take(3) else items
        val moreLabel = if (items.size - 3 > 9) "9+" else "+${items.size - 3}"
        SingleClusterBox(
            chunk = chunk,
            moreBadgeText = if (hasMore) moreLabel else null,
            usePill = true,
            compactTwo = grid.compactTwoIcons && !hasMore && chunk.size <= 2,
            miniDp = miniDp,
            cellGap = cellGap,
            fgColor = fgColor,
            pillBg = pillBg,
            pillBorder = pillBorder
        )
        return
    }

    val maxShown = grid.maxGroups.coerceIn(1, 3) * 4
    val shown = items.take(maxShown)
    val overflow = (items.size - shown.size).coerceAtLeast(0)

    Row(
        horizontalArrangement = Arrangement.spacedBy(groupGap),
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (i in shown.indices step 4) {
            val chunk = shown.subList(i, min(i + 4, shown.size))
            SingleClusterBox(
                chunk = chunk,
                moreBadgeText = null,
                usePill = usePill,
                compactTwo = grid.compactTwoIcons && chunk.size <= 2,
                miniDp = miniDp,
                cellGap = cellGap,
                fgColor = fgColor,
                pillBg = pillBg,
                pillBorder = pillBorder
            )
        }
        if (overflow > 0) {
            Box(
                modifier = Modifier
                    .height(14.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(pillBg)
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "+$overflow",
                    color = fgColor,
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 9.sp
                )
            }
        }
    }
}

@Composable
private fun SingleClusterBox(
    chunk: List<SampleNotifIcon>,
    moreBadgeText: String?,
    usePill: Boolean,
    compactTwo: Boolean,
    miniDp: androidx.compose.ui.unit.Dp,
    cellGap: androidx.compose.ui.unit.Dp,
    fgColor: Color,
    pillBg: Color,
    pillBorder: Color
) {
    val boxMod = if (usePill) {
        Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(pillBg)
            .border(0.75.dp, pillBorder, RoundedCornerShape(5.dp))
            .padding(2.dp)
    } else {
        Modifier
    }

    Column(
        modifier = boxMod,
        verticalArrangement = Arrangement.spacedBy(cellGap)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(cellGap)) {
            MiniCell(chunk.getOrNull(0), null, miniDp, fgColor, pillBg)
            MiniCell(chunk.getOrNull(1), null, miniDp, fgColor, pillBg)
        }
        if (!compactTwo) {
            Row(horizontalArrangement = Arrangement.spacedBy(cellGap)) {
                MiniCell(chunk.getOrNull(2), null, miniDp, fgColor, pillBg)
                MiniCell(chunk.getOrNull(3), moreBadgeText, miniDp, fgColor, pillBg)
            }
        }
    }
}

@Composable
private fun MiniCell(
    item: SampleNotifIcon?,
    badgeText: String?,
    size: androidx.compose.ui.unit.Dp,
    fgColor: Color,
    badgeBg: Color
) {
    when {
        badgeText != null -> {
            Box(
                modifier = Modifier
                    .size(size)
                    .clip(RoundedCornerShape(size * 0.28f))
                    .background(badgeBg),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = badgeText,
                    color = fgColor,
                    fontSize = 6.sp,
                    fontWeight = FontWeight.ExtraBold,
                    lineHeight = 7.sp
                )
            }
        }
        item != null -> {
            Box(
                modifier = Modifier
                    .size(size)
                    .clip(RoundedCornerShape(size * 0.26f))
                    .background(item.color),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = item.label,
                    color = Color.White,
                    fontSize = 5.5.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 6.sp
                )
            }
        }
        else -> {
            Spacer(modifier = Modifier.size(size))
        }
    }
}
