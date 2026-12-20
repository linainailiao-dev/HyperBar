package com.hyperlyric.status.customclock.model

import org.json.JSONObject

enum class ClockVisibility(val label: String) {
    ALWAYS("始终"), CHARGING("仅充电时"), DISCHARGING("仅未充电时"),
    AVAILABLE("有读数时"), HOT("达到阈值时");

    internal val needsCharging get() = this == CHARGING || this == DISCHARGING

    internal fun allows(charging: Boolean): Boolean = when (this) {
        CHARGING -> charging
        DISCHARGING -> !charging
        else -> true
    }
}

internal val ClockMetric.isTemperature get() = this == ClockMetric.CPU_TEMP || this == ClockMetric.BATTERY_TEMP
internal val ClockMetric.defaultThreshold get() = if (this == ClockMetric.CPU_TEMP) 80 else 45
internal val ClockNodeType.isChart get() = this == ClockNodeType.PROGRESS || this == ClockNodeType.SPARKLINE

private val validHex = Regex("#(?:[a-fA-F0-9]{3}|[a-fA-F0-9]{6}|[a-fA-F0-9]{8})")

data class ClockWarning(val threshold: Int = 45, val colorHex: String = "#FF3B30") {
    internal fun normalized() = copy(
        threshold = threshold.coerceIn(-40, 150),
        colorHex = colorHex.takeIf(validHex::matches) ?: "#FF3B30"
    )

    internal fun toJson() = JSONObject().put("threshold", threshold).put("colorHex", colorHex)
}

/** Chart bounds use the same units as ClockReadings. Samples stay in the monitor. */
data class ClockChart(
    val metric: ClockMetric = ClockMetric.CPU_USAGE,
    val widthDp: Float = 36f,
    val heightDp: Float = 9f,
    val min: Int = 0,
    val max: Int = 100,
    val thicknessDp: Float = 1.5f,
    val samples: Int = 24,
    val trackHex: String = "#334F718B"
) {
    internal fun normalized(): ClockChart {
        val lower = min.coerceIn(-10000, 1048575)
        return copy(
            widthDp = widthDp.finiteOr(36f).coerceIn(6f, 160f),
            heightDp = heightDp.finiteOr(9f).coerceIn(1f, 24f),
            min = lower, max = max.coerceIn(lower + 1, 1048576),
            thicknessDp = thicknessDp.finiteOr(1.5f).coerceIn(0.5f, 5f),
            samples = samples.coerceIn(4, 60),
            trackHex = trackHex.takeIf(validHex::matches) ?: DEFAULT.trackHex
        )
    }

    internal fun toJson() = JSONObject().apply {
        put("metric", metric.name)
        put("widthDp", widthDp.toDouble())
        put("heightDp", heightDp.toDouble())
        put("min", min)
        put("max", max)
        put("thicknessDp", thicknessDp.toDouble())
        put("samples", samples)
        put("trackHex", trackHex)
    }

    companion object {
        val DEFAULT = ClockChart()

        fun forMetric(metric: ClockMetric): ClockChart = when (metric) {
            ClockMetric.POWER -> ClockChart(metric, min = -200, max = 600)
            ClockMetric.MEMORY_AVAILABLE -> ClockChart(metric, max = 16384)
            ClockMetric.CPU_FREQ -> ClockChart(metric, max = 4500)
            ClockMetric.GPU_FREQ -> ClockChart(metric, max = 1500)
            ClockMetric.REFRESH_RATE -> ClockChart(metric, max = 144)
            ClockMetric.BATTERY_TEMP -> ClockChart(metric, max = 60)
            else -> ClockChart(metric)
        }

        internal fun decode(obj: JSONObject?): ClockChart {
            obj ?: return DEFAULT
            val metric = ClockMetric.entries.find { it.name == obj.optString("metric") } ?: return DEFAULT
            val base = forMetric(metric)
            return base.copy(
                widthDp = obj.optDouble("widthDp", base.widthDp.toDouble()).toFloat(),
                heightDp = obj.optDouble("heightDp", base.heightDp.toDouble()).toFloat(),
                min = obj.optInt("min", base.min), max = obj.optInt("max", base.max),
                thicknessDp = obj.optDouble("thicknessDp", base.thicknessDp.toDouble()).toFloat(),
                samples = obj.optInt("samples", base.samples),
                trackHex = obj.optString("trackHex", base.trackHex)
            )
        }
    }
}

private fun Float.finiteOr(fallback: Float) = if (isFinite()) this else fallback
