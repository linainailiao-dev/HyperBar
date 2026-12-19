package com.hyperlyric.status.customclock.monitor

import com.hyperlyric.status.customclock.model.ClockMetric
import com.hyperlyric.status.customclock.model.ClockReadings
import org.junit.Assert.*
import org.junit.Test

class ClockSamplerTest {
    @Test fun cpuUsesTwoSamplesWithoutGuestOrIoWaitDoubleCounting() {
        val first = parseCpuTimes("cpu  10 5 15 50 10 2 3 5 8 5")!!
        assertEquals(CpuTimes(40L, 100L), first)
        assertNull(first.since(null))
        val second = parseCpuTimes("cpu  20 5 20 110 30 4 6 5 17 5")!!
        assertEquals(20, second.since(first))
        assertNull(first.since(second))
        assertNull(first.since(first))
        assertNull(parseCpuTimes("cpu0 5 10 5 0"))
        assertNull(parseCpuTimes("cpu 1 2 -3 4"))
        assertNull(parseCpuTimes("cpu 1 2 3"))
        assertNull(parseCpuTimes(null))
    }

    @Test fun gpuFormatsCannotTurnMismatchedUnitsIntoUsage() {
        assertEquals(14, parseGpuUsage("14 %"))
        assertEquals(15, parseGpuUsage("147477 1000159", pair = true))
        assertEquals(100, parseGpuUsage("100"))
        assertEquals(0, parseGpuUsage("0 9000", pair = true))
        assertNull(parseGpuUsage("0 0", pair = true))
        assertNull(parseGpuUsage("100 50", pair = true))
        assertNull(parseGpuUsage("100 50"))
        assertNull(parseGpuUsage("230 MHz"))
        assertNull(parseGpuUsage("101%"))
        assertNull(parseGpuUsage(null))
    }

    @Test fun temperatureUnitsAndSensors() {
        assertEquals(48, parseCpuCelsius("48100"))
        assertEquals(51, parseCpuCelsius("508"))
        assertEquals(55, parseCpuCelsius("54.6"))
        assertNull(parseCpuCelsius("-273000"))
        assertNull(parseCpuCelsius("999999"))
        assertEquals(35, batteryCelsius(351))
        assertEquals(-5, batteryCelsius(-54))
        assertNull(batteryCelsius(Int.MIN_VALUE))
        for (type in listOf("cpu-3-0", "cpu_therm", "CPU0", "cluster-1")) assertTrue(type, isCpuZone(type))
        for (type in listOf("cpullc", "battery", "gpu0", "skin", "subcpu", "ap")) assertFalse(type, isCpuZone(type))
    }

    @Test fun onlyBatteryDoesNotPollAnyFiles() {
        val sampler = ClockSampler(setOf(ClockMetric.BATTERY_TEMP), read = { error(it) }, list = { error(it) })
        assertEquals(ClockReadings.EMPTY, sampler.sample(0L))
        assertNull(sampler.nextPoll())
    }

    @Test fun cpuOnlyPollsItsOwnPathAndResetsBaselineWhenSourceChanges() {
        var proc: String? = "cpu 10 0 0 90"
        var hw = CpuTimes(400, 800)
        val sampler = ClockSampler(setOf(ClockMetric.CPU_USAGE), read = {
            assertEquals("/proc/stat", it)
            proc
        }, list = { error(it) }, fallbackCpu = { hw })
        assertNull(sampler.sample(0).cpuUsage)
        assertEquals(2000L, sampler.nextPoll())
        proc = "cpu 30 0 0 170"
        assertEquals(20, sampler.sample(2000).cpuUsage)
        proc = null
        assertNull(sampler.sample(4000).cpuUsage)
        hw = CpuTimes(499, 900)
        assertEquals(99, sampler.sample(6000).cpuUsage)
        proc = "cpu 800 0 0 600"
        assertNull(sampler.sample(8000).cpuUsage)
    }

    @Test fun temperatureKeepsHottestCpuOnlyAndHonorsFourSecondInterval() {
        var hottest = "56000"
        var scans = 0
        val sampler = ClockSampler(setOf(ClockMetric.CPU_TEMP), list = {
            scans++
            listOf("thermal_zone0", "thermal_zone1", "thermal_zone2", "cooling_device0")
        }, read = { path ->
            when (path.substringAfterLast("thermal_zone")) {
                "0/type" -> "cpu-3-0"
                "1/type" -> "gpu"
                "2/type" -> "cpu_therm"
                "0/temp" -> "48100"
                "2/temp" -> hottest
                else -> error(path)
            }
        })
        assertEquals(56, sampler.sample(0).cpuTemp)
        hottest = "43000"
        assertEquals(56, sampler.sample(3999).cpuTemp)
        assertEquals(48, sampler.sample(4000).cpuTemp)
        assertEquals(1, scans)
        assertEquals(8000L, sampler.nextPoll())
    }

    @Test fun unavailableMetricBacksOffIndependentlyAndCanRecover() {
        var gpu: String? = null
        var attempts = 0
        val sampler = ClockSampler(setOf(ClockMetric.CPU_TEMP, ClockMetric.GPU_USAGE), read = { path ->
            if (path.endsWith("gpu_busy_percentage")) { attempts++; gpu } else null
        }, list = { emptyList() }, fallbackTemp = { 45 })
        assertEquals(ClockReadings(cpuTemp = 45), sampler.sample(0))
        assertEquals(4000L, sampler.nextPoll())
        gpu = "42%"
        assertNull(sampler.sample(4000).gpuUsage)
        assertEquals(1, attempts)
        assertEquals(42, sampler.sample(30_000).gpuUsage)
        assertEquals(32_000L, sampler.nextPoll())
        gpu = null
        assertNull(sampler.sample(32_000).gpuUsage)
    }
}
