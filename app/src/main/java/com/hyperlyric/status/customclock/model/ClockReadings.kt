package com.hyperlyric.status.customclock.model

import kotlin.math.abs

enum class ClockMetric(val label: String, val unit: String, val example: Int) {
    CPU_TEMP("CPU", "℃", 48),
    BATTERY_TEMP("电池", "℃", 36),
    CPU_USAGE("CPU", "%", 18),
    GPU_USAGE("GPU", "%", 12),
    POWER("功率", "W", -36),
    MEMORY_AVAILABLE("可用内存", "GiB", 4608),
    MEMORY_USAGE("内存", "%", 62),
    CPU_FREQ("CPU", "MHz", 2842),
    GPU_FREQ("GPU", "MHz", 710),
    REFRESH_RATE("刷新率", "Hz", 120);

    fun format(value: Int?, style: String): String {
        val number = when {
            value == null -> "--"
            this == POWER -> decimal(value.toLong())
            this == MEMORY_AVAILABLE -> decimal((value * 10L + 512) / 1024)
            else -> value.toString()
        }
        return when (style) {
            "number" -> number
            "value" -> number + unit
            else -> "$label $number$unit"
        }
    }

    private fun decimal(tenths: Long): String {
        val magnitude = abs(tenths)
        val sign = if (tenths < 0) "-" else ""
        return "$sign${magnitude / 10}.${magnitude % 10}"
    }
}

/** Ephemeral samples only; never serialized into a style or sent over config IPC. */
data class ClockReadings(
    val cpuTemp: Int? = null,
    val batteryTemp: Int? = null,
    val cpuUsage: Int? = null,
    val gpuUsage: Int? = null,
    val charging: Boolean = false,
    val power: Int? = null, // tenths of a watt, positive into the battery
    val memoryAvailable: Int? = null, // MiB
    val memoryUsage: Int? = null,
    val cpuFreq: Int? = null,
    val gpuFreq: Int? = null,
    val refreshRate: Int? = null,
    val history: Map<ClockMetric, List<Int?>> = emptyMap()
) {
    operator fun get(metric: ClockMetric): Int? = when (metric) {
        ClockMetric.CPU_TEMP -> cpuTemp
        ClockMetric.BATTERY_TEMP -> batteryTemp
        ClockMetric.CPU_USAGE -> cpuUsage
        ClockMetric.GPU_USAGE -> gpuUsage
        ClockMetric.POWER -> power
        ClockMetric.MEMORY_AVAILABLE -> memoryAvailable
        ClockMetric.MEMORY_USAGE -> memoryUsage
        ClockMetric.CPU_FREQ -> cpuFreq
        ClockMetric.GPU_FREQ -> gpuFreq
        ClockMetric.REFRESH_RATE -> refreshRate
    }

    companion object { val EMPTY = ClockReadings() }
}
