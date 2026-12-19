package com.hyperlyric.status.customclock.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.hyperlyric.status.customclock.model.ClockAnchor
import com.hyperlyric.status.customclock.model.ClockBox
import com.hyperlyric.status.customclock.model.ClockNode
import com.hyperlyric.status.customclock.model.ClockNodeType
import com.hyperlyric.status.customclock.model.ClockReadings
import com.hyperlyric.status.customclock.renderer.clockSlotBounds
import com.hyperlyric.status.customclock.renderer.computeAutoClockWidthPx
import com.hyperlyric.status.customclock.renderer.resolveClockOriginX
import org.junit.Assert.*
import org.junit.Test

class ClockStageTest {
    private val size = IntSize(400, 240)
    private val time = ClockNode("time", ClockNodeType.TIME, x = 240f, y = 18f)
    private val date = ClockNode("date", ClockNodeType.DATE, oxDp = 15f, oyDp = 9f)
    private val boxes = listOf(ClockBox("time", 0f, -4f, 10f, 4f), ClockBox("date", 15f, 6f, 25f, 12f))
    private val stage = ClockStage(boxes, width = 90f, origin = -15f, zoom = 2f, unit = 3f)
    private val center = Offset(200f, 120f)

    @Test fun touchPicksActualLayerAndUsesDensityScaleAndZoomWithoutMovingBlueprintCard() {
        assertEquals("date", stage.hit(Offset(290f, 174f), size, "time"))
        val start = stage.startDrag(center, size, "date", listOf(time, date), false, 2f, 11, ClockReadings.EMPTY)!!
        val first = start.move(Offset(1f, 1f))
        val moved = first.move(Offset(20f, -13f)).movedNode()
        assertEquals(time.positioned(3.5f, -2f), moved)
        assertEquals(time.x, moved.x, 0f)
        assertEquals(time.y, moved.y, 0f)
    }

    @Test fun selectedLayerWinsAnOverlapAndUnconnectedSourcesCannotBeDragged() {
        val stacked = stage.copy(boxes = boxes + boxes.first().copy(id = "other"))
        assertEquals("other", stacked.hit(center, size, null))
        assertEquals("time", stacked.hit(center, size, "time"))
        assertNull(stage.startDrag(Offset.Zero, size, "unwired",
            listOf(time.copy(id = "unwired")), true, 2f, 0, ClockReadings.EMPTY))
    }

    @Test fun dragSnapsToDateAndClampsAtTheSameLimitsAsSavedCoordinates() {
        val start = stage.startDrag(center, size, null, listOf(time, date), true, 2f, 11, ClockReadings.EMPTY)!!
        val result = start.move(Offset(88f, 53f))
        assertEquals(15f, result.movedNode().oxDp, 0.01f)
        assertEquals(9f, result.movedNode().oyDp, 0.01f)
        assertNotNull(result.snap.guideX)
        assertNotNull(result.snap.guideY)
        val far = result.move(Offset(900f, -900f)).movedNode()
        assertEquals(120f, far.oxDp, 0f)
        assertEquals(-20f, far.oyDp, 0f)
    }

    @Test fun singleLayerMovementSurvivesAutoWidthWithPillPaddingAndAnOldOffset() {
        val old = time.copy(oxDp = 12f)
        assertNull(old.positioned(12f, 3f).restXDp)
        val moved = old.positioned(16f, 0f)
        val dx = (moved.oxDp - moved.restXDp!!) * 3f
        val slot = clockSlotBounds(45f, 111f, dx, ClockAnchor.LEFT)
        val w = computeAutoClockWidthPx(slot.start, slot.endInclusive, 2f)
        val origin = resolveClockOriginX(0f, w.toFloat(), ClockAnchor.LEFT, true, slot.start, slot.endInclusive, 2f)
        assertEquals(82, w)
        assertEquals(2f + dx, origin + 45f, 0.001f)
        assertEquals(45f..111f, clockSlotBounds(45f, 111f, -dx, ClockAnchor.LEFT))
        assertEquals(45f..123f, clockSlotBounds(45f, 111f, -dx, ClockAnchor.RIGHT))
    }
}
