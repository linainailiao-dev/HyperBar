package com.hyperlyric.status.xposed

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
    fun embeddedLyricsInvalidateNormalLookupButPreserveExplicitRematchUntilFinished() {
        val epochs = LyricRequestEpoch()
        val autoRequest = epochs.begin(explicitRematch = false)
        assertTrue(epochs.invalidateUnlessExplicitRematch())
        assertFalse(epochs.isCurrent(autoRequest))

        val rematchRequest = epochs.begin(explicitRematch = true)
        assertFalse(epochs.invalidateUnlessExplicitRematch())
        assertTrue(epochs.isCurrent(rematchRequest))

        epochs.finish(rematchRequest)
        assertTrue(epochs.invalidateUnlessExplicitRematch())
        assertFalse(epochs.isCurrent(rematchRequest))
    }
}
