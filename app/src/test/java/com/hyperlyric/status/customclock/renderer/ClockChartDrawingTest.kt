package com.hyperlyric.status.customclock.renderer

import com.hyperlyric.status.customclock.model.ClockAnchor
import com.hyperlyric.status.customclock.model.ClockBox
import com.hyperlyric.status.customclock.model.ClockChart
import com.hyperlyric.status.customclock.model.ClockMetric
import com.hyperlyric.status.customclock.model.ClockNodeType
import com.hyperlyric.status.customclock.model.ClockReadings
import com.hyperlyric.status.customclock.model.ClockVisibility
import com.hyperlyric.status.customclock.model.ClockWarning
import com.hyperlyric.status.customclock.model.CompiledClockLayer
import com.hyperlyric.status.customclock.model.CompiledPill
import com.hyperlyric.status.customclock.model.CustomClockCompiler
import com.hyperlyric.status.customclock.model.ResolvedColor
import com.hyperlyric.status.customclock.project.ClockProject
import org.junit.Assert.*
import org.junit.Test
import java.util.TimeZone

class ClockChartDrawingTest {
    private val base = CustomClockCompiler.compile(ClockProject.starter(false))
    private val chart = ClockChart(ClockMetric.CPU_USAGE, widthDp = 36f, heightDp = 8f, samples = 9)
    private val bar = base.layers.single().copy(
        nodeId = "load", type = ClockNodeType.PROGRESS, chart = chart,
        anchor = ClockAnchor.RIGHT, oxDp = 4f, oyDp = 2f,
        pill = CompiledPill(ResolvedColor.SystemTint, radiusDp = 6f, padXDp = 2f, padYDp = 1f)
    )

    @Test fun fractionDistinguishesZeroFromMissingAndRespectsSignedRawRanges() {
        assertNull(chart.fraction(null))
        assertEquals(0f, chart.fraction(0)!!, 0f)
        assertEquals(1f, chart.fraction(135)!!, 0f)
        val power = chart.copy(metric = ClockMetric.POWER, min = -100, max = 300)
        assertEquals(0.125f, power.fraction(-50)!!, 0f)
        assertEquals(0f, power.fraction(Int.MIN_VALUE)!!, 0f)
        val memory = chart.copy(metric = ClockMetric.MEMORY_AVAILABLE, max = 16384)
        assertEquals(0.25f, memory.fraction(4096)!!, 0f)
        assertNull(chart.copy(max = 0).fraction(0))
    }

    private fun points(
        values: List<Int?>, cpu: Int? = null, spec: ClockChart = chart
    ): List<Triple<SparkPoint, Float, Float>> = buildList {
        val readings = ClockReadings(cpuUsage = cpu, history = mapOf(spec.metric to values))
        spec.visitSparkline(readings) { kind, x, value -> add(Triple(kind, x, value)) }
    }

    @Test fun gapsBreakThePathAndKeepTheirTimeSlotsAfterCropping() {
        val data = listOf(60, 80, 0, 25, null, 100, null, 75, 50, null, null)
        assertEquals(listOf(
            Triple(SparkPoint.START, 0f, 0f), Triple(SparkPoint.LINE, 0.125f, 0.25f),
            Triple(SparkPoint.DOT, 0.375f, 1f),
            Triple(SparkPoint.START, 0.625f, 0.75f), Triple(SparkPoint.LINE, 0.75f, 0.5f)
        ), points(data))
        assertEquals(60, points(List(100) { 35 }, spec = chart.copy(samples = 90)).size)
    }

    @Test fun currentValueCanSeedAnEmptyWindowWithoutInventingHistory() {
        assertTrue(points(emptyList()).isEmpty())
        assertTrue(points(listOf(null, null)).isEmpty())
        assertEquals(listOf(Triple(SparkPoint.DOT, 1f, 0f)), points(emptyList(), cpu = 0))
        assertEquals(listOf(Triple(SparkPoint.DOT, 0.875f, 1f)), points(listOf(100, null)))
    }

    @Test fun stageAndReplacementSharePaddedChartDimensionsAndIgnoreHiddenLayers() {
        val hidden = base.layers.single().copy(oxDp = 100f, showInState = false)
        val clock = CustomClockDrawable().apply {
            density = 2f
            config = base.copy(scale = 1.5f, autoWidth = true, layers = listOf(hidden, bar))
        }
        val stage = clock.stageMetrics(2f, 0L)
        assertEquals(ClockBox("load", -34f, -3f, 6f, 7f), stage.boxes.single())
        assertEquals(123f, stage.width, 0f)
        assertEquals(123, clock.replacementWidthPx(0L))
        clock.config = clock.config.copy(layers = listOf(hidden, bar.copy(chart = chart.copy(widthDp = 40f))))
        assertEquals(135, clock.replacementWidthPx(0L))
        clock.config = clock.config.copy(layers = listOf(hidden, bar.copy(visibility = ClockVisibility.AVAILABLE)))
        assertNull(clock.replacementWidthPx(0L))
        assertTrue(clock.stageMetrics(2f, 0L).boxes.isEmpty())
        clock.readings = ClockReadings(cpuUsage = 0)
        assertEquals(123, clock.replacementWidthPx(0L))
    }

    @Test fun draggingReusesPlotsWhileWarningsVisibilityAndHistoryInvalidateThem() {
        val cache = ClockSceneCache<Any, Any>({ _, _, _, _, _ -> Any() }, { _, _, measured -> measured })
        val zone = TimeZone.getTimeZone("UTC")
        val temp = chart.copy(metric = ClockMetric.CPU_TEMP)
        val line = bar.copy(type = ClockNodeType.SPARKLINE, chart = temp)
        val readings = ClockReadings(cpuTemp = 80)
        fun frame(layer: CompiledClockLayer, data: ClockReadings = readings) =
            cache.get(base.copy(layers = listOf(layer)), 2f, 0L, zone, data)
        val original = frame(line)
        assertSame(original, frame(line.copy(oxDp = 10f)))
        assertNotSame(original, frame(line.copy(warning = ClockWarning(75))))
        val normal = frame(line)
        assertNotSame(normal, frame(line.copy(showInState = false)))
        val restored = frame(line)
        assertNotSame(restored, frame(line, readings.copy(history = mapOf(temp.metric to listOf(78, 80)))))
    }
}
