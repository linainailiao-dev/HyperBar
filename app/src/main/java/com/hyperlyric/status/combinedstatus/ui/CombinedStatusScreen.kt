package com.hyperlyric.status.combinedstatus.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import kotlinx.coroutines.launch
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.hyperlyric.status.combinedstatus.model.*
import com.hyperlyric.status.common.ui.*
import kotlin.math.roundToInt

private typealias Update = ((CombinedStatusConfig) -> CombinedStatusConfig) -> Unit

private typealias EditStyle = ((StyleSettings) -> StyleSettings) -> Unit

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CombinedStatusScreen(config: CombinedStatusConfig, summary: String, onUpdate: Update, onBack: () -> Unit) {
    var scene by rememberSaveable { mutableStateOf(PreviewScene.NORMAL) }
    val style = config.style
    val settings = config.active
    val previewTime = previewClock(config.copy(style = CombinedStyle.CAPSULE).showSeconds)
    val edit: EditStyle = { change -> onUpdate { it.edit(style, change) } }
    Scaffold(topBar = {
        TopAppBar(title = { Text("状态栏三合一", style = MaterialTheme.typography.titleMedium) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回") } },
            actions = {
                IconButton(onClick = { onUpdate { it.reset(style) } }) {
                    Icon(Icons.Rounded.Refresh, "仅重置" + style.label)
                }
                Md3Switch(config.enabled, { enabled -> onUpdate { it.copy(enabled = enabled) } }, Modifier.padding(end = 12.dp))
            })
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            StatusPreview(config, scene.sample, previewTime)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
                item {
                    Text(if (config.enabled) summary.ifBlank { "等待系统界面连接" } else "仅预览 · 开启右上角开关即可应用",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Choices(PreviewScene.entries, scene, { it.title }) { scene = it }
                }
                item {
                    QuickEdit(config, scene.sample, previewTime) { selected -> onUpdate { it.copy(style = selected) } }
                }
                item(key = "sim-" + style.id) {
                    SectionCard("蜂窝信号", style.label + " · 独立设置") {
                        Choices(SimMode.entries, settings.sim, { it.label }) { mode -> edit { it.copy(sim = mode) } }
                        if (settings.sim == SimMode.BOTH) Text("双卡时上排为 SIM 1，下排为 SIM 2。只有一张卡时显示一排。",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                item(key = "appearance-" + style.id) { Appearance(style, settings, edit) }
                item(key = "color-" + style.id) { StatusColors(style, settings, edit) }
                item {
                    SectionCard("显示位置", "关闭后保留原图标") {
                        ConfigSwitchRow("下拉时保持三合一", "通知栏与控制中心", settings.inShade) { value -> edit { it.copy(inShade = value) } }
                        ConfigSwitchRow("锁屏显示", "锁屏顶部的系统图标区", settings.onLock) { value -> edit { it.copy(onLock = value) } }
                        ConfigSwitchRow("息屏显示", "仅在系统息屏界面提供状态栏电池位时生效", settings.onAod) { value -> edit { it.copy(onAod = value) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun <T> Choices(items: List<T>, selected: T, label: (T) -> String, change: (T) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { item -> FilterChip(selected == item, { change(item) }, { Text(label(item)) }) }
    }
}

@Composable
private fun IntSlider(name: String, n: Int, range: IntRange, unit: String = "%", change: (Int) -> Unit) {
    ConfigSliderRow(name, n.toString() + unit, n.toFloat(), range.first.toFloat()..range.last.toFloat()) {
        val next = it.roundToInt()
        if (next != n) change(next)
    }
}

@Composable
private fun Appearance(style: CombinedStyle, c: StyleSettings, update: EditStyle) {
    SectionCard("外观微调", style.label) {
        if (style == CombinedStyle.CAPSULE) {
            ConfigSwitchRow("胶囊时间", "显示时自动隐藏状态栏左侧时间", c.clock) { v -> update { it.copy(clock = v) } }
            if (c.clock) ConfigSwitchRow("显示秒数", "跟随系统 12 / 24 小时制", c.seconds) { v -> update { it.copy(seconds = v) } }
            if (c.clock || c.numbers) ConfigSwitchRow("交换左右位置", if (c.clock) "时间与网络互换" else "电量与网络互换", c.swap) { v -> update { it.copy(swap = v) } }
        }
        IntSlider("图标高度", c.heightDp, if (style == CombinedStyle.IOS26) 10..20 else 14..26, " dp") { v -> update { it.copy(heightDp = v) } }
        if (style == CombinedStyle.IOS26) {
            IntSlider("图标间距", c.iconGap, 50..150) { v -> update { it.copy(iconGap = v) } }
        }
        IntSlider("线条粗细", c.stroke, 70..125) { v -> update { it.copy(stroke = v) } }
        IntSlider("Wi-Fi 大小", c.wifiScale, 80..115) { v -> update { it.copy(wifiScale = v) } }
        ConfigSwitchRow(
            "电量数字",
            if (style == CombinedStyle.IOS26) "关闭后以实心胶囊显示剩余电量" else "关闭后仍以外圈显示剩余电量",
            c.numbers
        ) { v -> update { it.copy(numbers = v) } }
        if (c.numbers) {
            IntSlider("数字大小", c.textScale, 80..110) { v -> update { it.copy(textScale = v) } }
        }
        ConfigSwitchRow("充电闪电", "充电时显示闪电标志", c.bolt) { v -> update { it.copy(bolt = v) } }
    }
}

@Composable
private fun StatusColors(style: CombinedStyle, c: StyleSettings, update: EditStyle) {
    val defaults = remember(style) { StyleSettings.defaultsFor(style) }
    SectionCard("状态颜色", "平时跟随系统") {
        ConfigSwitchRow(
            "按电池状态变色",
            if (style == CombinedStyle.IOS26) "只改变电池胶囊和电极颜色" else "只改变电量外圈、数字和闪电",
            c.statusColors
        ) { v -> update { it.copy(statusColors = v) } }
        if (c.statusColors) {
            ColorRow("充电", c.chargingColor, defaults.chargingColor) { v -> update { it.copy(chargingColor = v) } }
            ColorRow("低电量", c.lowColor, defaults.lowColor) { v -> update { it.copy(lowColor = v) } }
            ColorRow("省电模式", c.saverColor, defaults.saverColor) { v -> update { it.copy(saverColor = v) } }
            IntSlider("低电量阈值", c.lowThreshold, 5..30) { v -> update { it.copy(lowThreshold = v) } }
        }
    }
}

@Composable
private fun ColorRow(title: String, value: Int, default: Int, change: (Int) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable { open = true }.heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(24.dp).background(Color(value), CircleShape))
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text("#" + colorHex(value), style = MaterialTheme.typography.labelLarge)
    }
    if (open) ColorPickerDialog(title + "颜色", value, onDismiss = { open = false },
        onApply = { change(it ?: default); open = false }, resetLabel = "默认")
}

@Composable
private fun QuickEdit(config: CombinedStatusConfig, sample: StatusSnapshot, clock: State<String>, select: (CombinedStyle) -> Unit) {
    val styles = CombinedStyle.entries
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (config.style.ordinal - 1).coerceAtLeast(0))
    val scope = rememberCoroutineScope()
    val atStart by remember { derivedStateOf { list.firstVisibleItemIndex == 0 && list.canScrollForward } }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("快捷编辑", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = { scope.launch { list.animateScrollToItem(if (atStart) (styles.lastIndex - 1).coerceAtLeast(0) else 0) } }) {
            Text(if (atStart) styles.last().label + "  ›" else "‹  " + styles.first().label)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = (maxWidth - 8.dp) / 2
        LazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(styles.size, key = { styles[it].id }) { index ->
                val style = styles[index]
                val selected = style == config.style
                val cardConfig = config.copy(style = style)
                Surface(onClick = { select(style) }, modifier = Modifier.width(width),
                    shape = RoundedCornerShape(14.dp),
                    border = if (selected) BorderStroke(2.dp, Color(0xFF3681EC)) else null,
                    color = if (selected) Color(0xFF609CF7) else MaterialTheme.colorScheme.surfaceContainerHighest) {
                    Column(Modifier.padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        BoxWithConstraints(Modifier.fillMaxWidth().height(64.dp).background(Color(0xFFF2F2F8), RoundedCornerShape(11.dp)),
                            contentAlignment = Alignment.Center) {
                            val iconHeight = minOf(52.dp, (maxWidth - 16.dp) / cardConfig.aspect)
                            StatusIcon(cardConfig, sample, Color.Black, iconHeight, clock)
                        }
                        Text(style.label, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.labelLarge,
                            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
    }
}
