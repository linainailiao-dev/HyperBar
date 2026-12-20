package com.hyperlyric.status.customclock.monitor

import com.hyperlyric.status.customclock.model.ClockMetric
import com.hyperlyric.status.customclock.model.ClockReadings
import org.junit.Assert.*
import org.junit.Test

class ClockSensorValuesTest {
    @Test fun powerUsesInstantaneousMicroampsAndMillivoltsAndNormalizesPolarity() {
        assertEquals(-36, batteryPower(900_000, 4000, false))
        assertEquals(36, batteryPower(-900_000, 4000, true))
        assertEquals(-36, batteryPower(-900_000, 4000, null))
        assertEquals(36, batteryPower(900_000, 4000, null))
        assertEquals(0, batteryPower(0, 4000, null))
        assertEquals(-1, batteryPower(-12_500, 4000, false))
        assertNull(batteryPower(null, 4000, true))
        assertNull(batteryPower(Int.MIN_VALUE, 4000, null))
        assertNull(batteryPower(Int.MAX_VALUE, 4000, false))
        assertNull(batteryPower(-900_000, 0, true))
        assertNull(batteryPower(-900_000, 4_000_000, true))
    }

    @Test fun formatKeepsRawUnitsForCurvesAndAppliesPrecisionOnlyToText() {
        val sample = ClockReadings(power = -36, memoryAvailable = 4608, memoryUsage = 62,
            cpuFreq = 2842, gpuFreq = 710, refreshRate = 120)
        assertEquals(-36, sample[ClockMetric.POWER])
        assertEquals(4608, sample[ClockMetric.MEMORY_AVAILABLE])
        val strings = mapOf(
            ClockMetric.POWER to "-3.6W", ClockMetric.MEMORY_AVAILABLE to "4.5GiB",
            ClockMetric.MEMORY_USAGE to "62%", ClockMetric.CPU_FREQ to "2842MHz",
            ClockMetric.GPU_FREQ to "710MHz", ClockMetric.REFRESH_RATE to "120Hz"
        )
        for ((metric, value) in strings) {
            assertEquals(value, metric.format(sample[metric], "value"))
            assertEquals("${metric.label} $value", metric.format(sample[metric], "label"))
            assertEquals("--${metric.unit}", metric.format(null, "value"))
            assertEquals("--", metric.format(null, "number"))
        }
        assertEquals("-0.1", ClockMetric.POWER.format(-1, "number"))
        assertEquals("0.0", ClockMetric.POWER.format(0, "number"))
        assertEquals("2.0", ClockMetric.MEMORY_AVAILABLE.format(2048, "number"))
    }

    @Test fun memoryAndCurrentUseIndependentBackoffAndNoFiles() {
        val mib = 1024L * 1024
        assertNull(memoryReading(0, 0))
        assertNull(memoryReading(-1, mib))
        assertNull(memoryReading(mib + 1, mib))
        var calls = 0
        var current = Int.MIN_VALUE
        val sampler = ClockSampler(
            setOf(ClockMetric.POWER, ClockMetric.MEMORY_AVAILABLE, ClockMetric.MEMORY_USAGE),
            read = { error(it) }, list = { error(it) },
            readMemory = { calls++; memoryReading(3072 * mib, 8192 * mib) },
            readCurrent = { current }
        )
        assertEquals(ClockReadings(memoryAvailable = 3072, memoryUsage = 63), sampler.sample(0))
        assertNull(sampler.currentMicroamps)
        current = 1_000_000
        sampler.sample(1999)
        assertEquals(1, calls)
        sampler.sample(2000)
        assertEquals(2, calls)
        assertNull(sampler.currentMicroamps)
        sampler.sample(30_000)
        assertEquals(current, sampler.currentMicroamps)
        assertEquals(3, calls)
    }

    @Test fun restrictedSourceDoesNotSuppressAnotherReading() {
        val sampler = ClockSampler(
            setOf(ClockMetric.MEMORY_AVAILABLE, ClockMetric.CPU_FREQ),
            read = { throw SecurityException() }, list = { error(it) },
            readMemory = { ClockMemory(1024, 75) }
        )
        assertEquals(ClockReadings(memoryAvailable = 1024), sampler.sample(0))
        assertEquals(2000L, sampler.nextPoll())
    }

    @Test fun cpuUsesHighestCurrentFrequencyOnlyAmongOnlineCores() {
        var mask = "0-1,3"
        val paths = mutableListOf<String>()
        val sampler = ClockSampler(setOf(ClockMetric.CPU_FREQ), read = { path ->
            paths.add(path)
            when {
                path.endsWith("/online") -> mask
                "/cpu0/" in path -> "1050000"
                "/cpu1/" in path -> "2000000"
                "/cpu2/" in path -> "4111500"
                path.endsWith("/cpu3/cpufreq/cpuinfo_cur_freq") -> "2841600"
                else -> null
            }
        }, list = { error(it) })
        assertEquals(2842, sampler.sample(0).cpuFreq)
        assertTrue(paths.none { "/cpu2/" in it })
        mask = "0-1"
        assertEquals(2842, sampler.sample(1999).cpuFreq)
        assertEquals(2000, sampler.sample(2000).cpuFreq)
        assertTrue(onlineCores("0-10000000").isEmpty())
        assertTrue(onlineCores("3-1").isEmpty())
        assertNull(cpuMHz("0"))
        assertNull(cpuMHz("2000000000"))
    }

    @Test fun cpuPolicyFallbackRequiresOnlineMembersAndIgnoresMaximumFrequency() {
        val sampler = ClockSampler(setOf(ClockMetric.CPU_FREQ), read = { path ->
            when {
                path.endsWith("/policy0/affected_cpus") -> "0 1 2 3"
                path.endsWith("/policy0/scaling_cur_freq") -> "1416000"
                path.endsWith("/policy4/affected_cpus") -> ""
                path.endsWith("/policy4/scaling_cur_freq") -> "2900000"
                path.endsWith("/scaling_max_freq") -> "3300000"
                else -> null
            }
        }, list = { path -> if (path.endsWith("/cpufreq")) listOf("policy0", "policy4") else emptyList() })
        assertEquals(1416, sampler.sample(0).cpuFreq)
    }

    @Test fun gpuUsesCurrentFrequencyAndCanRecoverWhenASourceDisappears() {
        assertEquals(710, gpuMHz("710"))
        assertEquals(710, gpuMHz("710000"))
        assertEquals(710, gpuMHz("710000000"))
        assertNull(gpuMHz("-1"))
        assertNull(gpuMHz("0"))
        assertNull(gpuMHz("100 %"))
        var kgsl: String? = "815000000"
        val sampler = ClockSampler(setOf(ClockMetric.GPU_FREQ), read = { path ->
            when {
                path.endsWith("/gpuclk") -> kgsl
                path.endsWith("/mali0/cur_freq") -> "410000000"
                else -> null
            }
        }, list = { listOf("mali0") })
        assertEquals(815, sampler.sample(0).gpuFreq)
        kgsl = null
        assertEquals(410, sampler.sample(2000).gpuFreq)
    }

    @Test fun refreshRateUsesDisplayEventsWithoutFilePollingOrAnAssumedDefault() {
        assertNull(refreshHertz(null))
        assertNull(refreshHertz(Float.NaN))
        assertNull(refreshHertz(Float.POSITIVE_INFINITY))
        assertNull(refreshHertz(0f))
        assertEquals(120, refreshHertz(119.88f))
        val sampler = ClockSampler(setOf(ClockMetric.REFRESH_RATE), read = { error(it) }, list = { error(it) })
        assertEquals(ClockReadings.EMPTY, sampler.sample(0))
        assertNull(sampler.nextPoll())
    }
}
