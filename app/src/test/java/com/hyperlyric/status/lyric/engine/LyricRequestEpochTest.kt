package com.hyperlyric.status.lyric.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricRequestEpochTest {
    @Test
    fun newerLookupInvalidatesOlderCompletion() {
        val epochs = LyricRequestEpoch()
        val oldRequest = epochs.begin()
        val newRequest = epochs.begin()

        assertFalse(epochs.isCurrent(oldRequest))
        assertTrue(epochs.isCurrent(newRequest))
    }

    @Test
    fun sessionInvalidationRejectsOutstandingCompletion() {
        val epochs = LyricRequestEpoch()
        val request = epochs.begin()

        epochs.invalidate()

        assertFalse(epochs.isCurrent(request))
    }

    @Test
    fun staleCompletionCannotFinishANewerRequestAndDuplicateResultsAreIgnored() {
        val epochs = LyricRequestEpoch()
        val stale = epochs.begin()
        val current = epochs.begin()
        epochs.finish(stale)
        assertTrue(epochs.isCurrent(current))
        epochs.finish(current)
        assertFalse(epochs.isCurrent(current))
    }
}
