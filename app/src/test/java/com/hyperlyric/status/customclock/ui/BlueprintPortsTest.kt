package com.hyperlyric.status.customclock.ui

import androidx.compose.ui.geometry.Offset
import com.hyperlyric.status.customclock.model.ClockEdge
import com.hyperlyric.status.customclock.model.ClockNode
import com.hyperlyric.status.customclock.model.ClockNodeType
import com.hyperlyric.status.customclock.model.CustomClockCompiler
import com.hyperlyric.status.customclock.model.CustomClockConfig
import com.hyperlyric.status.customclock.model.CustomClockGraph
import com.hyperlyric.status.customclock.model.CustomClockPresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BlueprintPortsTest {
    private val effect = ClockNode("pill", ClockNodeType.PILL, x = -115f, y = -82f)
    private val graph = CustomClockGraph(
        nodes = listOf(
            effect,
            ClockNode("source", ClockNodeType.COUNTDOWN, x = -350f, y = -82f),
            ClockNode("color", ClockNodeType.COLOR, x = -350f, y = 100f),
            ClockNode("charge", ClockNodeType.CHARGE_COLOR, x = 190f, y = 120f)
        ),
        edges = emptyList()
    )
    private val ports = blueprintPorts(graph)
    private fun locate(id: String, name: String) = ports.single { it.port.nodeId == id && it.port.portId == name }

    @Test fun retainedConnectorAcceptsNewCountdownAlongsideExistingOutputLayers() {
        var current = CustomClockConfig(graph = CustomClockPresets.defaultGraph())
        val before = current.graph
        // The canvas holds the callback before the user adds and moves the new node.
        val connect = blueprintConnector({ edit -> current = edit(current) }) { error(it) }
        val node = ClockNode("countdown_1", ClockNodeType.COUNTDOWN, x = 475f, y = -160f, oxDp = 56f)
        current = current.copy(graph = before.copy(nodes = before.nodes + node))
        val livePorts = blueprintPorts(current.graph)
        val start = livePorts.single { it.port.nodeId == node.id && it.port.isOut }
        val target = livePorts.single { it.port.nodeId == "out" && it.port.portId == "layers" }
        val snap = requireNotNull(hitBlueprintPort(livePorts, target.worldDp, 0.5f, start.port))
        val edge = requireNotNull(start.port.edgeTo(snap.port))
        assertNull(CustomClockCompiler.connect(before, edge.fromId, edge.fromPort, edge.toId, edge.toPort))
        connect(edge)
        assertEquals(before.edges + edge, current.graph.edges)
        assertEquals(listOf("s_time", "s_date", "s_week", node.id),
            CustomClockCompiler.compile(current.graph).layers.map { it.nodeId })
        val connected = current
        connect(requireNotNull(target.port.edgeTo(start.port)))
        assertSame(connected, current)
        current = current.copy(graph = current.graph.copy(edges = current.graph.edges - edge))
        connect(requireNotNull(target.port.edgeTo(start.port)))
        assertEquals(connected, current)
    }

    @Test fun retainedConnectorUsesCurrentPresetAndRejectsRemovedEndpoints() {
        var current = CustomClockConfig(graph = CustomClockPresets.defaultGraph())
        val errors = mutableListOf<String>()
        val connect = blueprintConnector({ edit -> current = edit(current) }) { errors.add(it) }
        current = current.copy(graph = graph)
        val edge = ClockEdge("source", "layer", "pill", "in")
        connect(edge)
        assertEquals(listOf(edge), current.graph.edges)
        assertEquals(emptyList<String>(), errors)
        current = current.copy(graph = graph.copy(nodes = graph.nodes.filterNot { it.id == "source" }))
        val afterDeletion = current
        connect(edge)
        assertSame(afterDeletion, current)
        assertTrue(errors.single().contains("节点"))
    }

    @Test fun invalidTypesAndCyclesDoNotReplaceValidWires() {
        val second = effect.copy(id = "second")
        val existing = ClockEdge("pill", "out", "second", "in")
        var current = CustomClockConfig(graph = graph.copy(nodes = graph.nodes + second, edges = listOf(existing)))
        val before = current
        val errors = mutableListOf<String>()
        val connect = blueprintConnector({ edit -> current = edit(current) }) { errors.add(it) }
        connect(ClockEdge("color", "color", "pill", "in"))
        connect(ClockEdge("second", "out", "pill", "in"))
        assertSame(before, current)
        assertEquals(2, errors.size)
        assertTrue(errors.first().contains("同色"))
        assertTrue(errors.last().contains("循环"))
    }

    @Test fun viewportHitFollowsPanDensityAndZoomIncludingNegativeCoordinates() {
        for (zoom in listOf(0.22f, 0.28f, 0.57f, 1f, 2.6f)) {
            val pan = Offset(547f, 363f)
            val density = 2.625f
            for (p in ports) {
                val point = pan + p.worldDp * zoom * density
                val world = toBlueprintDp(point, pan, zoom, density)
                assertEquals(p, hitBlueprintPort(ports, world, zoom))
            }
        }
    }

    @Test fun neighboringTouchRegionsChooseNearestEvenWithSamePortColor() {
        val normal = locate("charge", "normal")
        val charging = locate("charge", "charging")
        val color = locate("color", "color")
        val mid = (normal.worldDp + charging.worldDp) * 0.5f
        for (order in listOf(ports, ports.reversed())) {
            assertEquals(normal, hitBlueprintPort(order, mid - Offset(0f, 1f), 0.3f, color.port))
            assertEquals(charging, hitBlueprintPort(order, mid + Offset(0f, 1f), 0.3f, color.port))
            assertEquals(normal, hitBlueprintPort(order, mid - Offset(0f, 3f), 1f))
        }
    }

    @Test fun portsConnectBothDirectionsWithoutAccidentallySnappingToWrongRow() {
        val layer = locate("source", "layer")
        val input = locate("pill", "in")
        val bg = locate("pill", "bg")
        val expected = ClockEdge("source", "layer", "pill", "in")
        assertEquals(expected, input.port.edgeTo(layer.port))
        assertEquals(expected, layer.port.edgeTo(input.port))
        assertEquals(input, hitBlueprintPort(ports, input.worldDp, 0.5f, layer.port))
        assertEquals(layer, hitBlueprintPort(ports, layer.worldDp, 0.5f, input.port))
        assertNull(hitBlueprintPort(ports, bg.worldDp, 0.5f, layer.port))
        assertNull(bg.port.edgeTo(layer.port))
        assertNull(locate("pill", "out").port.edgeTo(input.port))
        assertNull(layer.port.edgeTo(locate("pill", "out").port))
    }

    @Test fun headerAndBlankSpaceStayAvailableForDraggingAndPinching() {
        assertNull(hitBlueprintPort(ports, Offset(effect.x + 170f, effect.y + 14f), 0.22f))
        assertNull(hitBlueprintPort(ports, Offset(effect.x + 89f, effect.y + 46f), 0.22f))
        assertNull(hitBlueprintPort(ports, Offset(900f, 900f), 1f))
    }

    @Test fun selectedOverlappingCardWinsTies() {
        val overlap = graph.copy(nodes = graph.nodes + effect.copy(id = "other"))
        val hit = hitBlueprintPort(blueprintPorts(overlap), locate("pill", "in").worldDp, 1f, selectedNodeId = "pill")
        assertEquals("pill", hit?.port?.nodeId)
    }
}
