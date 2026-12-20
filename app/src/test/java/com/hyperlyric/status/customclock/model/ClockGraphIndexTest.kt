package com.hyperlyric.status.customclock.model

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import kotlin.system.measureNanoTime

class ClockGraphIndexTest {
    private val first = ClockNode("one", ClockNodeType.TIME, format = "HH:mm")
    private val second = ClockNode("two", ClockNodeType.TEXT, text = "clock")
    private val out = ClockNode("out", ClockNodeType.OUTPUT)
    private val red = ClockNode("red", ClockNodeType.COLOR, colorHex = "#F00")
    private val blue = ClockNode("blue", ClockNodeType.COLOR, colorHex = "#00F")

    @Test fun forgivingDecodeKeepsFirstSingleAndOrderedDistinctMultipleInputs() {
        val links = listOf(
            ClockEdge("two", "layer", "out", "layers"),
            ClockEdge("red", "color", "one", "color"),
            ClockEdge("one", "layer", "out", "layers")
        )
        val graph = CustomClockGraph(
            listOf(first.copy(sizeDp = 400f), second, out, red, blue, first),
            links + links + ClockEdge("blue", "color", "one", "color")
        )
        val parsed = CustomClockConfig.fromJsonObject(CustomClockConfig(graph = graph).toJsonObject()).graph
        assertEquals(links, parsed.edges)
        assertEquals(5, parsed.nodes.size)
        assertEquals(24f, parsed.nodeById("one")!!.sizeDp, 0f)
        assertEquals(parsed, parsed.sanitized())
        val normal = CustomClockCompiler.compile(parsed)
        assertEquals(listOf("two", "one"), normal.layers.map { it.nodeId })
        assertEquals(ResolvedColor.Solid(0xffff0000.toInt()), normal.layers.last().baseColor)
        val replacement = CustomClockCompiler.connect(parsed, "blue", "color", "one", "color")!!
        assertNotSame(parsed.index, replacement.index)
        assertEquals(ResolvedColor.Solid(0xff0000ff.toInt()),
            CustomClockCompiler.compile(replacement).layers.last().baseColor)
        assertSame(normal, CustomClockCompiler.compile(parsed))
    }

    @Test fun retainsBothChargePathsAndRejectsClosingAnUnselectedCycle() {
        val switch = ClockNode("switch", ClockNodeType.CHARGE_COLOR)
        val nested = ClockNode("nested", ClockNodeType.CHARGE_COLOR)
        val graph = CustomClockGraph(listOf(first, out, red, blue, switch, nested), listOf(
            ClockEdge("red", "color", "switch", "normal"),
            ClockEdge("blue", "color", "nested", "charging"),
            ClockEdge("nested", "color", "switch", "charging"),
            ClockEdge("switch", "color", "one", "color"),
            ClockEdge("one", "layer", "out", "layers")
        ))
        val normal = CustomClockCompiler.compile(graph)
        val charging = CustomClockCompiler.compile(graph, true)
        assertEquals(ResolvedColor.Solid(0xffff0000.toInt()), normal.layers.single().baseColor)
        assertEquals(ResolvedColor.Solid(0xff0000ff.toInt()), charging.layers.single().baseColor)
        assertSame(charging, CustomClockCompiler.compile(graph, true))
        assertNull(CustomClockCompiler.connect(graph, "switch", "color", "nested", "normal"))
    }

    @Test fun compareDecodeAndCompileAtRepresentativeGraphSizes() {
        // Host-JVM diagnostics only. Neither a particular VM nor a timing budget is required.
        // Android stubs exclude java.management, even though local Gradle tests run on a JDK.
        val sampleBytes = runCatching {
            val bean = Class.forName("java.lang.management.ManagementFactory")
                .getMethod("getThreadMXBean").invoke(null)
            val read = Class.forName("com.sun.management.ThreadMXBean")
                .getMethod("getThreadAllocatedBytes", java.lang.Long.TYPE)
            val thread = Thread.currentThread().id
            val sample: () -> Long? = { (read.invoke(bean, thread) as Long).takeIf { it >= 0 } }
            sample
        }.getOrNull()
        for (count in listOf(8, 32, 128)) {
            val sources = List(count - 2) { first.copy(id = "t$it") }
            val edges = sources.reversed().flatMap { node -> listOf(
                ClockEdge("red", "color", node.id, "color"),
                ClockEdge(node.id, "layer", "out", "layers")
            ) }
            val graph = CustomClockGraph(sources + red + out, edges)
            val json = CustomClockConfig(graph = graph).toJsonObject().toString()
            fun decode() = CustomClockConfig.fromJsonObject(JSONObject(json)).graph
            repeat(4) { CustomClockCompiler.compile(decode()) }
            val iterations = 12
            val parsed = ArrayList<CustomClockGraph>(iterations)
            val before = sampleBytes?.invoke()
            val decodeNs = measureNanoTime { repeat(iterations) { parsed.add(decode()) } }
            val middle = sampleBytes?.invoke()
            val compileNs = measureNanoTime { for (item in parsed) CustomClockCompiler.compile(item) }
            val after = sampleBytes?.invoke()
            val decodeBytes = if (before == null || middle == null) null else (middle - before) / iterations
            val compileBytes = if (middle == null || after == null) null else (after - middle) / iterations
            println("ClockGraph nodes=$count decodeNs=${decodeNs / iterations} decodeBytes=$decodeBytes " +
                "compileNs=${compileNs / iterations} compileBytes=$compileBytes")
            val expectedIds = sources.map { it.id }.reversed()
            for (item in parsed) {
                assertEquals(graph, item)
                val result = CustomClockCompiler.compile(item)
                assertEquals(expectedIds, result.layers.map { it.nodeId })
                assertSame(result, CustomClockCompiler.compile(item))
            }
        }
    }
}
