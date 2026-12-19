package com.hyperlyric.status.customclock.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.hyperlyric.status.customclock.model.ClockNode
import com.hyperlyric.status.customclock.model.ClockNodeType
import com.hyperlyric.status.customclock.model.CustomClockCompiler
import com.hyperlyric.status.customclock.model.CustomClockGraph
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BlueprintNavigatorTest {
    private val empty = CustomClockGraph(emptyList(), emptyList())
    private val view = Rect(60f, 198f, 1020f, 1650f)
    private val area = Rect(24f, 24f, 420f, 246f)
    private val pan = Offset(2590f, -1132f)

    private fun checkPoint(expected: Offset, actual: Offset) {
        assertEquals(expected.x, actual.x, 0.01f)
        assertEquals(expected.y, actual.y, 0.01f)
    }

    @Test fun tapCentersTheWorldPointAtEveryZoomWithAsymmetricInsets() {
        val graph = empty.copy(nodes = listOf(ClockNode("a", ClockNodeType.TIME, x = -330f, y = -65f)))
        for (zoom in listOf(0.22f, 1f, 2.6f)) {
            val map = navigatorProjection(graph, emptyMap(), view, pan, zoom, 3f, area)!!
            val world = Offset(-330f, -65f) * 3f
            val targetPan = map.panTo(map.project(world))
            checkPoint(view.center, targetPan + world * zoom)
            checkPoint(pan, map.panTo(map.frame().center))
            checkPoint(map.project(world), map.frame(targetPan).center)
        }
    }

    @Test fun dragKeepsGrabOffsetAndUsesTotalMotionEvenBeyondInitialBounds() {
        val map = navigatorProjection(empty, emptyMap(), view, pan, 2.6f, 3f, area)!!
        val grab = map.frame().topLeft + Offset(6f, 10f)
        val delta = Offset(-100f, 230f)
        checkPoint(pan, map.panBy(Offset.Zero))
        checkPoint(grab + delta, map.frame(map.panBy(delta)).topLeft + Offset(6f, 10f))
        checkPoint(map.frame().center - delta, map.frame(map.panBy(-delta)).center)
    }

    @Test fun cameraEntirelyLeftOfGraphKeepsBothHorizontalExtremesOnTheMap() {
        val node = ClockNode("a", ClockNodeType.TIME, x = 300f, y = 100f)
        val graph = empty.copy(nodes = listOf(node))
        val map = navigatorProjection(graph, emptyMap(), view, Offset(8000f, 0f), 1f, 3f, area)!!
        assertEquals(area.left, map.frame().left, 0.01f)
        val right = (node.x + BLUEPRINT_NODE_WIDTH_DP) * 3f
        assertEquals(area.right, map.project(Offset(right, 300f)).x, 0.01f)
    }

    @Test fun lostCameraAndDistantCardsFitEvenWithNegativeCoordinates() {
        val graph = empty.copy(nodes = listOf(
            ClockNode("upper", ClockNodeType.COLOR, x = -600f, y = -1200f),
            ClockNode("lower", ClockNodeType.TIME, x = 280f, y = 750f)
        ))
        val map = navigatorProjection(graph, mapOf("lower" to 530f), view, pan, 2f, 3f, area)!!
        val padded = area.inflate(0.01f)
        assertTrue(padded.contains(map.frame().topLeft))
        assertTrue(padded.contains(map.frame().bottomRight))
        assertEquals(area.top, map.project(Offset(-600f, -1200f) * 3f).y, 0.01f)
        assertEquals(area.bottom, map.project(Offset(280f, 1280f) * 3f).y, 0.01f)
    }

    @Test fun missingHeightUsesEstimateAndEmptyGraphStillShowsCamera() {
        val node = ClockNode("time", ClockNodeType.TIME, x = 0f, y = 80f)
        val viewport = Rect(0f, 0f, 20f, 100f)
        val map = navigatorProjection(empty.copy(nodes = listOf(node)), emptyMap(), viewport,
            Offset.Zero, 1f, 2f, area)!!
        val bottom = (80f + CustomClockCompiler.estimatedHeightDp(node)) * 2f
        assertEquals(area.bottom, map.project(Offset(0f, bottom)).y, 0.01f)
        val frame = navigatorProjection(empty, emptyMap(), view, pan, 1f, 3f, area)!!.frame()
        checkPoint(area.center, frame.center)
        assertEquals(area.height, frame.height, 0.01f)
        assertEquals(view.width / view.height, frame.width / frame.height, 0.001f)
    }

    @Test fun invalidLayoutAndZeroZoomDisableProjection() {
        assertNull(navigatorProjection(empty, emptyMap(), Rect.Zero, pan, 1f, 3f, area))
        assertNull(navigatorProjection(empty, emptyMap(), view, pan, 1f, 3f, Rect.Zero))
        assertNull(navigatorProjection(empty, emptyMap(), view, pan, 0f, 3f, area))
        assertNull(navigatorProjection(empty, emptyMap(), view, pan, Float.NaN, 3f, area))
        assertNull(navigatorProjection(empty, emptyMap(), view, pan, 1f, 0f, area))
    }
}
