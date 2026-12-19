package com.hyperlyric.status.customclock.monitor

import com.hyperlyric.status.customclock.model.ClockMetric
import com.hyperlyric.status.customclock.model.ClockReadings
import java.io.File
import kotlin.math.roundToInt

internal data class CpuTimes(val busy: Long, val total: Long) {
    fun since(previous: CpuTimes?): Int? {
        previous ?: return null
        return busyPercent(busy - previous.busy, total - previous.total)
    }
}

private val whitespace = Regex("[ \t]+")

internal fun parseCpuTimes(line: String?): CpuTimes? {
    val fields = line?.trim()?.split(whitespace) ?: return null
    if (fields.size < 5 || fields[0] != "cpu") return null
    // Linux already includes guest and guest_nice in user/nice. iowait is not busy.
    var busy = 0L
    var total = 0L
    for (i in 1..minOf(8, fields.lastIndex)) {
        val time = fields[i].toLongOrNull()?.takeIf { it >= 0 } ?: return null
        if (Long.MAX_VALUE - total < time) return null
        total += time
        if (i != 4 && i != 5) busy += time
    }
    return CpuTimes(busy, total)
}

internal fun busyPercent(busy: Long, total: Long): Int? =
    if (total > 0L && busy in 0L..total) (100.0 * busy / total).roundToInt() else null

private val percent = Regex("([0-9]{1,3}(?:[.][0-9]+)?)[ \t]*%?")
internal fun parseGpuUsage(line: String?, pair: Boolean = false): Int? {
    val raw = line?.trim() ?: return null
    if (!pair) {
        val n = percent.matchEntire(raw)?.groupValues?.get(1)?.toDoubleOrNull() ?: return null
        return n.takeIf { it in 0.0..100.0 }?.roundToInt()
    }
    val parts = raw.split(whitespace)
    if (parts.size != 2) return null
    return busyPercent(parts[0].toLongOrNull() ?: return null, parts[1].toLongOrNull() ?: return null)
}

private val cpuZone = Regex("^(?:cpu(?:[0-9]|[-_]|$|cluster|big|little|therm|temp)|cluster[-_]?[0-9]+)")
internal fun isCpuZone(type: String): Boolean = cpuZone.containsMatchIn(type.trim().lowercase())

internal fun parseCpuCelsius(raw: String?): Int? {
    val value = raw?.trim()?.toDoubleOrNull() ?: return null
    val celsius = when {
        value >= 1000 -> value / 1000.0  // thermal sysfs: millidegrees
        value >= 200 -> value / 10.0     // some vendor drivers: tenths
        else -> value
    }
    return celsius.takeIf { it in 1.0..150.0 }?.roundToInt()
}

internal fun batteryCelsius(tenths: Int): Int? = tenths.takeIf { it in -400..1000 }
    ?.let { (it / 10.0).roundToInt() }

private fun firstLine(path: String): String? = runCatching {
    File(path).bufferedReader(bufferSize = 512).use { it.readLine() }
}.getOrNull()

private fun children(path: String): List<String> = runCatching { File(path).list()?.toList() }.getOrNull().orEmpty()

/** One instance per active session. Do not run in onDraw or on the main thread. */
internal class ClockSampler(
    private val metrics: Set<ClockMetric>,
    private val read: (String) -> String? = ::firstLine,
    private val list: (String) -> List<String> = ::children,
    private val fallbackCpu: () -> CpuTimes? = { null },
    private val fallbackTemp: () -> Int? = { null }
) {
    private var lastCpu: CpuTimes? = null
    private var useHardwareCpu = false
    private var temp: Int? = null
    private var nextTemp = 0L
    private val zones by lazy {
        val root = "/sys/class/thermal"
        list(root).filter { it.startsWith("thermal_zone") }.mapNotNull { name ->
            val dir = "$root/$name"
            if (isCpuZone(read("$dir/type").orEmpty())) "$dir/temp" else null
        }
    }
    private val gpuPaths by lazy {
        val kgsl = "/sys/class/kgsl/kgsl-3d0"
        buildList {
            add("$kgsl/gpu_busy_percentage")
            add("$kgsl/gpubusy")
            add("/sys/class/misc/mali0/device/utilization")
            add("/sys/kernel/gpu/gpu_busy")
            for (name in list("/sys/class/devfreq")) {
                if (name.contains("gpu", true) || name.contains("mali", true)) {
                    add("/sys/class/devfreq/$name/load")
                    add("/sys/class/devfreq/$name/device/utilization")
                }
            }
        }
    }
    private var gpuPath: String? = null
    private fun readGpu(): Int? {
        fun load(path: String) = parseGpuUsage(read(path), pair = path.endsWith("/gpubusy"))
        val known = gpuPath
        if (known != null) load(known)?.let { return it }
        gpuPath = null
        for (path in gpuPaths) {
            if (path == known) continue
            val value = load(path) ?: continue
            gpuPath = path
            return value
        }
        return null
    }

    private fun readCpu(): Int? {
        val proc = parseCpuTimes(read("/proc/stat"))
        val sample = proc ?: fallbackCpu()
        val result = if (useHardwareCpu == (proc == null)) sample?.since(lastCpu) else null
        lastCpu = sample
        useHardwareCpu = proc == null
        return result
    }

    private var nextCpu = 0L
    private var nextGpu = 0L
    private var cpu: Int? = null
    private var gpu: Int? = null

    fun sample(now: Long): ClockReadings {
        if (ClockMetric.CPU_TEMP in metrics && now >= nextTemp) {
            temp = zones.mapNotNull { parseCpuCelsius(read(it)) }.maxOrNull() ?: fallbackTemp()
            nextTemp = now + if (temp == null) 30_000L else 4_000L
        }
        if (ClockMetric.CPU_USAGE in metrics && now >= nextCpu) {
            cpu = readCpu()
            nextCpu = now + if (lastCpu == null) 30_000L else 2_000L
        }
        if (ClockMetric.GPU_USAGE in metrics && now >= nextGpu) {
            gpu = readGpu()
            nextGpu = now + if (gpu == null) 30_000L else 2_000L
        }
        return ClockReadings(cpuTemp = temp, cpuUsage = cpu, gpuUsage = gpu)
    }

    fun nextPoll(): Long? = listOf(nextTemp, nextCpu, nextGpu).filter { it > 0 }.minOrNull()
}
