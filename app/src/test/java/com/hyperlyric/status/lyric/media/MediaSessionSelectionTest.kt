package com.hyperlyric.status.lyric.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaSessionSelectionTest {
    @Test
    fun repeatedPlayingUpdatesKeepTheOriginalEdgeOrder() {
        val activity = MediaSessionActivity(initiallyPlaying = true, initialPlayingOrder = 1L)

        assertFalse(activity.observe(isPlaying = true, signalOrder = 2L))
        assertFalse(activity.observe(isPlaying = true, signalOrder = 3L))
        assertEquals(1L, activity.lastPlayingOrder)
    }

    @Test
    fun returningFromANonPlayingStateCreatesANewEdge() {
        val activity = MediaSessionActivity(initiallyPlaying = true, initialPlayingOrder = 1L)

        assertFalse(activity.observe(isPlaying = false, signalOrder = 2L))
        assertTrue(activity.observe(isPlaying = true, signalOrder = 3L))
        assertEquals(3L, activity.lastPlayingOrder)
    }

    @Test
    fun aNewPlaybackEdgeWinsAndOldPlayerHeartbeatsCannotTakeItBack() {
        val oldPlayer = MediaSessionActivity(initiallyPlaying = true, initialPlayingOrder = 1L)
        val newPlayer = MediaSessionActivity(initiallyPlaying = false)
        assertTrue(newPlayer.observe(isPlaying = true, signalOrder = 2L))
        val sessions = listOf(candidate("old", oldPlayer), candidate("new", newPlayer))

        assertEquals("new", MediaSessionSelection.choose(sessions, "old", preferToken = "new"))
        assertFalse(oldPlayer.observe(isPlaying = true, signalOrder = 3L))
        val updated = listOf(candidate("old", oldPlayer), candidate("new", newPlayer))
        assertEquals("new", MediaSessionSelection.choose(updated, "new"))
        // Metadata-only re-selection carries the same playback order.
        assertEquals("new", MediaSessionSelection.choose(updated, "new"))
    }

    @Test
    fun aTitleArrivingAfterPlaybackUsesTheSavedEdge() {
        val oldPlayer = MediaSessionActivity(initiallyPlaying = true, initialPlayingOrder = 1L)
        val newPlayer = MediaSessionActivity(initiallyPlaying = false)
        newPlayer.observe(isPlaying = true, signalOrder = 2L)
        val beforeTitle = listOf(
            candidate("old", oldPlayer),
            candidate("new", newPlayer, hasTitle = false)
        )
        assertEquals("old", MediaSessionSelection.choose(beforeTitle, "old", preferToken = "new"))

        val afterTitle = listOf(candidate("old", oldPlayer), candidate("new", newPlayer))
        assertEquals("new", MediaSessionSelection.choose(afterTitle, "old"))
    }

    @Test
    fun aLateTitleCannotOverrideAMoreRecentPlaybackEdge() {
        val waitingForTitle = MediaSessionActivity(initiallyPlaying = true, initialPlayingOrder = 2L)
        val latestPlayer = MediaSessionActivity(initiallyPlaying = true, initialPlayingOrder = 3L)
        val sessions = listOf(candidate("waiting", waitingForTitle), candidate("latest", latestPlayer))

        assertEquals("latest", MediaSessionSelection.choose(sessions, "latest"))
    }

    @Test
    fun aRefreshDetectsAMissedEdgeWithoutPromotingUnchangedPlayers() {
        val oldPlayer = MediaSessionActivity(initiallyPlaying = true, initialPlayingOrder = 1L)
        val newPlayer = MediaSessionActivity(initiallyPlaying = false)
        assertFalse(oldPlayer.observe(isPlaying = true, signalOrder = 4L))
        assertTrue(newPlayer.observe(isPlaying = true, signalOrder = 4L))
        assertFalse(oldPlayer.observe(isPlaying = true, signalOrder = 5L))
        assertFalse(newPlayer.observe(isPlaying = true, signalOrder = 5L))

        val sessions = listOf(candidate("old", oldPlayer), candidate("new", newPlayer))
        assertEquals("new", MediaSessionSelection.choose(sessions, "old"))
        assertEquals(4L, newPlayer.lastPlayingOrder)
    }

    @Test
    fun bufferingDoesNotCreateAPlaybackEdgeOrDisplaceATitledPlayingSession() {
        val playing = MediaSessionActivity(initiallyPlaying = true, initialPlayingOrder = 1L)
        val buffering = MediaSessionActivity(initiallyPlaying = false)
        assertFalse(buffering.observe(isPlaying = false, signalOrder = 2L))
        val sessions = listOf(
            candidate("playing", playing),
            candidate("buffering", buffering, isPlaying = false, isBuffering = true)
        )
        assertEquals("playing", MediaSessionSelection.choose(sessions, "playing"))

        assertTrue(buffering.observe(isPlaying = true, signalOrder = 3L))
        val resumed = listOf(candidate("playing", playing), candidate("buffering", buffering))
        assertEquals("buffering", MediaSessionSelection.choose(resumed, "playing", "buffering"))
    }

    @Test
    fun pausingTheCurrentPlayerSelectsAnotherPlayingSession() {
        val other = MediaSessionActivity(initiallyPlaying = true, initialPlayingOrder = 1L)
        val current = MediaSessionActivity(initiallyPlaying = true, initialPlayingOrder = 2L)
        current.observe(isPlaying = false, signalOrder = 3L)
        val sessions = listOf(
            candidate("other", other),
            candidate("current", current, isPlaying = false)
        )

        assertEquals("other", MediaSessionSelection.choose(sessions, "current"))
        assertEquals("other", MediaSessionSelection.choose(sessions.take(1), "current"))
    }

    @Test
    fun equalSnapshotOrdersKeepTheCurrentToken() {
        val first = MediaSessionActivity(initiallyPlaying = true, initialPlayingOrder = 1L)
        val second = MediaSessionActivity(initiallyPlaying = true, initialPlayingOrder = 1L)
        val sessions = listOf(candidate("first", first), candidate("second", second))

        assertEquals("second", MediaSessionSelection.choose(sessions, "second"))
        assertEquals("first", MediaSessionSelection.choose(sessions, null))
    }

    @Test
    fun identicalPackageNamesDoNotMergeDifferentTokens() {
        val sessions = listOf(
            candidate("music:session1", MediaSessionActivity(true, 1L)),
            candidate("music:session2", MediaSessionActivity(true, 2L))
        )

        assertEquals("music:session2", MediaSessionSelection.choose(sessions, "music:session1"))
    }

    @Test
    fun fallbackPrioritiesRemainStable() {
        val paused = candidate("paused", MediaSessionActivity(false), isPlaying = false)
        val untitled = candidate("untitled", MediaSessionActivity(true, 2L), hasTitle = false)
        val buffering = candidate(
            "buffering", MediaSessionActivity(false), isPlaying = false, isBuffering = true
        )

        assertEquals("buffering", MediaSessionSelection.choose(listOf(paused, buffering, untitled), "paused"))
        assertEquals("untitled", MediaSessionSelection.choose(listOf(paused, untitled), "paused"))
        assertEquals("paused", MediaSessionSelection.choose(listOf(paused), "paused"))
        assertNull(MediaSessionSelection.choose(emptyList<MediaSessionCandidate<String>>(), null))
    }

    private fun candidate(
        token: String,
        activity: MediaSessionActivity,
        isPlaying: Boolean = true,
        isBuffering: Boolean = false,
        hasTitle: Boolean = true
    ) = MediaSessionCandidate(token, isPlaying, isBuffering, hasTitle, activity.lastPlayingOrder)
}
