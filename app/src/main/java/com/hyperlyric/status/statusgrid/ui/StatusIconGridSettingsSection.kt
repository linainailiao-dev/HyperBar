package com.hyperlyric.status.statusgrid.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hyperlyric.status.common.ipc.SystemUiStatus
import com.hyperlyric.status.common.ui.ConfigSliderRow
import com.hyperlyric.status.common.ui.ConfigSwitchRow
import com.hyperlyric.status.common.ui.SectionCard
import com.hyperlyric.status.notifgrid.model.NotifGridMode
import com.hyperlyric.status.statusgrid.model.StatusIconGridConfig
import kotlin.math.min
import kotlin.math.roundToInt

private val SAMPLE_STATUS_GLYPHS = listOf(
    "蓝", "闹", "静", "N", "V", "热", "耳", "定", "免", "省", "HD", "录"
)

@Composable
internal fun StatusIconGridStatusCard(
    status: SystemUiStatus,
    onRefresh: () -> Unit
) {
    val active = status.connected && status.statusGridHooked
    val tint = if (active) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.25f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = if (active) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (active) "右侧系统状态四宫格已挂载" else "等待系统图标容器连接",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = status.statusGridDebugInfo.ifBlank {
                        if (status.connected) "尚未启用右侧系统状态四合一" else "未连接到系统界面"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onRefresh) {
                Icon(Icons.Rounded.Refresh, contentDescription = "刷新诊断")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StatusIconGridModeCard(
    config: StatusIconGridConfig,
    onUpdate: ((StatusIconGridConfig) -> StatusIconGridConfig) -> Unit
) {
    SectionCard(title = "系统状态宫格模式", badge = "4 种样式") {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            NotifGridMode.entries.forEach { mode ->
                FilterChip(
                    selected = config.mode == mode,
                    onClick = { onUpdate { it.copy(mode = mode) } },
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
            text = config.mode.description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun StatusIconGridTuningCard(
    config: StatusIconGridConfig,
    onUpdate: ((StatusIconGridConfig) -> StatusIconGridConfig) -> Unit
) {
    SectionCard(title = "尺寸微调与避让策略", badge = "实时热生效") {
        ConfigSwitchRow(
            title = "启用右侧系统状态四合一",
            subtitle = "折叠蓝牙、闹钟、静音、NFC、VPN、热点、定位等图标；保留 Wi-Fi、蜂窝信号、网速与电量",
            checked = config.enabled,
            onCheckedChange = { enabled -> onUpdate { it.copy(enabled = enabled) } }
        )
        ConfigSwitchRow(
            title = "仅 2 个图标时单行排布 (1×2)",
            subtitle = "关闭则始终按标准 2×2 网格从左上开始填充",
            checked = config.compactTwoIcons,
            onCheckedChange = { c -> onUpdate { it.copy(compactTwoIcons = c) } }
        )
        ConfigSwitchRow(
            title = "自动避让超级岛",
            subtitle = "超级岛展开占宽时自动减少宫格组数或暂隐，避免重叠",
            checked = config.avoidIsland,
            onCheckedChange = { avoid -> onUpdate { it.copy(avoidIsland = avoid) } }
        )
        HorizontalDivider(
            modifier = Modifier.padding(vertical = 8.dp),
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
        )
        ConfigSliderRow(
            label = "单个小图标尺寸",
            valueText = "${"%.1f".format(config.miniIconSizeDp)} dp",
            value = config.miniIconSizeDp,
            valueRange = 6.5f..10.5f,
            onValueChange = { v ->
                val snapped = (v * 2f).roundToInt() / 2f
                onUpdate { it.copy(miniIconSizeDp = snapped) }
            }
        )
        ConfigSliderRow(
            label = "宫格内图标间距",
            valueText = "${"%.1f".format(config.cellGapDp)} dp",
            value = config.cellGapDp,
            valueRange = 1.0f..3.5f,
            onValueChange = { v ->
                val snapped = (v * 2f).roundToInt() / 2f
                onUpdate { it.copy(cellGapDp = snapped) }
            }
        )
        ConfigSliderRow(
            label = "组与组之间间距",
            valueText = "${"%.1f".format(config.groupGapDp)} dp",
            value = config.groupGapDp,
            valueRange = 3.0f..10.0f,
            onValueChange = { v ->
                val snapped = (v * 2f).roundToInt() / 2f
                onUpdate { it.copy(groupGapDp = snapped) }
            }
        )
        if (config.mode != NotifGridMode.SINGLE_BADGE) {
            ConfigSliderRow(
                label = "最多显示宫格组数",
                valueText = "${config.maxGroups} 组（最多 ${config.maxGroups * 4} 个）",
                value = config.maxGroups.toFloat(),
                valueRange = 1f..3f,
                onValueChange = { v ->
                    val snapped = v.roundToInt().coerceIn(1, 3)
                    onUpdate { it.copy(maxGroups = snapped) }
                }
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "仅作用于主状态栏右侧系统图标，与状态栏三合一完全兼容；下拉控制中心时仍保留完整原尺寸图标。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun ComposeStatusIconGridPreviewStrip(
    count: Int,
    config: StatusIconGridConfig,
    islandShowing: Boolean,
    fgColor: Color,
    pillBg: Color,
    pillBorder: Color
) {
    val items = SAMPLE_STATUS_GLYPHS.take(count.coerceIn(0, SAMPLE_STATUS_GLYPHS.size))
    if (items.isEmpty()) return

    if (!config.enabled) {
        val visibleLimit = if (islandShowing) 1 else 2
        Row(
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.take(visibleLimit).forEach { label ->
                Box(
                    modifier = Modifier
                        .size(13.dp)
                        .clip(RoundedCornerShape(3.5.dp))
                        .background(fgColor.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(label, color = fgColor, fontSize = 7.sp, fontWeight = FontWeight.Bold)
                }
            }
            if (items.size > visibleLimit) {
                Box(
                    modifier = Modifier
                        .size(3.5.dp)
                        .clip(CircleShape)
                        .background(fgColor.copy(alpha = 0.72f))
                )
            }
        }
        return
    }

    if (config.mode == NotifGridMode.SMART_HYBRID && items.size == 1) {
        Box(
            modifier = Modifier
                .size(14.dp)
                .clip(RoundedCornerShape(3.5.dp))
                .background(fgColor.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center
        ) {
            Text(items[0], color = fgColor, fontSize = 7.5.sp, fontWeight = FontWeight.Bold)
        }
        return
    }

    val usePill = config.mode == NotifGridMode.PILL_2X2 || config.mode == NotifGridMode.SINGLE_BADGE
    val miniDp = config.miniIconSizeDp.dp
    val cellGap = config.cellGapDp.dp
    val groupGap = config.groupGapDp.dp

    if (config.mode == NotifGridMode.SINGLE_BADGE) {
        val hasMore = items.size > 4
        val chunk = if (hasMore) items.take(3) else items
        val moreLabel = if (items.size - 3 > 9) "9+" else "+${items.size - 3}"
        StatusClusterBox(
            chunk = chunk,
            moreBadgeText = if (hasMore) moreLabel else null,
            usePill = true,
            compactTwo = config.compactTwoIcons && !hasMore && chunk.size <= 2,
            miniDp = miniDp,
            cellGap = cellGap,
            fgColor = fgColor,
            pillBg = pillBg,
            pillBorder = pillBorder
        )
        return
    }

    val effectiveMaxGroups = if (islandShowing && config.avoidIsland) {
        min(config.maxGroups.coerceIn(1, 3), 1)
    } else {
        config.maxGroups.coerceIn(1, 3)
    }
    val maxShown = effectiveMaxGroups * 4
    val shown = items.take(maxShown)
    val overflow = (items.size - shown.size).coerceAtLeast(0)

    Row(
        horizontalArrangement = Arrangement.spacedBy(groupGap),
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (i in shown.indices step 4) {
            val isLast = i + 4 >= shown.size
            val inlineOverflow = isLast && overflow > 0 && islandShowing && config.avoidIsland
            val chunk = if (inlineOverflow) shown.subList(i, min(i + 3, shown.size))
            else shown.subList(i, min(i + 4, shown.size))
            val badgeText = if (inlineOverflow) {
                val extra = items.size - (effectiveMaxGroups * 4 - 1)
                if (extra > 9) "9+" else "+$extra"
            } else {
                null
            }
            StatusClusterBox(
                chunk = chunk,
                moreBadgeText = badgeText,
                usePill = usePill,
                compactTwo = config.compactTwoIcons && !inlineOverflow && chunk.size <= 2,
                miniDp = miniDp,
                cellGap = cellGap,
                fgColor = fgColor,
                pillBg = pillBg,
                pillBorder = pillBorder
            )
        }
        if (overflow > 0 && !(islandShowing && config.avoidIsland)) {
            Box(
                modifier = Modifier
                    .height(13.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(pillBg)
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "+$overflow",
                    color = fgColor,
                    fontSize = 7.5.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 8.sp
                )
            }
        }
    }
}

@Composable
private fun StatusClusterBox(
    chunk: List<String>,
    moreBadgeText: String?,
    usePill: Boolean,
    compactTwo: Boolean,
    miniDp: Dp,
    cellGap: Dp,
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
            StatusMiniCell(chunk.getOrNull(0), null, miniDp, fgColor, pillBg)
            StatusMiniCell(chunk.getOrNull(1), null, miniDp, fgColor, pillBg)
        }
        if (!compactTwo) {
            Row(horizontalArrangement = Arrangement.spacedBy(cellGap)) {
                StatusMiniCell(chunk.getOrNull(2), null, miniDp, fgColor, pillBg)
                StatusMiniCell(chunk.getOrNull(3), moreBadgeText, miniDp, fgColor, pillBg)
            }
        }
    }
}

@Composable
private fun StatusMiniCell(
    glyph: String?,
    badgeText: String?,
    size: Dp,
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
                    fontSize = 5.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    lineHeight = 6.5.sp
                )
            }
        }
        glyph != null -> {
            Box(
                modifier = Modifier
                    .size(size)
                    .clip(RoundedCornerShape(size * 0.26f))
                    .background(fgColor.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = glyph,
                    color = fgColor,
                    fontSize = 5.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 5.5.sp
                )
            }
        }
        else -> Spacer(modifier = Modifier.size(size))
    }
}
