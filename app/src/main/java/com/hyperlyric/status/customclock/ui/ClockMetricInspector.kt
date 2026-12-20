package com.hyperlyric.status.customclock.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hyperlyric.status.common.ui.Md3Switch
import com.hyperlyric.status.customclock.model.ClockAnchor
import com.hyperlyric.status.customclock.model.ClockChart
import com.hyperlyric.status.customclock.model.ClockMetric
import com.hyperlyric.status.customclock.model.ClockNode
import com.hyperlyric.status.customclock.model.ClockNodeType
import com.hyperlyric.status.customclock.model.ClockVisibility
import com.hyperlyric.status.customclock.model.ClockWarning
import com.hyperlyric.status.customclock.model.defaultThreshold
import com.hyperlyric.status.customclock.model.isTemperature
import kotlin.math.roundToInt

private val ClockMetric.description: String get() = when (this) {
    ClockMetric.CPU_TEMP -> "显示可读取的 CPU 温区中的最高温度，约每 4 秒更新。"
    ClockMetric.BATTERY_TEMP -> "显示系统上报的电池温度，随电池状态更新。"
    ClockMetric.CPU_USAGE -> "显示全机 CPU 占用率，首次计算需要连续两次采样。"
    ClockMetric.GPU_USAGE -> "显示设备上报的 GPU 忙碌时间占比。"
    ClockMetric.POWER -> "根据电池电流和电压估算瞬时功率，充电为正，放电为负。"
    ClockMetric.MEMORY_AVAILABLE -> "系统可用内存包含可回收内存，数值以 GiB 显示。"
    ClockMetric.MEMORY_USAGE -> "显示已用内存占总量的比例。已用内存为总内存减去可用内存。"
    ClockMetric.CPU_FREQ -> "显示在线 CPU 核心中当前最高的工作频率。"
    ClockMetric.GPU_FREQ -> "显示设备上报的 GPU 当前工作频率。"
    ClockMetric.REFRESH_RATE -> "显示主屏幕当前的刷新率，单位为 Hz，与应用帧率有别。"
}

@Composable
private fun MetricHint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ClockMetricInspector(
    node: ClockNode,
    onUpdateNode: ((ClockNode) -> ClockNode) -> Unit
) {
    val metric = node.type.metric ?: return
    val styles = listOf("label", "value", "number")
    val selected = node.format.takeIf { it in styles } ?: "label"
    Text("显示格式示例", style = MaterialTheme.typography.labelMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (style in styles) {
            FilterChip(
                selected = selected == style,
                onClick = { onUpdateNode { it.copy(format = style) } },
                label = { Text(metric.format(metric.example, style), fontSize = 12.sp) }
            )
        }
    }
    MetricHint(metric.description + "连接输出后显示实测值。-- 表示尚无读数或系统限制访问。预览和状态栏的读取权限可能不同。")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ClockChartInspector(
    node: ClockNode,
    onUpdateNode: ((ClockNode) -> ClockNode) -> Unit
) {
    val chart = node.chart
    val curve = node.type == ClockNodeType.SPARKLINE
    fun updateChart(change: (ClockChart) -> ClockChart) {
        onUpdateNode { it.copy(chart = change(it.chart)) }
    }

    Text("数据源（切换后重设范围）", style = MaterialTheme.typography.labelMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (type in ClockNodeType.entries) {
            val metric = type.metric ?: continue
            FilterChip(
                selected = chart.metric == metric,
                onClick = {
                    if (metric != chart.metric) onUpdateNode { it.withChartMetric(metric) }
                },
                label = { Text(type.title, fontSize = 12.sp) }
            )
        }
    }
    MetricHint(chart.metric.description + if (curve) {
        "约每 2 秒记录一个点，最新读数在右侧。缺失处断开，全部缺失时显示 --。"
    } else {
        "下限对应空条，上限对应满条。无读数时显示 --。"
    })
    key(node.id, chart.metric) {
        ChartBounds(chart) { min, max -> updateChart { it.copy(min = min, max = max) } }
    }
    LabeledSlider("宽度", chart.widthDp, 6f..160f, 0, "${chart.widthDp} dp") { value ->
        updateChart { it.copy(widthDp = value.roundToInt().toFloat()) }
    }
    LabeledSlider("高度", chart.heightDp, 1f..24f, 45, "${chart.heightDp} dp") { value ->
        updateChart { it.copy(heightDp = (value * 2).roundToInt() / 2f) }
    }
    if (curve) {
        LabeledSlider("采样点数", chart.samples.toFloat(), 4f..60f, 55, "${chart.samples} 点") { value ->
            updateChart { it.copy(samples = value.roundToInt()) }
        }
        LabeledSlider("线宽", chart.thicknessDp, 0.5f..5f, 8, "${chart.thicknessDp} dp") { value ->
            updateChart { it.copy(thicknessDp = (value * 2).roundToInt() / 2f) }
        }
        if (chart.thicknessDp >= chart.heightDp) {
            MetricHint("线宽已达到图表高度。减小线宽或增加高度即可看出曲线起伏。")
        }
    }
    LabeledSlider("透明度", node.opacity, 0.1f..1f, 17, "${(node.opacity * 100).roundToInt()}%") { value ->
        onUpdateNode { it.copy(opacity = (value * 20).roundToInt() / 20f) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (anchor in ClockAnchor.entries) {
            FilterChip(
                selected = node.anchor == anchor,
                onClick = { onUpdateNode { it.copy(anchor = anchor) } },
                label = { Text("${anchor.label}对齐", fontSize = 12.sp) }
            )
        }
    }
    ColorPalettePicker("默认主色（未连线时生效）", node.colorHex) { hex ->
        onUpdateNode { it.copy(colorHex = hex) }
    }
    ColorPalettePicker("轨道背景色（#00000000 为透明）", chart.trackHex) { hex ->
        updateChart { it.copy(trackHex = hex.withHash()) }
    }
}

private fun String.withHash() = "#" + removePrefix("#")

private fun ClockNode.withChartMetric(metric: ClockMetric): ClockNode {
    val defaults = ClockChart.forMetric(metric)
    return copy(
        chart = chart.copy(metric = metric, min = defaults.min, max = defaults.max),
        warning = if (metric.isTemperature) warning?.copy(threshold = metric.defaultThreshold) else null,
        visibility = if (visibility == ClockVisibility.HOT && !metric.isTemperature) ClockVisibility.ALWAYS else visibility
    )
}

private fun String.chartBound() = toIntOrNull()?.takeIf { it in -10_000..1_048_576 }

@Composable
private fun ChartBounds(chart: ClockChart, onChange: (Int, Int) -> Unit) {
    val defaults = ClockChart.forMetric(chart.metric)
    val unit = when (chart.metric) {
        ClockMetric.POWER -> "0.1 W（-36 对应 -3.6 W）"
        ClockMetric.MEMORY_AVAILABLE -> "MiB（1024 对应 1 GiB）"
        else -> chart.metric.unit
    }
    // Keep incomplete or inverted bounds local so either end can be edited first.
    var low by remember(chart.min, chart.max) { mutableStateOf(chart.min.toString()) }
    var high by remember(chart.min, chart.max) { mutableStateOf(chart.max.toString()) }
    fun update(lower: String, upper: String) {
        low = lower
        high = upper
        val min = lower.chartBound() ?: return
        val max = upper.chartBound() ?: return
        if (min < max) onChange(min, max)
    }
    val min = low.chartBound()
    val max = high.chartBound()
    val inverted = min != null && max != null && min >= max
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("范围单位 · $unit", modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
        TextButton(onClick = { update(defaults.min.toString(), defaults.max.toString()) }) {
            Text("恢复范围", fontSize = 12.sp)
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // Android number keyboards may omit the minus sign.
        OutlinedTextField(
            value = low, onValueChange = { update(it.trim(), high) },
            label = { Text("下限") }, isError = min == null || inverted,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
            singleLine = true, modifier = Modifier.weight(1f)
        )
        OutlinedTextField(
            value = high, onValueChange = { update(low, it.trim()) },
            label = { Text("上限") }, isError = max == null || inverted,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
            singleLine = true, modifier = Modifier.weight(1f)
        )
    }
    if (min == null || max == null || inverted) {
        Text(
            if (inverted) "下限必须小于上限，当前改动未生效。" else "请输入 -10000 到 1048576 的整数，当前改动未生效。",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ClockRuleInspector(
    node: ClockNode,
    onUpdateNode: ((ClockNode) -> ClockNode) -> Unit
) {
    if (!node.type.isPositionSource) return
    val metric = node.metric
    Text("显示条件", style = MaterialTheme.typography.labelMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (rule in ClockVisibility.entries) {
            if (rule == ClockVisibility.AVAILABLE && metric == null) continue
            if (rule == ClockVisibility.HOT && metric?.isTemperature != true) continue
            FilterChip(
                selected = node.visibility == rule,
                onClick = { onUpdateNode { it.copy(visibility = rule) } },
                label = { Text(rule.label, fontSize = 12.sp) }
            )
        }
    }
    if (node.visibility == ClockVisibility.AVAILABLE) {
        MetricHint("当前没有读数时隐藏组件，恢复读数后自动显示。")
    }
    if (metric == null || !metric.isTemperature) return
    val warning = node.warning
    if (node.visibility == ClockVisibility.HOT) {
        val threshold = warning?.threshold ?: metric.defaultThreshold
        MetricHint("温度达到 $threshold ℃ 时显示。" + if (warning == null) "开启高温变色可调整阈值。" else "显示和变色共用下方阈值。")
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("高温变色", modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
        Md3Switch(
            checked = warning != null,
            onCheckedChange = { enabled ->
                onUpdateNode { it.copy(warning = if (enabled) ClockWarning(threshold = metric.defaultThreshold) else null) }
            },
            modifier = Modifier.semantics { contentDescription = "高温变色" }
        )
    }
    if (warning != null) {
        LabeledSlider("高温阈值", warning.threshold.toFloat(), -40f..150f, 0, "${warning.threshold} ℃") { value ->
            onUpdateNode { it.copy(warning = it.warning?.copy(threshold = value.roundToInt())) }
        }
        ColorPalettePicker("达到阈值后的颜色", warning.colorHex) { hex ->
            onUpdateNode { it.copy(warning = it.warning?.copy(colorHex = hex.withHash())) }
        }
    }
}
