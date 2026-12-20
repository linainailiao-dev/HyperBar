package com.hyperlyric.status.combinedstatus.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import kotlinx.coroutines.launch
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.hyperlyric.status.combinedstatus.model.*
import com.hyperlyric.status.combinedstatus.renderer.CombinedStatusDrawable
import com.hyperlyric.status.common.ui.*
import com.hyperlyric.status.common.model.NetworkLabelMapping
import kotlin.math.roundToInt

private typealias Update = ((CombinedStatusConfig) -> CombinedStatusConfig) -> Unit

private typealias EditStyle = ((StyleSettings) -> StyleSettings) -> Unit

private enum class PartTuningTab(val label: String) {
    SIZE("大小调节"),
    WEIGHT("粗细调节")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CombinedStatusScreen(
    config: CombinedStatusConfig,
    summary: String,
    networkLabelMapping: NetworkLabelMapping = NetworkLabelMapping(),
    onUpdate: Update,
    onBack: () -> Unit
) {
    var scene by rememberSaveable { mutableStateOf(if (config.isDuo) PreviewScene.CELL else PreviewScene.NORMAL) }
    var tuningTab by rememberSaveable { mutableStateOf(PartTuningTab.SIZE) }
    val previewSample = remember(scene, networkLabelMapping) {
        val base = scene.sample
        val mapped = networkLabelMapping.map(base.radio.network)
        if (mapped == base.radio.network) base else base.copy(radio = base.radio.copy(network = mapped))
    }
    val style = config.style
    val settings = config.active
    val ring = config.ringStyle
    val profileKey = if (style == CombinedStyle.RING) ring.id else style.id
    val previewTime = previewClock(config.copy(style = CombinedStyle.CAPSULE).showSeconds)
    val chargePhase = previewCharge(ring == RingStyle.APPLE_DUO && scene.sample.charging && scene.sample.battery < 100)
    val edit: EditStyle = { change -> onUpdate { it.edit(style, ring, change) } }
    val focusScene: (PreviewScene) -> Unit = { target ->
        when (target) {
            PreviewScene.CELL -> if (scene.sample.radio.wifi != null) scene = PreviewScene.CELL
            PreviewScene.CHARGING -> if (!scene.sample.charging) scene = PreviewScene.CHARGING
            PreviewScene.NORMAL -> if (scene.sample.radio.wifi == null) scene = PreviewScene.NORMAL
            else -> scene = target
        }
    }
    Scaffold(topBar = {
        TopAppBar(title = { Text("状态栏三合一", style = MaterialTheme.typography.titleMedium) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回") } },
            actions = {
                IconButton(onClick = { onUpdate { it.reset(style, ring) } }) {
                    Icon(Icons.Rounded.Refresh, "仅重置" + if (config.isDuo) ring.label else style.label)
                }
                Md3Switch(config.enabled, { enabled -> onUpdate { it.copy(enabled = enabled) } }, Modifier.padding(end = 12.dp))
            })
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            StatusPreview(config, previewSample, previewTime, chargePhase)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
                item {
                    Text(if (config.enabled) summary.ifBlank { "等待系统界面连接" } else "仅预览 · 开启右上角开关即可应用",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Choices(PreviewScene.entries, scene, { it.title }) { scene = it }
                }
                item {
                    QuickEdit(config, previewSample, previewTime, chargePhase) { selected ->
                        if (selected == CombinedStyle.RING && ring == RingStyle.APPLE_DUO) scene = PreviewScene.CELL
                        onUpdate { it.copy(style = selected) }
                    }
                }
                if (style == CombinedStyle.RING) {
                    item(key = "ring-style") {
                        SectionCard("圆环样式") {
                            SettingChoices(RingStyle.entries, ring, { it.label }) { selected ->
                                if (selected == RingStyle.APPLE_DUO) scene = PreviewScene.CELL
                                onUpdate { it.copy(ringStyle = selected) }
                            }
                        }
                    }
                }
                item(key = "sim-" + profileKey) {
                    SectionCard("蜂窝信号") {
                        SettingChoices(SimMode.entries, settings.sim, { it.label }) { mode -> edit { it.copy(sim = mode) } }
                        if (settings.sim == SimMode.BOTH) {
                            Text("上排为 SIM 1，下排为 SIM 2。", Modifier.padding(top = 8.dp),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                item(key = "appearance-" + profileKey) { Appearance(style, settings, edit, focusScene, config.isDuo) }
                item(key = "parts-" + profileKey) {
                    PartTuning(
                        style = style,
                        c = settings,
                        activeTab = tuningTab,
                        onSelectTab = { tuningTab = it },
                        update = edit,
                        onFocusScene = focusScene
                    )
                }
                item(key = "color-" + profileKey) { StatusColors(style, ring, settings, edit) }
                item {
                    SectionCard("显示位置", "关闭后保留原图标") {
                        ConfigSwitchRow("自动避让超级岛", "超级岛展开时自动精简或暂隐，避免重叠", config.avoidIsland) { value ->
                            onUpdate { it.copy(avoidIsland = value) }
                        }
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
private fun <T> SettingChoices(items: List<T>, selected: T, label: (T) -> String, change: (T) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).height(IntrinsicSize.Min).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items.forEach { item ->
            val active = selected == item
            Surface(
                selected = active,
                onClick = { change(item) },
                modifier = Modifier.weight(1f).fillMaxHeight(),
                shape = RoundedCornerShape(12.dp),
                color = if (active) colors.primaryContainer else Color.Transparent,
                contentColor = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant,
                border = if (active) null else BorderStroke(1.dp, colors.outlineVariant)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (active) Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(label(item), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
                }
            }
        }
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
private fun WeightSlider(name: String, weight: Int, change: (Int) -> Unit) {
    val current = StyleSettings.normalizeWeight(weight)
    ConfigSliderRow(name, formatWeightLabel(current), current.toFloat(), 300f..900f) {
        val next = StyleSettings.normalizeWeight(it.roundToInt())
        if (next != current) change(next)
    }
}

private fun formatWeightLabel(weight: Int): String {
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

@Composable
private fun Appearance(
    style: CombinedStyle,
    c: StyleSettings,
    update: EditStyle,
    onFocusScene: (PreviewScene) -> Unit,
    duo: Boolean
) {
    SectionCard("外观微调", if (duo) RingStyle.APPLE_DUO.label else style.label) {
        if (style == CombinedStyle.CAPSULE) {
            ConfigSwitchRow("胶囊时间", "显示时自动隐藏状态栏左侧时间", c.clock) { v -> update { it.copy(clock = v) } }
            if (c.clock) ConfigSwitchRow("显示秒数", "跟随系统 12 / 24 小时制", c.seconds) { v -> update { it.copy(seconds = v) } }
            if (c.clock || c.numbers) ConfigSwitchRow("交换左右位置", if (c.clock) "时间与网络互换" else "电量与网络互换", c.swap) { v -> update { it.copy(swap = v) } }
        }
        IntSlider("整体高度", c.heightDp, if (style == CombinedStyle.IOS26) 10..20 else 14..26, " dp") { v -> update { it.copy(heightDp = v) } }
        if (style == CombinedStyle.IOS26) {
            IntSlider("图标间距", c.iconGap, 50..150) { v -> update { it.copy(iconGap = v) } }
        } else if (duo) {
            IntSlider("上下间距", c.iconGap, 50..150) { v -> update { it.copy(iconGap = v) } }
        }
        ConfigSwitchRow(
            "5G / 网络文字",
            if (style == CombinedStyle.IOS26) "关闭后使用移动数据时隐藏 5G / 4G 并自动收窄间距" else "关闭后使用移动数据时不显示 5G / 4G 文字",
            c.showNetworkLabel
        ) { v ->
            onFocusScene(PreviewScene.CELL)
            update { it.copy(showNetworkLabel = v) }
        }
        ConfigSwitchRow(
            "电量数字",
            if (style == CombinedStyle.IOS26) "关闭后以实心胶囊显示剩余电量" else "关闭后仍以外圈显示剩余电量",
            c.numbers
        ) { v -> update { it.copy(numbers = v) } }
        ConfigSwitchRow("充电闪电", "充电时显示闪电标志", c.bolt) { v ->
            if (duo) onFocusScene(PreviewScene.CHARGING)
            update { it.copy(bolt = v) }
        }
    }
}

@Composable
private fun PartTuningTabBar(activeTab: PartTuningTab, onSelect: (PartTuningTab) -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            PartTuningTab.entries.forEach { tab ->
                val selected = tab == activeTab
                val container = if (selected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                }
                val content = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(container)
                        .border(
                            width = if (selected) 1.dp else 0.dp,
                            color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.25f) else container,
                            shape = RoundedCornerShape(12.dp)
                        )
                        .clickable { onSelect(tab) }
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                        ),
                        color = content
                    )
                }
            }
        }
    }
}

@Composable
private fun PartTuning(
    style: CombinedStyle,
    c: StyleSettings,
    activeTab: PartTuningTab,
    onSelectTab: (PartTuningTab) -> Unit,
    update: EditStyle,
    onFocusScene: (PreviewScene) -> Unit
) {
    SectionCard("各部位微调", style.label + " · 分页调节") {
        PartTuningTabBar(activeTab = activeTab, onSelect = onSelectTab)
        when (activeTab) {
            PartTuningTab.SIZE -> {
                if (c.sim != SimMode.NONE) {
                    IntSlider("蜂窝信号大小", c.signalScale, 60..135) { v ->
                        update { it.copy(signalScale = v) }
                    }
                }
                IntSlider("Wi-Fi 大小", c.wifiScale, 60..135) { v ->
                    onFocusScene(PreviewScene.NORMAL)
                    update { it.copy(wifiScale = v) }
                }
                if (c.showNetworkLabel) {
                    IntSlider("5G / 网络文字大小", c.networkScale, 60..135) { v ->
                        onFocusScene(PreviewScene.CELL)
                        update { it.copy(networkScale = v) }
                    }
                }
                if (style == CombinedStyle.IOS26) {
                    IntSlider("电池图标大小", c.batteryScale, 65..135) { v ->
                        update { it.copy(batteryScale = v) }
                    }
                }
                if (c.numbers) {
                    IntSlider("电量数字大小", c.textScale, 65..130) { v ->
                        update { it.copy(textScale = v) }
                    }
                }
                if (c.bolt) {
                    IntSlider("充电闪电大小", c.boltScale, 60..140) { v ->
                        onFocusScene(PreviewScene.CHARGING)
                        update { it.copy(boltScale = v) }
                    }
                }
                if (style == CombinedStyle.CAPSULE && c.clock) {
                    IntSlider("胶囊时间大小", c.clockScale, 70..130) { v ->
                        update { it.copy(clockScale = v) }
                    }
                }
            }
            PartTuningTab.WEIGHT -> {
                if (style != CombinedStyle.IOS26) {
                    IntSlider("外圈粗细", c.stroke, 70..130) { v ->
                        update { it.copy(stroke = v) }
                    }
                }
                if (c.sim != SimMode.NONE) {
                    IntSlider("蜂窝信号粗细", c.signalStroke, 65..135) { v ->
                        update { it.copy(signalStroke = v) }
                    }
                }
                IntSlider("Wi-Fi 粗细", c.wifiStroke, 65..135) { v ->
                    onFocusScene(PreviewScene.NORMAL)
                    update { it.copy(wifiStroke = v) }
                }
                if (c.showNetworkLabel) {
                    WeightSlider("5G / 网络字重", c.networkWeight) { v ->
                        onFocusScene(PreviewScene.CELL)
                        update { it.copy(networkWeight = v) }
                    }
                }
                if (c.numbers) {
                    WeightSlider("电量数字字重", c.textWeight) { v ->
                        update { it.copy(textWeight = v) }
                    }
                }
                if (c.bolt) {
                    IntSlider("充电闪电粗细", c.boltStroke, 65..140) { v ->
                        onFocusScene(PreviewScene.CHARGING)
                        update { it.copy(boltStroke = v) }
                    }
                }
                if (style == CombinedStyle.CAPSULE && c.clock) {
                    WeightSlider("胶囊时间字重", c.clockWeight) { v ->
                        update { it.copy(clockWeight = v) }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusColors(style: CombinedStyle, ring: RingStyle, c: StyleSettings, update: EditStyle) {
    val defaults = remember(style, ring) { StyleSettings.defaultsFor(style, ring) }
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
private fun QuickEdit(
    config: CombinedStatusConfig, sample: StatusSnapshot, clock: State<String>,
    chargePhase: State<Float>?, select: (CombinedStyle) -> Unit
) {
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
                            val cardAspect = CombinedStatusDrawable.aspectFor(cardConfig, sample.radio)
                            val iconHeight = minOf(52.dp / cardConfig.maxVerticalScale, (maxWidth - 16.dp) / cardAspect)
                            StatusIcon(cardConfig, sample, Color.Black, iconHeight, clock, chargePhase)
                        }
                        Text(style.label, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.labelLarge,
                            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
    }
}
