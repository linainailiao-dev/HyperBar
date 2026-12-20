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
    private val fallbackTemp: () -> Int? = { null },
    private val readMemory: () -> ClockMemory? = { null },
    private val readCurrent: () -> Int? = { null }
) {
    private var lastCpu: CpuTimes? = null
    private var useHardwareCpu = false
    private val zones by lazy {
        val root = "/sys/class/thermal"
        list(root).filter { it.startsWith("thermal_zone") }.mapNotNull { name ->
            val dir = "$root/$name"
            if (isCpuZone(read("$dir/type").orEmpty())) "$dir/temp" else null
        }
    }
    private val devfreq by lazy { list("/sys/class/devfreq") }
    private val gpuPaths by lazy {
        val kgsl = "/sys/class/kgsl/kgsl-3d0"
        buildList {
            add("$kgsl/gpu_busy_percentage")
            add("$kgsl/gpubusy")
            add("/sys/class/misc/mali0/device/utilization")
            add("/sys/kernel/gpu/gpu_busy")
            for (name in devfreq) {
                if (name.contains("gpu", true) || name.contains("mali", true)) {
                    add("/sys/class/devfreq/$name/load")
                    add("/sys/class/devfreq/$name/device/utilization")
                }
            }
        }
    }
    private val gpuLoadNode = GpuNode()
    private val gpuFrequencyNode = GpuNode()

    /** Remember each working node independently and try the others if it disappears. */
    private class GpuNode {
        private var preferred: String? = null

        fun sample(paths: List<String>, load: (String) -> Int?): Int? {
            val known = preferred
            if (known != null) load(known)?.let { return it }
            preferred = null
            for (path in paths) {
                if (path == known) continue
                val value = load(path) ?: continue
                preferred = path
                return value
            }
            return null
        }
    }

    private fun readCpu(): Int? {
        val proc = parseCpuTimes(read("/proc/stat"))
        val sample = proc ?: fallbackCpu()
        val result = if (useHardwareCpu == (proc == null)) sample?.since(lastCpu) else null
        lastCpu = sample
        useHardwareCpu = proc == null
        return result
    }

    private fun readCpuFrequency(): Int? {
        val root = "/sys/devices/system/cpu"
        val online = onlineCores(read("$root/online")).ifEmpty {
            list(root).mapNotNullTo(mutableSetOf()) { name ->
                val id = name.removePrefix("cpu").toIntOrNull() ?: return@mapNotNullTo null
                id.takeIf { name == "cpu$id" && read("$root/$name/online")?.trim() == "1" }
            }
        }
        fun frequency(dir: String) =
            cpuMHz(read("$dir/scaling_cur_freq")) ?: cpuMHz(read("$dir/cpuinfo_cur_freq"))
        online.mapNotNull { frequency("$root/cpu$it/cpufreq") }.maxOrNull()?.let { return it }

        // Some devices expose the policy directory but block per-core symlinks.
        // affected_cpus (unlike related_cpus) contains only the currently online CPUs.
        val policies = "$root/cpufreq"
        return list(policies).mapNotNull { name ->
            if (!name.startsWith("policy")) return@mapNotNull null
            val dir = "$policies/$name"
            val affected = onlineCores(read("$dir/affected_cpus")?.trim()?.replace(whitespace, ","))
            if (affected.isEmpty() || (online.isNotEmpty() && affected.none { it in online })) null
            else frequency(dir)
        }.maxOrNull()
    }

    private val gpuDevices by lazy {
        val gpuName = Regex("(?:^|[.:_-])gpu(?:freq)?[0-9]*$", RegexOption.IGNORE_CASE)
        devfreq.filter { name ->
            name.contains("mali", true) || gpuName.containsMatchIn(name) || name == "kgsl-3d0"
        }
    }
    private val gpuFrequencyPaths by lazy {
        buildList {
            add("/sys/class/kgsl/kgsl-3d0/gpuclk")
            add("/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq")
            for (name in gpuDevices) add("/sys/class/devfreq/$name/cur_freq")
            add("/sys/class/misc/mali0/device/clock")
            add("/sys/kernel/gpu/gpu_clock")
        }
    }

    private val temp = Probe(4_000L) {
        zones.mapNotNull { parseCpuCelsius(read(it)) }.maxOrNull() ?: fallbackTemp()
    }.takeIf { ClockMetric.CPU_TEMP in metrics }
    private val cpu = Probe(available = { lastCpu != null }) { readCpu() }
        .takeIf { ClockMetric.CPU_USAGE in metrics }
    private val gpu = Probe {
        gpuLoadNode.sample(gpuPaths) { parseGpuUsage(read(it), pair = it.endsWith("/gpubusy")) }
    }.takeIf { ClockMetric.GPU_USAGE in metrics }
    private val cpuFreq = Probe { readCpuFrequency() }.takeIf { ClockMetric.CPU_FREQ in metrics }
    private val gpuFreq = Probe {
        gpuFrequencyNode.sample(gpuFrequencyPaths) { gpuMHz(read(it)) }
    }.takeIf { ClockMetric.GPU_FREQ in metrics }
    private val memory = Probe { readMemory() }.takeIf {
        ClockMetric.MEMORY_AVAILABLE in metrics || ClockMetric.MEMORY_USAGE in metrics
    }
    private val current = Probe { readCurrent()?.takeIf(::validCurrent) }.takeIf { ClockMetric.POWER in metrics }
    private val probes = listOfNotNull(temp, cpu, gpu, cpuFreq, gpuFreq, memory, current)

    // Merge with the latest voltage and charge direction on the monitor thread.
    val currentMicroamps: Int? get() = current?.value

    fun sample(now: Long): ClockReadings {
        probes.forEach { it.update(now) }
        return ClockReadings(
            cpuTemp = temp?.value, cpuUsage = cpu?.value, gpuUsage = gpu?.value,
            cpuFreq = cpuFreq?.value, gpuFreq = gpuFreq?.value,
            memoryAvailable = memory?.value?.availableMiB?.takeIf { ClockMetric.MEMORY_AVAILABLE in metrics },
            memoryUsage = memory?.value?.usedPercent?.takeIf { ClockMetric.MEMORY_USAGE in metrics }
        )
    }

    fun nextPoll(): Long? = probes.minOfOrNull { it.next }

    /** Slow down only the missing source. CPU usage also needs a second sample to warm up. */
    private class Probe<T>(
        private val period: Long = CLOCK_SAMPLE_MS,
        private val available: (T?) -> Boolean = { it != null },
        private val read: () -> T?
    ) {
        var next = 0L
            private set
        var value: T? = null
            private set

        fun update(now: Long) {
            if (now < next) return
            value = try { read() } catch (_: SecurityException) { null }
            next = now + if (available(value)) period else 30_000L
        }
    }
}
