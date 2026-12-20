package com.hyperlyric.status.customclock.project

import com.hyperlyric.status.customclock.model.ClockEdge
import com.hyperlyric.status.customclock.model.ClockMetric
import com.hyperlyric.status.customclock.model.ClockNode
import com.hyperlyric.status.customclock.model.ClockNodeType
import com.hyperlyric.status.customclock.model.CustomClockCompiler
import com.hyperlyric.status.customclock.model.CustomClockConfig
import com.hyperlyric.status.customclock.model.CustomClockFormatter
import com.hyperlyric.status.customclock.model.CustomClockGraph
import com.hyperlyric.status.customclock.model.ResolvedColor
import com.hyperlyric.status.customclock.ui.galleryPeriodMs
import org.junit.Assert.*
import org.junit.Test

class ClockOutputRegressionTest {
    private val base = ClockProject.create("clock", ClockProject.starter(false))
    private val time = base.graph.nodeById("time")!!
    private val output = base.graph.outputNode()!!

    private fun graph(vararg layers: ClockNode) = CustomClockGraph(
        layers.toList() + output, layers.map { ClockEdge(it.id, "layer", output.id, "layers") }
    )

    @Test fun linkedBlankLayersCanBeSavedButNeverReplaceTheClock() {
        val current = base.applied()!!
        val empty = listOf(
            time.copy(format = ""), time.copy(format = "   "), time.copy(format = "'  '"),
            ClockNode("date", ClockNodeType.DATE, format = "''"),
            ClockNode("week", ClockNodeType.WEEKDAY, format = " "),
            ClockNode("text", ClockNodeType.TEXT), ClockNode("text", ClockNodeType.TEXT, text = " 　")
        )
        for (layer in empty) {
            val saved = base.saved(graph(layer))
            val compiled = CustomClockCompiler.compile(saved.graph)
            assertEquals(1, compiled.layers.size)
            assertTrue(CustomClockFormatter.formatLayer(compiled.layers.single(), 0L).isBlank())
            assertFalse(compiled.hasDisplayContent)
            assertNull(saved.applied())
            assertSame(current, saved.configAfterSave(current, apply = false))
            assertSame(current, saved.configAfterSave(current, apply = true))
            val encoded = ClockProjectTransfer.encode(listOf(saved))
            assertEquals(saved, ClockProjectTransfer.decode(encoded).single())
        }
    }

    @Test fun clearingTheStarterFormatDuringLivePreviewRestoresTheCommittedGraph() {
        val current = base.applied()!!
        val sent = mutableListOf<CustomClockConfig>()
        val preview = ClockLivePreview(base.id, { current }) { sent.add(it) }
        fun format(pattern: String) = base.graph.copy(nodes = base.graph.nodes.map {
            if (it.id == time.id) it.copy(format = pattern) else it
        })
        val edited = format("HH:mm:ss")
        val blank = format("")
        assertEquals(base.graph.edges, blank.edges)
        preview.update(edited, null)
        preview.update(blank, null)
        preview.update(format(" "), null)
        assertEquals(listOf(current.copy(graph = edited), current), sent)
        assertNull(base.saved(blank).applied())
    }

    @Test fun anyVisibleLayerOrMissingSensorPlaceholderKeepsTheClockActive() {
        val blank = time.copy(format = "")
        val sensor = ClockNode("cpu", ClockNodeType.CPU_USAGE, format = "number")
        val data = graph(blank, sensor)
        val compiled = CustomClockCompiler.compile(data)
        assertTrue(compiled.hasDisplayContent)
        assertEquals("--", CustomClockFormatter.formatLayer(compiled.layers.last(), 0L))
        assertEquals(setOf(ClockMetric.CPU_USAGE), compiled.metrics)
        assertNotNull(base.saved(data).applied())
        assertNotNull(base.saved(graph(blank, ClockNode("text", ClockNodeType.TEXT, text = "x"))).applied())
        assertNotNull(base.saved(graph(time.copy(format = "'s'"))).applied())
    }

    @Test fun disconnectedSwitchSecondsAndMetricsDoNotSubscribeUntilConnected() {
        val minute = graph(time.copy(format = "HH:mm 'ss'"))
        val standby = minute.copy(nodes = minute.nodes + listOf(
            ClockNode("sec", ClockNodeType.TIME, format = "ss"),
            ClockNode("gpu", ClockNodeType.GPU_USAGE),
            ClockNode("switch", ClockNodeType.CHARGE_COLOR),
            ClockNode("normal", ClockNodeType.SYSTEM_COLOR),
            ClockNode("charging", ClockNodeType.COLOR, colorHex = "#123456")
        ), edges = minute.edges + listOf(
            ClockEdge("normal", "color", "switch", "normal"),
            ClockEdge("charging", "color", "switch", "charging"),
            ClockEdge("switch", "color", "sec", "color")
        ))
        val idle = CustomClockCompiler.compile(standby)
        assertFalse(idle.hasSeconds)
        assertFalse(idle.usesCharging)
        assertFalse(standby.usesCharging)
        assertTrue(idle.metrics.isEmpty())
        val textOnly = base.saved(graph(ClockNode("title", ClockNodeType.TEXT, text = "Hi")))
        val minutes = base.saved(standby)
        assertEquals(0L, galleryPeriodMs(listOf(textOnly)))
        assertEquals(60_000L, galleryPeriodMs(listOf(textOnly, minutes)))

        val connected = standby.copy(edges = standby.edges + listOf(
            ClockEdge("gpu", "layer", "out", "layers"), ClockEdge("sec", "layer", "out", "layers")
        ))
        val normal = CustomClockCompiler.compile(connected)
        val charging = CustomClockCompiler.compile(connected, charging = true)
        assertTrue(normal.hasSeconds)
        assertTrue(connected.usesCharging && normal.usesCharging && charging.usesCharging)
        assertEquals(setOf(ClockMetric.GPU_USAGE), normal.metrics)
        assertEquals(ResolvedColor.SystemTint, normal.layers.last().baseColor)
        assertEquals(ResolvedColor.Solid(0xff123456.toInt()), charging.layers.last().baseColor)
        assertEquals(1_000L, galleryPeriodMs(listOf(minutes, base.saved(connected), textOnly)))
        assertSame(idle, CustomClockCompiler.compile(standby))
    }
}
