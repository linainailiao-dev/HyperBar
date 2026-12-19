package com.hyperlyric.status.customclock.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import com.hyperlyric.status.customclock.model.ClockNode
import com.hyperlyric.status.customclock.model.ClockNodeType
import com.hyperlyric.status.customclock.model.CustomClockCompiler
import com.hyperlyric.status.customclock.model.CustomClockGraph
import com.hyperlyric.status.customclock.model.CustomClockPresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BlueprintAdditionTest {
    private val empty = CustomClockGraph(emptyList(), emptyList())
    private val view = Rect(0f, 0f, 600f, 600f)
    private val type = ClockNodeType.TIME

    private fun bounds(node: ClockNode, height: Float = CustomClockCompiler.estimatedHeightDp(node)) =
        Rect(node.x, node.y, node.x + BLUEPRINT_NODE_WIDTH_DP, node.y + height)

    private fun visible(add: BlueprintAddition, viewport: Rect, density: Float) {
        val card = bounds(add.node)
        val tl = add.pan + card.topLeft * (add.scale * density)
        val br = add.pan + card.bottomRight * (add.scale * density)
        assertTrue("top-left $tl outside $viewport", tl.x >= viewport.left - 0.01f && tl.y >= viewport.top - 0.01f)
        assertTrue("bottom-right $br outside $viewport", br.x <= viewport.right + 0.01f && br.y <= viewport.bottom + 0.01f)
    }

    @Test fun freeCenterHonorsPanDensityScaleAndSafeInsets() {
        val viewport = blueprintViewport(IntSize(1080, 2140), 3f, true)
        val pan = Offset(1020f, -568f)
        val add = planBlueprintAddition(type, empty, emptyMap(), viewport, pan, 0.5f, 3f)!!
        assertEquals(viewport.center, bounds(add.node).center * 1.5f + pan)
        assertEquals(pan, add.pan)
        assertTrue(add.node.x < 0f)
        assertEquals(0f, add.node.oxDp, 0f)
        assertEquals(0f, add.node.oyDp, 0f)
    }

    @Test fun nearestFreeSlotUsesMeasuredHeightAndPreservesCamera() {
        val existing = ClockNode("time_1", type, x = 211f, y = 100f)
        val add = planBlueprintAddition(ClockNodeType.DATE, empty.copy(nodes = listOf(existing)),
            mapOf(existing.id to 250f), view, Offset.Zero, 1f, 1f)!!
        assertEquals(366f, add.node.y, 0.001f)
        assertEquals(211f, add.node.x, 0.001f)
        assertEquals(Offset.Zero, add.pan)
        assertEquals(7f, add.node.oyDp, 0f)
    }

    @Test fun packedCanvasPansToRevealNewCardInsteadOfMovingOldOnes() {
        val viewport = blueprintViewport(IntSize(320, 374), 1f, false)
        val previous = ClockNode("time_1", type, x = 71f, y = 84f)
        val graph = empty.copy(nodes = listOf(previous))
        val add = planBlueprintAddition(type, graph, emptyMap(), viewport, Offset.Zero, 1f, 1f)!!
        assertEquals("time_2", add.node.id)
        assertFalse(bounds(previous).overlaps(bounds(add.node)))
        assertTrue(add.pan != Offset.Zero)
        assertEquals(1f, add.scale, 0f)
        visible(add, viewport, 1f)
    }

    @Test fun veryHighZoomIsReducedOnlyEnoughToFitTheCard() {
        val viewport = blueprintViewport(IntSize(960, 1122), 3f, false)
        val add = planBlueprintAddition(type, empty, emptyMap(), viewport, Offset(310f, -420f), 2.6f, 3f)!!
        assertEquals(viewport.width / (BLUEPRINT_NODE_WIDTH_DP * 3f), add.scale, 0.001f)
        visible(add, viewport, 3f)
    }

    @Test fun repeatAllCardsWithoutDuplicatesOverlapsOrChangingConnectedLayers() {
        val original = CustomClockPresets.defaultGraph()
        val types = ClockCardTab.entries.flatMap { tab -> clockCards(tab, "").flatMap { it.types } }
        for (fullscreen in listOf(false, true)) {
            val viewport = blueprintViewport(IntSize(960, if (fullscreen) 1900 else 1122), 3f, fullscreen)
            var graph = original
            var pan = Offset(350f, -98f)
            var scale = 0.6f
            repeat(2) {
                for (card in types) {
                    val add = planBlueprintAddition(card, graph, emptyMap(), viewport, pan, scale, 3f)!!
                    visible(add, viewport, 3f)
                    assertTrue(graph.nodes.none { it.id == add.node.id || bounds(it).overlaps(bounds(add.node)) })
                    graph = graph.copy(nodes = graph.nodes + add.node)
                    pan = add.pan
                    scale = add.scale
                }
            }
            assertEquals(original.nodes, graph.nodes.take(original.nodes.size))
            assertEquals(CustomClockCompiler.compile(original), CustomClockCompiler.compile(graph))
            assertNull(planBlueprintAddition(ClockNodeType.OUTPUT, graph, emptyMap(), viewport, pan, scale, 3f))
        }
    }
}
