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
}
