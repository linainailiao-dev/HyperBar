package com.hyperlyric.status.customclock.ui

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BlueprintLinkGeometryTest {

    @Test
    fun cubicEndpointsAndMidpointStayBounded() {
        val start = Offset(100f, 50f)
        val end = Offset(300f, 150f)
        val ctrl = blueprintCurveControls(start, end)
        assertEquals(start, evalBlueprintCubic(start, ctrl.c1, ctrl.c2, end, 0f))
        assertEquals(end, evalBlueprintCubic(start, ctrl.c1, ctrl.c2, end, 1f))
        val mid = blueprintWireMidpoint(start, end)
        assertEquals(200f, mid.x, 0.5f)
        assertEquals(100f, mid.y, 0.5f)
    }

    @Test
    fun hitTestReturnsSmallDistanceOnCurveAndLargeDistanceAway() {
        val start = Offset(0f, 0f)
        val end = Offset(200f, 0f)
        assertTrue(distanceToBlueprintWire(Offset(100f, 2f), start, end) < 4f)
        assertTrue(distanceToBlueprintWire(Offset(100f, 80f), start, end) > 60f)
    }
}
