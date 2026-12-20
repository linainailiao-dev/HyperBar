package com.hyperlyric.status.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hyperlyric.status.ModuleStatus
import com.hyperlyric.status.combinedstatus.ui.CombinedStatusTile
import com.hyperlyric.status.common.config.AppConfig
import com.hyperlyric.status.common.config.ConfigRepository
import com.hyperlyric.status.common.ipc.SystemUiStatus
import com.hyperlyric.status.common.systemui.coordinator.SystemUiBindings
import com.hyperlyric.status.common.ui.ConfigSwitchRow
import com.hyperlyric.status.common.ui.HookBadge
import com.hyperlyric.status.common.ui.Md3Switch
import com.hyperlyric.status.common.ui.SectionCard
import com.hyperlyric.status.customclock.ui.CustomClockTile
import com.hyperlyric.status.statusbarorder.ui.StatusBarOrderTile
import com.hyperlyric.status.statusgrid.model.STATUS_ICON_GRID_VISIBLE

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HomeHubContent(
    config: AppConfig,
    status: SystemUiStatus,
    configRepository: ConfigRepository,
    contentPadding: PaddingValues,
    onOpenLyrics: () -> Unit,
    onOpenNotifGrid: () -> Unit,
    onOpenCombinedStatus: () -> Unit,
    onOpenStatusBarOrder: () -> Unit,
    onOpenCustomClock: () -> Unit
) {
    val active = status.isSystemUiConnected
    val plan = remember(config) { SystemUiBindings.from(config) }
    val standby = !plan.hasAnyActive
    val selfHooked = remember { ModuleStatus.isSelfHooked() }
    val statusContainer = if (active) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.errorContainer
    }
    val onStatusContainer = if (active) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onErrorContainer
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 20.dp
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. MD3 Tonal Hero Activation Status Card
        item {
            Card(
                shape = RoundedCornerShape(26.dp),
                colors = CardDefaults.cardColors(containerColor = statusContainer)
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(onStatusContainer.copy(alpha = 0.12f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (active) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                                contentDescription = null,
                                tint = onStatusContainer,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when {
                                    status.probeMessage.isNotEmpty() -> status.probeMessage
                                    !active -> "未检测到 SystemUI 心跳"
                                    standby -> "已激活 · 全部功能待机"
                                    else -> "已激活 · SystemUI (PID ${status.systemUiPid})"
                                },
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = onStatusContainer
                            )
                            Text(
                                text = if (active && standby) {
                                    "SystemUI (PID ${status.systemUiPid}) · 开启功能后自动挂载"
                                } else if (active) {
                                    val lyricState = if (config.lyric.enabled) "双语歌词开启" else "双语歌词关闭"
                                    val gridState = if (STATUS_ICON_GRID_VISIBLE) {
                                        when {
                                            config.notifGrid.enabled && config.statusIconGrid.enabled -> "通知+状态四宫格开启"
                                            config.notifGrid.enabled -> "通知四宫格开启"
                                            config.statusIconGrid.enabled -> "状态四宫格开启"
                                            else -> "四宫格关闭"
                                        }
                                    } else {
                                        if (config.notifGrid.enabled) "通知四宫格开启" else "通知四宫格关闭"
                                    }
                                    val combinedState = if (config.combinedStatus.enabled) " · 三合一开启" else ""
                                    val orderState = if (config.statusBarOrder.enabled) " · 排序开启" else ""
                                    val customClockState = if (config.customClock.enabled) " · 蓝图时钟开启" else ""
                                    val clockSecState = if (plan.clockSeconds) " · 时间显秒" else ""
                                    "$lyricState · $gridState$combinedState$orderState$customClockState$clockSecState"
                                } else if (status.probeMessage.isNotEmpty()) {
                                    "连接确认后显示当前进程的挂载状态"
                                } else if (selfHooked) {
                                    "请确认作用域勾选了「系统界面 (com.android.systemui)」并重启系统界面"
                                } else {
                                    "请在 JingMatrix/Vector 或 LSPosed 中启用 HyperBar，作用域仅勾选「系统界面」"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = onStatusContainer.copy(alpha = 0.85f)
                            )
                        }
                    }

                    if (active) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (plan.needsBar) {
                                HookBadge("状态栏挂载", status.statusBarBound)
                                HookBadge("明暗反色", status.darkHooked)
                                HookBadge("超级岛监听", status.islandHooked)
                            }
                            if (plan.needsClockVisibility) HookBadge("时钟显隐", status.clockHooked)
                            if (plan.customClock) HookBadge("自定义时钟", status.customClockAttached)
                            if (plan.clockSeconds) HookBadge("原生显秒", status.clockSecondsAttached)
                            if (plan.notificationGrid) HookBadge("通知四宫格", status.notifGridHooked)
                            if (plan.statusGrid) {
                                HookBadge("状态四宫格", status.statusGridHooked)
                            }
                            if (plan.notificationLyrics) HookBadge("通知歌词", status.notifHooked)
                            if (plan.lyrics) HookBadge("MediaSession", status.mediaHooked)
                        }
                        if (status.frameworkInfo.isNotBlank()) {
                            Text(
                                text = "运行框架：${status.frameworkInfo}",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = onStatusContainer.copy(alpha = 0.92f)
                            )
                        }
                        if (status.islandDebugInfo.isNotBlank()) {
                            Text(
                                text = "超级岛实时状态：${status.islandDebugInfo}",
                                style = MaterialTheme.typography.bodySmall,
                                color = onStatusContainer.copy(alpha = 0.88f)
                            )
                        }
                        if (config.lyric.enabled && status.widthDebugInfo.isNotBlank()) {
                            Text(
                                text = "歌词宽度诊断：${status.widthDebugInfo}",
                                style = MaterialTheme.typography.bodySmall,
                                color = onStatusContainer.copy(alpha = 0.88f)
                            )
                        }
                    }

                    if (status.deliveryMessage.isNotBlank()) {
                        Text(status.deliveryMessage, style = MaterialTheme.typography.labelSmall)
                    }
                    if (active && status.lastError.isNotBlank()) {
                        Text(
                            text = "最近诊断日志：${status.lastError}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }

        // 2. MD3 Feature Grid List Box (功能宫格列表框)
        item {
            SectionCard(title = "功能宫格", badge = "独立模块 · 点击配置") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    FeatureGridTile(
                        modifier = Modifier.weight(1f),
                        title = "状态栏双语歌词",
                        subtitle = "时钟位双语 · 12种动效\n逐字卡拉OK与对轴",
                        enabledContainer = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                        accentColor = MaterialTheme.colorScheme.primary,
                        enabled = config.lyric.enabled,
                        liveHint = if (config.lyric.enabled) {
                            status.currentTrackTitle.ifBlank {
                                if (config.lyric.leftIsland.enabled) "左置超级岛模式" else status.activeSource.ifBlank { "待机中" }
                            }
                        } else {
                            "已关闭"
                        },
                        iconContent = { LyricFeatureIcon(MaterialTheme.colorScheme.primary) },
                        onToggle = { enabled ->
                            configRepository.updateLyric { it.copy(enabled = enabled) }
                        },
                        onClick = onOpenLyrics
                    )

                    FeatureGridTile(
                        modifier = Modifier.weight(1f),
                        title = if (STATUS_ICON_GRID_VISIBLE) "图标四合一" else "通知图标四合一",
                        subtitle = if (STATUS_ICON_GRID_VISIBLE) {
                            "左侧通知 · 右侧系统状态\n2×2 折叠 · 超级岛避让"
                        } else {
                            "四个一组 2×2 紧凑折叠\n节省空间 · 多种样式"
                        },
                        enabledContainer = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.72f),
                        accentColor = MaterialTheme.colorScheme.tertiary,
                        enabled = if (STATUS_ICON_GRID_VISIBLE) {
                            config.notifGrid.enabled || config.statusIconGrid.enabled
                        } else {
                            config.notifGrid.enabled
                        },
                        liveHint = if (STATUS_ICON_GRID_VISIBLE) {
                            when {
                                config.notifGrid.enabled && config.statusIconGrid.enabled -> "通知 + 状态全开"
                                config.notifGrid.enabled -> "通知 · ${config.notifGrid.mode.label}"
                                config.statusIconGrid.enabled -> "状态 · ${config.statusIconGrid.mode.label}"
                                else -> "已关闭"
                            }
                        } else {
                            if (config.notifGrid.enabled) config.notifGrid.mode.label else "已关闭"
                        },
                        iconContent = { NotifGridFeatureIcon() },
                        onToggle = { enabled ->
                            if (!STATUS_ICON_GRID_VISIBLE) {
                                configRepository.updateNotifGrid { it.copy(enabled = enabled) }
                            } else if (enabled) {
                                configRepository.updateNotifGrid { it.copy(enabled = true) }
                            } else {
                                if (config.notifGrid.enabled) {
                                    configRepository.updateNotifGrid { it.copy(enabled = false) }
                                }
                                if (config.statusIconGrid.enabled) {
                                    configRepository.updateStatusIconGrid { it.copy(enabled = false) }
                                }
                            }
                        },
                        onClick = onOpenNotifGrid
                    )
                }

                Spacer(Modifier.height(12.dp))
                CombinedStatusTile(
                    config = config.combinedStatus,
                    onToggle = { enabled -> configRepository.updateCombinedStatus { it.copy(enabled = enabled) } },
                    onClick = onOpenCombinedStatus
                )

                Spacer(Modifier.height(12.dp))
                StatusBarOrderTile(
                    config = config.statusBarOrder,
                    showClockSeconds = plan.clockSeconds,
                    onToggle = { enabled -> configRepository.updateStatusBarOrder { it.copy(enabled = enabled) } },
                    onClick = onOpenStatusBarOrder
                )

                Spacer(Modifier.height(12.dp))
                CustomClockTile(
                    config = config.customClock,
                    onToggle = { enabled ->
                        if (enabled && config.customClock.presetId.isBlank()) onOpenCustomClock()
                        else configRepository.updateCustomClock { it.copy(enabled = enabled) }
                    },
                    onClick = onOpenCustomClock
                )

                val showLyricDebug = config.lyric.enabled && status.currentMainLine.isNotBlank()
                val showNotifGridDebug = config.notifGrid.enabled && status.notifGridDebugInfo.isNotBlank()
                val showStatusGridDebug = STATUS_ICON_GRID_VISIBLE && config.statusIconGrid.enabled && status.statusGridDebugInfo.isNotBlank()
                if (active && (showLyricDebug || showNotifGridDebug || showStatusGridDebug)) {
                    Spacer(Modifier.height(12.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (showLyricDebug) {
                                Text(
                                    text = "歌词：${status.currentMainLine}",
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (showNotifGridDebug) {
                                Text(
                                    text = "通知四宫格：${status.notifGridDebugInfo}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (showStatusGridDebug) {
                                Text(
                                    text = "状态四宫格：${status.statusGridDebugInfo}",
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
        }

        // 3. Coexistence Quick Setting Card
        item {
            SectionCard(title = "模块联动", badge = "可选") {
                ConfigSwitchRow(
                    title = "歌词与通知四宫格同屏共存",
                    subtitle = "关闭「放歌词时隐藏左侧通知图标」，把通知折成 2×2 宫格紧贴歌词右侧并排显示",
                    checked = !config.lyric.hideNotificationIcons,
                    onCheckedChange = { coexist ->
                        configRepository.updateLyric { it.copy(hideNotificationIcons = !coexist) }
                    }
                )
            }
        }
    }
}

@Composable
private fun FeatureGridTile(
    modifier: Modifier = Modifier,
    title: String,
    subtitle: String,
    enabledContainer: Color,
    accentColor: Color,
    enabled: Boolean,
    liveHint: String,
    iconContent: @Composable () -> Unit,
    onToggle: (Boolean) -> Unit,
    onClick: () -> Unit
) {
    val borderColor = if (enabled) {
        accentColor.copy(alpha = 0.42f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
    }
    val bgColor = if (enabled) enabledContainer else MaterialTheme.colorScheme.surfaceContainer

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(22.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(22.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.85f)),
                    contentAlignment = Alignment.Center
                ) {
                    iconContent()
                }
                Md3Switch(checked = enabled, onCheckedChange = onToggle)
            }

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    maxLines = 2
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = if (enabled) {
                        MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.78f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    },
                    shape = RoundedCornerShape(99.dp),
                    modifier = Modifier.weight(1f, fill = false)
                ) {
                    Text(
                        text = liveHint,
                        color = if (enabled) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = "进入设置",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun LyricFeatureIcon(primaryColor: Color) {
    Canvas(modifier = Modifier.size(22.dp)) {
        val w = size.width
        val h = size.height
        drawRoundRect(
            color = primaryColor,
            topLeft = Offset(0f, h * 0.20f),
            size = Size(w * 0.62f, h * 0.22f),
            cornerRadius = CornerRadius(h * 0.11f, h * 0.11f)
        )
        drawRoundRect(
            color = primaryColor.copy(alpha = 0.35f),
            topLeft = Offset(w * 0.68f, h * 0.20f),
            size = Size(w * 0.32f, h * 0.22f),
            cornerRadius = CornerRadius(h * 0.11f, h * 0.11f)
        )
        drawRoundRect(
            color = primaryColor.copy(alpha = 0.72f),
            topLeft = Offset(0f, h * 0.58f),
            size = Size(w * 0.78f, h * 0.18f),
            cornerRadius = CornerRadius(h * 0.09f, h * 0.09f)
        )
    }
}

@Composable
private fun NotifGridFeatureIcon() {
    Canvas(modifier = Modifier.size(22.dp)) {
        val gap = size.width * 0.14f
        val cell = (size.width - gap) / 2f
        val r = CornerRadius(cell * 0.30f, cell * 0.30f)
        drawRoundRect(Color(0xFF07C160), Offset(0f, 0f), Size(cell, cell), r)
        drawRoundRect(Color(0xFF12B7F5), Offset(cell + gap, 0f), Size(cell, cell), r)
        drawRoundRect(Color(0xFFFF6B35), Offset(0f, cell + gap), Size(cell, cell), r)
        drawRoundRect(Color(0xFFFB7299), Offset(cell + gap, cell + gap), Size(cell, cell), r)
    }
}
