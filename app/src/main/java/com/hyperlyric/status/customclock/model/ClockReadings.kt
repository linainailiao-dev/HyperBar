package com.hyperlyric.status.customclock.model

enum class ClockMetric(val label: String, val unit: String, val example: Int) {
    CPU_TEMP("CPU", "℃", 48),
    BATTERY_TEMP("电池", "℃", 36),
    CPU_USAGE("CPU", "%", 18),
    GPU_USAGE("GPU", "%", 12);

    fun format(value: Int?, style: String): String {
        val number = value?.toString() ?: "--"
        return when (style) {
            "number" -> number
            "value" -> number + unit
            else -> "$label $number$unit"
        }
    }
}

/** Ephemeral samples only; never serialized into a style or sent over config IPC. */
data class ClockReadings(
    val cpuTemp: Int? = null,
    val batteryTemp: Int? = null,
    val cpuUsage: Int? = null,
    val gpuUsage: Int? = null,
    val charging: Boolean = false
) {
    operator fun get(metric: ClockMetric): Int? = when (metric) {
        ClockMetric.CPU_TEMP -> cpuTemp
        ClockMetric.BATTERY_TEMP -> batteryTemp
        ClockMetric.CPU_USAGE -> cpuUsage
        ClockMetric.GPU_USAGE -> gpuUsage
    }

    companion object { val EMPTY = ClockReadings() }
}
