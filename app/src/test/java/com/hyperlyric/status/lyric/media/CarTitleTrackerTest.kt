package com.hyperlyric.status.lyric.media

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarTitleTrackerTest {
    @Test fun earlyCarLinesAreNotTrackChanges() {
        val tracker = CarTitleTracker()
        assertFalse(tracker.observe(true, false, true, "", null, 23L))
        for (position in listOf(1058L, 2301L, 3041L)) {
            assertTrue(tracker.observe(true, true, true, "", null, position))
        }
        assertFalse(tracker.observe(true, true, true, "", null, 20L))
    }

    @Test fun changedMediaOrQueueItemWinsOverIdenticalSongFields() {
        val tracker = CarTitleTracker()
        tracker.observe(true, false, true, "a", 1L, 0L)
        assertFalse(tracker.observe(true, true, true, "b", 1L, 100L))
        assertFalse(tracker.observe(true, true, true, "b", 2L, 200L))
        assertTrue(tracker.observe(true, true, true, "b", 2L, 250L))
        assertFalse(tracker.observe(true, false, true, "b", 2L, 300L))
    }

    @Test fun standardTitleRefreshesMediaAndQueueIdentityBeforeNextCarLine() {
        for ((id, queue) in listOf("b" to 1L, "a" to 2L, "b" to 2L, "b" to null)) {
            val tracker = CarTitleTracker()
            assertFalse(tracker.observe(true, false, true, "a", 1L, 5_000L))
            assertFalse(tracker.observe(false, true, true, id, queue, 6_000L))
            assertTrue(tracker.observe(true, true, true, id, queue ?: 2L, 7_000L))
            assertFalse(tracker.observe(true, true, true, id, queue, 50L)) // restart
            assertFalse(tracker.observe(true, true, true, "next", queue, 1_500L))
        }
    }

    @Test fun missingQueueIdDoesNotHideARealItemChange() {
        val tracker = CarTitleTracker()
        tracker.observe(true, false, true, "a", 1L, 5_000L)
        tracker.observe(false, true, true, "a", null, 6_000L)
        assertFalse(tracker.observe(true, true, true, "a", 2L, 7_000L))
        assertTrue(tracker.observe(true, true, true, "a", null, 8_000L))
    }
}
