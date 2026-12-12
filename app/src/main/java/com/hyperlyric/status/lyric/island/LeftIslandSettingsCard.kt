package com.hyperlyric.status.lyric.island

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hyperlyric.status.common.ui.ConfigSliderRow
import com.hyperlyric.status.common.ui.ConfigSwitchRow
import com.hyperlyric.status.common.ui.SectionCard
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun LeftIslandSettingsCard(
    li: LeftIslandConfig,
    onUpdate: ((LeftIslandConfig) -> LeftIslandConfig) -> Unit
) {
    SectionCard(title = "左置超级岛歌词模式", badge = "超级岛联动") {
        ConfigSwitchRow(
            title = "开启左置超级岛歌词胶囊",
            subtitle = "在左侧时钟位呈现 HyperOS 4 超级岛黑底胶囊，内部跑双语逐字歌词，默认点击打开音乐 App",
            checked = li.enabled,
            onCheckedChange = { enabled ->
                onUpdate { it.copy(enabled = enabled) }
            }
        )
        AnimatedVisibility(visible = li.enabled) {
            Column(modifier = Modifier.padding(top = 8.dp)) {
                HorizontalDivider(
                    modifier = Modifier.padding(bottom = 10.dp),
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                )
                Text(
                    text = "胶囊外观风格",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LeftIslandStyle.entries.forEach { st ->
                        FilterChip(
                            selected = li.style == st,
                            onClick = {
                                onUpdate { it.copy(style = st) }
                            },
                            label = { Text(st.label, fontSize = 12.sp) }
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "点击胶囊交互",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LeftIslandClickAction.entries.forEach { act ->
                        FilterChip(
                            selected = li.clickAction == act,
                            onClick = {
                                onUpdate { it.copy(clickAction = act) }
                            },
                            label = { Text(act.label, fontSize = 12.sp) }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                ConfigSwitchRow(
                    title = "接管并隐藏居中原生音乐超级岛",
                    subtitle = "精准隐藏居中重复的音乐岛，外卖 / 计时器 / 打车等其他 App 超级岛照常弹出并自动避让",
                    checked = li.takeoverNativeMusicIsland,
                    onCheckedChange = { c ->
                        onUpdate { it.copy(takeoverNativeMusicIsland = c) }
                    }
                )
                ConfigSwitchRow(
                    title = "胶囊左侧显示实时专辑封面",
                    subtitle = "自动提取播放器封面缩略图与主题取色（无封面时自动回退应用图标）",
                    checked = li.showAlbumCover,
                    onCheckedChange = { c ->
                        onUpdate { it.copy(showAlbumCover = c) }
                    }
                )
                if (li.showAlbumCover) {
                    ConfigSwitchRow(
                        title = "封面使用圆角方形（默认旋转黑胶）",
                        subtitle = "开启贴近 HyperOS 4 原生音乐岛封面比例，关闭则播放时慢速旋转",
                        checked = li.squareAlbumCover,
                        onCheckedChange = { c ->
                            onUpdate { it.copy(squareAlbumCover = c) }
                        }
                    )
                }
                ConfigSwitchRow(
                    title = "胶囊右侧显示音乐声波律动",
                    subtitle = "4 柱声波随播放律动，暂停定格；其他超级岛弹出挤占空间时优先自动收起保歌词",
                    checked = li.showAudioWave,
                    onCheckedChange = { c ->
                        onUpdate { it.copy(showAudioWave = c) }
                    }
                )
                Spacer(Modifier.height(4.dp))
                ConfigSliderRow(
                    label = "超级岛胶囊高度",
                    valueText = "${li.heightDp.roundToInt()} dp",
                    value = li.heightDp,
                    valueRange = 24f..34f,
                    onValueChange = { v ->
                        val snapped = v.roundToInt().toFloat()
                        onUpdate { it.copy(heightDp = snapped) }
                    }
                )
            }
        }
    }
}
