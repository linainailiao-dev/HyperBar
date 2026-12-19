package com.hyperlyric.status.customclock.hook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShadeClockHandoffTest {
    private fun progress(y: Float, size: Float) =
        ShadeClockHandoff.progress(y, 38f, 40, size, 20f)

    @Test fun parkedHeaderKeepsBlueprintForBothRecordedDelays() {
        for (frames in listOf(4, 9)) {
            assertEquals(0f, progress(110f, 60f), 0f)
            assertTrue(progress(64f, 35f) in .01f..0.5f)
            assertTrue(progress(43f, 22f) > .95f)
            repeat(frames) {
                assertEquals(1f, progress(38f, 20f), 0f)
            }
        }
    }

    @Test fun slowDragAndReverseAreContinuousThroughTheOldSwitchPoint() {
        val path = (0..50).map { step -> progress(88f - step, 40f - step * .4f) }
        assertEquals(0f, path.first(), 0f)
        assertEquals(1f, path.last(), 0f)
        assertTrue(path.zipWithNext().all { (a, b) -> b - a in 0f..0.04f })
        for (step in 50 downTo 0) {
            assertEquals(path[step], progress(88f - step, 40f - step * .4f), 0f)
        }
    }

    @Test fun crossingTheSlotDoesNotFlashOrKeepTheLargeClockCustom() {
        for (dy in -3..3) assertEquals(1f, progress(38f + dy, 20.5f), 0f)
        assertEquals(0f, progress(38f, 48f), 0f)
        assertEquals(0f, progress(100f, 20f), 0f)
    }

    @Test fun timeMovesUpWithTheSecondLineInsteadOfJumpingAfterLanding() {
        val ys = listOf(83f, 66f, 55f, 47f, 43f, 40f, 38f)
        val sizes = listOf(42f, 34f, 28f, 24f, 22f, 21f, 20f)
        val centers = ys.zip(sizes) { y, size ->
            ShadeClockHandoff.mix(y, 31f, progress(y, size))
        }
        assertEquals(83f, centers.first(), 0f)
        assertTrue(centers.zipWithNext().all { (a, b) -> b <= a })
        assertTrue(centers[3] < 38f)
        assertEquals(31f, centers[5], 0f)
        assertEquals(31f, centers.last(), 0f)
    }

    @Test fun invalidOrUnmeasuredViewsStayNative() {
        assertEquals(0f, progress(Float.NaN, 20f), 0f)
        assertEquals(0f, progress(38f, 0f), 0f)
        assertEquals(0f, progress(38f, Float.POSITIVE_INFINITY), 0f)
        assertEquals(0f, ShadeClockHandoff.progress(38f, 38f, 0, 20f, 20f), 0f)
    }

    @Test fun coordinatesScaleWithDensityAndStatusBarPosition() {
        assertEquals(progress(54f, 28f), ShadeClockHandoff.progress(132f, 100f, 80, 56f, 40f), 0f)
        assertEquals(progress(38f, 20f), ShadeClockHandoff.progress(100f, 100f, 80, 40f, 40f), 0f)
    }
}
