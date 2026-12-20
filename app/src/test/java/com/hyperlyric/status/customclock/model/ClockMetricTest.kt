package com.hyperlyric.status.customclock.model

import java.util.Calendar
import org.junit.Assert.*
import org.junit.Test

class ClockMetricTest {
    private val nodes = ClockNodeType.entries.filter { it.metric != null }.map { type ->
        ClockNode(type.key, type, format = "value", oyDp = -4.25f)
    }
    private val out = ClockNode("out", ClockNodeType.OUTPUT)
    private val readings = ClockReadings(cpuTemp = 52, batteryTemp = 34, cpuUsage = 20, gpuUsage = 0)

    @Test fun onlyWiredLayersStartMonitoringAndSupportModifiers() {
        val pill = ClockNode("pill", ClockNodeType.PILL)
        val graph = CustomClockGraph(nodes + pill + out, listOf(
            ClockEdge("cpuTemp", "layer", "pill", "in"),
            ClockEdge("pill", "out", "out", "layers")
        )).sanitized()
        val config = CustomClockCompiler.compile(graph)
        assertEquals(setOf(ClockMetric.CPU_TEMP), config.metrics)
        assertNotNull(config.layers.single().pill)
        assertFalse(config.hasSeconds)
        assertTrue(CustomClockCompiler.compile(graph.copy(edges = emptyList())).metrics.isEmpty())
    }

    @Test fun uniqueMetricKeysAndFormatsSurviveCompilation() {
        assertEquals(ClockMetric.entries.size, nodes.size)
        for (node in nodes) {
            assertTrue(node.type.isPositionSource)
            assertEquals(node.type, ClockNodeType.fromKey(node.type.key))
        }
        val graph = CustomClockGraph(nodes + out, nodes.map { ClockEdge(it.id, "layer", "out", "layers") })
        val config = CustomClockCompiler.compile(graph.sanitized())
        assertEquals(ClockMetric.entries.toSet(), config.metrics)
        val cal = Calendar.getInstance()
        val values = config.layers.associate { layer ->
            assertEquals(-4.25f, layer.oyDp, 0f)
            layer.nodeId to CustomClockFormatter.formatLayer(layer, cal, readings)
        }
        assertEquals(mapOf(
            "cpuTemp" to "52℃", "batteryTemp" to "34℃", "cpuUsage" to "20%", "gpuUsage" to "0%",
            "power" to "--W", "memoryAvailable" to "--GiB", "memoryUsage" to "--%",
            "cpuFreq" to "--MHz", "gpuFreq" to "--MHz", "refreshRate" to "--Hz"
        ), values)
    }

    @Test fun missingDataNeverUsesAnExampleOrAFakeZero() {
        assertEquals("CPU --%", ClockMetric.CPU_USAGE.format(null, "label"))
        assertEquals("--℃", ClockMetric.BATTERY_TEMP.format(null, "value"))
        assertEquals("--", ClockMetric.GPU_USAGE.format(null, "number"))
        assertEquals("电池 34℃", ClockMetric.BATTERY_TEMP.format(34, "label"))
        assertEquals("0", ClockMetric.GPU_USAGE.format(0, "number"))
    }
}
