package com.hyperlyric.status.customclock.monitor

import com.hyperlyric.status.customclock.model.ClockMetric
import com.hyperlyric.status.customclock.model.ClockReadings
import org.junit.Assert.*
import org.junit.Test

class ClockHistoryTest {
    @Test fun noChartRequiresNoSamplingAndNoSeries() {
        val history = ClockHistory(emptySet())
        val reading = ClockReadings(cpuFreq = 2000)
        assertSame(reading, history.merge(reading, 0))
        assertNull(history.nextSample)
    }

    @Test fun constantValuesAdvanceWithoutDuplicatesFromTheSameInterval() {
        val history = ClockHistory(setOf(ClockMetric.POWER))
        val sample = ClockReadings(power = -36, memoryUsage = 50)
        val first = history.merge(sample, 100)
        assertEquals(2100L, history.nextSample)
        val early = history.merge(sample.copy(power = 4), 1500)
        assertEquals(4, early.power)
        assertEquals(first.history, early.history)
        val second = history.merge(sample, 2100)
        assertEquals(mapOf(ClockMetric.POWER to listOf(-36, -36)), second.history)
        assertEquals(listOf(-36), first.history[ClockMetric.POWER])
        assertEquals(second.history, history.merge(sample, 0).history)
    }

    @Test fun missingReadingsAndSkippedIntervalsLeaveGapsForEachSelectedMetric() {
        val history = ClockHistory(setOf(ClockMetric.BATTERY_TEMP, ClockMetric.REFRESH_RATE))
        history.merge(ClockReadings(refreshRate = 120), 0)
        history.merge(ClockReadings(batteryTemp = 37), 2000)
        val result = history.merge(ClockReadings(batteryTemp = 36, refreshRate = 60), 8000)
        assertEquals(listOf(null, 37, null, null, 36), result.history[ClockMetric.BATTERY_TEMP])
        assertEquals(listOf(120, null, null, null, 60), result.history[ClockMetric.REFRESH_RATE])
    }

    @Test fun windowKeepsOnlyTheMostRecentSixtyPointsEvenAfterLongPauses() {
        val history = ClockHistory(setOf(ClockMetric.CPU_USAGE))
        for (index in 0..60) history.merge(ClockReadings(cpuUsage = index), index * 2000L)
        val full = history.merge(ClockReadings(cpuUsage = 61), 122_000)
        assertEquals((2..61).toList(), full.history[ClockMetric.CPU_USAGE])
        val resumed = history.merge(ClockReadings(cpuUsage = 5), 9_000_000)
        assertEquals(List(59) { null } + 5, resumed.history[ClockMetric.CPU_USAGE])
    }
}
