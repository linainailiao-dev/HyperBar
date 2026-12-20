package com.hyperlyric.status.lyric.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hyperlyric.status.ModuleStatus
import com.hyperlyric.status.common.ipc.SystemUiStatus
import com.hyperlyric.status.common.ui.HookBadge

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ActivationStatusCard(
    status: SystemUiStatus,
    lyricEnabled: Boolean,
    isTestingRealStatusBar: Boolean,
    onRefresh: () -> Unit,
    onRematchLyric: () -> Unit,
    onToggleRealTest: () -> Unit
) {
    val active = status.isSystemUiConnected
    val selfHooked = remember { ModuleStatus.isSelfHooked() }
    val statusColor = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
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
                            text = if (active) "已激活并注入 SystemUI (PID: ${status.systemUiPid})"
                                else status.probeMessage.ifEmpty { "未检测到 SystemUI Hook 心跳" },
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (active && !lyricEnabled) {
                                "双语歌词关闭"
                            } else if (active) {
                                "当前源：${status.activeSource}" +
                                    (if (status.currentTrackTitle.isNotBlank()) " · ${status.currentTrackTitle}" else "")
                            } else if (status.probeMessage.isNotEmpty()) {
                                "可点右侧按钮重新检测"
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
                    if (lyricEnabled) HookBadge("时钟显隐", status.clockHooked)
                    HookBadge("明暗反色", status.darkHooked)
                    HookBadge("超级岛监听", status.islandHooked)
                    HookBadge("通知歌词", status.notifHooked)
                    HookBadge("MediaSession", status.mediaHooked)
                }
                if (status.frameworkInfo.isNotBlank()) {
                    Text(
                        text = "运行框架：${status.frameworkInfo}",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                if (status.islandDebugInfo.isNotBlank()) {
                    Text(
                        text = "超级岛实时状态：${status.islandDebugInfo}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
                if (lyricEnabled && status.widthDebugInfo.isNotBlank()) {
                    Text(
                        text = "歌词宽度诊断：${status.widthDebugInfo}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
                if (lyricEnabled && status.syncDebugInfo.isNotBlank()) {
                    Text(
                        text = "对轴诊断：${status.syncDebugInfo}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (lyricEnabled && status.currentMainLine.isNotBlank()) {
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
