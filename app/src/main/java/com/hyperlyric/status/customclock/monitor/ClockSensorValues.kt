package com.hyperlyric.status.customclock.monitor

import kotlin.math.abs
import kotlin.math.roundToInt

internal data class ClockMemory(val availableMiB: Int, val usedPercent: Int)

internal fun memoryReading(available: Long, total: Long): ClockMemory? {
    if (total <= 0 || available !in 0..total) return null
    val mib = available / (1024 * 1024)
    if (mib > Int.MAX_VALUE) return null
    return ClockMemory(mib.toInt(), busyPercent(total - available, total) ?: return null)
}

// Android reports instantaneous current in µA. Exclude unsupported/sentinel properties.
internal fun validCurrent(microamps: Int): Boolean = microamps in -75_000_000..75_000_000

/** Some drivers reverse the Android sign convention. An explicit direction wins. */
internal fun batteryPower(microamps: Int?, millivolts: Int, charging: Boolean?): Int? {
    if (microamps == null || !validCurrent(microamps) || millivolts !in 2_000..12_000) return null
    val nanowatts = abs(microamps.toLong()) * millivolts
    if (nanowatts > 400_000_000_000L) return null
    val tenths = ((nanowatts + 50_000_000) / 100_000_000).toInt()
    return if (charging ?: (microamps > 0)) tenths else -tenths
}

internal fun refreshHertz(rate: Float?): Int? = rate?.takeIf { it in 1f..1000f }?.roundToInt()

/** The online mask is a Linux CPU list (for example 0-3,6,7). Bound ranges before expanding. */
internal fun onlineCores(line: String?): Set<Int> {
    val result = mutableSetOf<Int>()
    for (part in line?.trim()?.split(',') ?: return emptySet()) {
        val first = part.substringBefore('-').toIntOrNull() ?: return emptySet()
        val last = part.substringAfter('-').toIntOrNull() ?: return emptySet()
        if (first !in 0..255 || last !in first..255) return emptySet()
        result.addAll(first..last)
    }
    return result
}

internal fun cpuMHz(raw: String?): Int? {
    val khz = raw?.trim()?.toIntOrNull()?.takeIf { it in 10_000..10_000_000 } ?: return null
    return (khz + 500) / 1000
}

internal fun gpuMHz(raw: String?): Int? {
    val value = raw?.trim()?.toLongOrNull() ?: return null
    // KGSL and devfreq normally expose Hz. Vendor GPU nodes can report kHz or MHz.
    return when (value) {
        in 10_000_000L..5_000_000_000L -> ((value + 500_000) / 1_000_000).toInt()
        in 10_000L..5_000_000L -> ((value + 500) / 1000).toInt()
        in 10L..5000L -> value.toInt()
        else -> null
    }
}
