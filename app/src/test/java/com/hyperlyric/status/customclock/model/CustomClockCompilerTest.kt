package com.hyperlyric.status.customclock.model

import com.hyperlyric.status.common.config.AppConfig
import com.hyperlyric.status.common.systemui.coordinator.SystemUiBindings
import com.hyperlyric.status.customclock.renderer.computeAutoClockWidthPx
import com.hyperlyric.status.customclock.renderer.resolveClockOriginX
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomClockCompilerTest {

    @Test
    fun allPresetsHaveValidPortsAndCompileCleanly() {
        assertTrue(CustomClockPresets.all.size >= 5)
        for (preset in CustomClockPresets.all) {
            val g = preset.graph
            val byId = g.nodes.associateBy { it.id }
            assertEquals("Duplicate ID in ${preset.id}", g.nodes.size, byId.size)
            for (e in g.edges) {
                val fn = byId[e.fromId]
                val tn = byId[e.toId]
                assertNotNull("Missing source node in ${preset.id}: ${e.fromId}", fn)
                assertNotNull("Missing target node in ${preset.id}: ${e.toId}", tn)
                val out = fn!!.type.outputPort(e.fromPort)
                val inp = tn!!.type.inputPort(e.toPort)
                assertNotNull("Missing out port ${e.fromPort} in ${preset.id}", out)
                assertNotNull("Missing in port ${e.toPort} in ${preset.id}", inp)
                assertEquals("Port type mismatch in ${preset.id}", out!!.type, inp!!.type)
                assertFalse("Cycle in ${preset.id}", CustomClockCompiler.wouldCreateCycle(g.copy(edges = g.edges - e), e.fromId, e.toId))
            }
            val compiled = CustomClockCompiler.compile(g, charging = false)
            assertTrue("Preset ${preset.id} should produce layers", compiled.layers.isNotEmpty())
        }
    }

    @Test
    fun firstDualPresetResolvesSystemTintAndFirstCharColor() {
        val compiled = CustomClockCompiler.compile(CustomClockPresets.byId("first-dual").graph)
        val timeLayer = compiled.layers.first { it.type == ClockNodeType.TIME }
        assertEquals(ResolvedColor.SystemTint, timeLayer.baseColor)
        assertNotNull(timeLayer.firstChar)
        assertEquals(1, timeLayer.firstChar!!.count)
        assertEquals(ResolvedColor.Solid(0xFFFF5B6E.toInt()), timeLayer.firstChar!!.color)
        assertFalse(compiled.hasSeconds)
    }

    @Test
    fun chargePresetSwitchesColorsWhenChargingChanges() {
        val graph = CustomClockPresets.byId("charge-link").graph
        assertTrue(graph.usesCharging)
        val normal = CustomClockCompiler.compile(graph, charging = false)
        val charging = CustomClockCompiler.compile(graph, charging = true)

        val normFc = normal.layers.first { it.type == ClockNodeType.TIME }.firstChar!!.color
        val chgFc = charging.layers.first { it.type == ClockNodeType.TIME }.firstChar!!.color
        assertEquals(ResolvedColor.Solid(0xFF38BDF8.toInt()), normFc)
        assertEquals(ResolvedColor.Solid(0xFF34D399.toInt()), chgFc)
    }

    @Test
    fun gradSecondsPresetDetectsSecondsGradientAndLastTwoTint() {
        val compiled = CustomClockCompiler.compile(CustomClockPresets.byId("grad-seconds").graph)
        assertTrue(compiled.hasSeconds)
        val time = compiled.layers.first { it.type == ClockNodeType.TIME }
        assertTrue(time.baseColor is ResolvedColor.Gradient)
        assertEquals(CharTintTarget.LAST2, time.charTints.single().target)
    }

    @Test
    fun connectRejectsMismatchedTypesAndCyclesAndReplacesSingleInput() {
        val base = CustomClockPresets.byId("first-dual").graph
        // Color output cannot connect to layer input
        assertNull(CustomClockCompiler.connect(base, "c_red", "color", "out", "layers"))
        // Output cannot loop back into upstream node
        assertNull(CustomClockCompiler.connect(base, "m_fc", "out", "s_time", "color"))
        // Replacing single input color replaces old edge
        val replaced = CustomClockCompiler.connect(base, "c_red", "color", "s_week", "color")
        assertNotNull(replaced)
        val weekColorEdges = replaced!!.edges.filter { it.toId == "s_week" && it.toPort == "color" }
        assertEquals(1, weekColorEdges.size)
        assertEquals("c_red", weekColorEdges.single().fromId)
    }

    @Test
    fun autoLayoutPlacesOutputInRightmostColumn() {
        val arranged = CustomClockCompiler.autoLayout(CustomClockPresets.byId("charge-link").graph)
        val outX = arranged.outputNode()!!.x
        assertTrue(arranged.nodes.filter { it.type != ClockNodeType.OUTPUT }.all { it.x < outX })
    }

    @Test
    fun customClockTakesOverClockSecondsBindingWhenEnabled() {
        val cfg = AppConfig(showClockSeconds = true, customClock = CustomClockConfig(enabled = true))
        val plan = SystemUiBindings.from(cfg)
        assertTrue(plan.customClock)
        assertFalse(plan.clockSeconds)
        assertTrue(plan.hasAnyActive)

        val off = SystemUiBindings.from(cfg.copy(customClock = cfg.customClock.copy(enabled = false)))
        assertFalse(off.customClock)
        assertTrue(off.clockSeconds)
    }

    @Test
    fun legacyStylesRetainFirstRevisionPerIdAndRespectReadLimit() {
        val graph = CustomClockPresets.defaultGraph()
        val first = SavedClockStyle("saved_1", "夜间珊瑚", graph, 200L)
        val originals = List(CustomClockConfig.MAX_SAVED_STYLES + 5) { index ->
            SavedClockStyle("saved_$index", "样式$index", graph, index.toLong())
        }
        val legacy = CustomClockConfig(presetId = first.id, savedStyles = listOf(first) + originals)
        val parsed = CustomClockConfig.fromJsonObject(legacy.toJsonObject())
        assertEquals(first, parsed.savedStyles.first())
        assertEquals(first.id, parsed.presetId)
        assertEquals(1, parsed.savedStyles.count { it.id == first.id })
        assertEquals(CustomClockConfig.MAX_SAVED_STYLES, parsed.savedStyles.size)
    }

    @Test
    fun autoWidthMatchesExactContentBoundsAndHandlesNegativeOffsets() {
        // Content spans [10px, 110px] -> content width 100px, edgePad 2px -> 104px total
        val w = computeAutoClockWidthPx(contentMinX = 10f, contentMaxX = 110f, edgePadPx = 2f)
        assertEquals(104, w)

        // LEFT: originX puts contentMinX right at left + edgePad
        val leftOrigin = resolveClockOriginX(0f, w.toFloat(), ClockAnchor.LEFT, true, 10f, 110f, 2f)
        assertEquals(2f, leftOrigin + 10f, 0.01f)
        assertEquals(102f, leftOrigin + 110f, 0.01f)

        // Negative layer offset [-20px, 60px] -> width 84px, shifts right so nothing clips left of 0
        val negW = computeAutoClockWidthPx(contentMinX = -20f, contentMaxX = 60f, edgePadPx = 2f)
        assertEquals(84, negW)
        val negOrigin = resolveClockOriginX(0f, negW.toFloat(), ClockAnchor.LEFT, true, -20f, 60f, 2f)
        assertEquals(2f, negOrigin - 20f, 0.01f)
        assertEquals(82f, negOrigin + 60f, 0.01f)

        // RIGHT: contentMaxX flushes against width - edgePad
        val rightOrigin = resolveClockOriginX(0f, 120f, ClockAnchor.RIGHT, true, 10f, 110f, 2f)
        assertEquals(118f, rightOrigin + 110f, 0.01f)

        // Manual fixed width preserves anchor directly
        assertEquals(0f, resolveClockOriginX(0f, 150f, ClockAnchor.LEFT, false, 10f, 110f, 2f), 0.01f)
        assertEquals(75f, resolveClockOriginX(0f, 150f, ClockAnchor.CENTER, false, 10f, 110f, 2f), 0.01f)
        assertEquals(150f, resolveClockOriginX(0f, 150f, ClockAnchor.RIGHT, false, 10f, 110f, 2f), 0.01f)
    }

    @Test
    fun nodesPreserveNegativeCanvasCoordinatesAndAutoWidthDefaultsTrue() {
        val node = ClockNode(id = "n1", type = ClockNodeType.TIME, x = -240f, y = -120f).normalized()
        assertEquals(-240f, node.x, 0.01f)
        assertEquals(-120f, node.y, 0.01f)

        val compiled = CustomClockCompiler.compile(CustomClockPresets.byId("first-dual").graph)
        assertTrue(compiled.autoWidth)
    }
}
