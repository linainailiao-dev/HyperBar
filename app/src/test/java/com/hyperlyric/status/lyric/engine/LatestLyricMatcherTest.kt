package com.hyperlyric.status.lyric.engine

import com.hyperlyric.status.lyric.model.LyricLine
import com.hyperlyric.status.lyric.model.TimedLyricTrack
import com.hyperlyric.status.lyric.model.TrackMetadata
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LatestLyricMatcherTest {
    private class CacheFixture {
        private var requestId = 0
        var lookups = 0
            private set
        var answer: (TimedLyricTrack) -> TimedLyricTrack? = { it }
        private val matcher = LatestLyricMatcher { _ ->
            val source = "lookup-" + ++lookups
            object : LyricLookup {
                override fun cancel() = Unit
                override fun fetchBilingualLyric(metadata: TrackMetadata): TimedLyricTrack? = answer(
                    TimedLyricTrack(metadata.stableKey, metadata.title, metadata.artist, source,
                        listOf(LyricLine(0L, 1000L, "line")))
                )
            }
        }

        fun match(title: String, explicitRematch: Boolean = false): TimedLyricTrack? {
            val result = CompletableFuture<TimedLyricTrack?>()
            matcher.start((++requestId).toString(), TrackMetadata("player", title, "artist"),
                explicitRematch = explicitRematch) { track, complete ->
                if (complete) result.complete(track)
            }
            return result.get(2L, TimeUnit.SECONDS)
        }
    }

    @Test fun returningToStableKeySkipsEvenCreatingALookup() {
        val cache = CacheFixture()
        assertEquals("lookup-1", cache.match("Song A")?.source)
        assertEquals("lookup-2", cache.match("Song B")?.source)
        assertEquals("lookup-1", cache.match("  SONG a ")?.source)
        assertEquals(2, cache.lookups)
    }

    @Test fun explicitRematchBypassesCacheAndOnlySuccessOverwritesIt() {
        val cache = CacheFixture()
        assertEquals("lookup-1", cache.match("song")?.source)
        assertEquals("lookup-2", cache.match("song", explicitRematch = true)?.source)
        assertEquals("lookup-2", cache.match("song")?.source)
        cache.answer = { null }
        assertNull(cache.match("song", explicitRematch = true))
        assertEquals("lookup-2", cache.match("song")?.source)
        assertEquals(3, cache.lookups)
    }

    @Test fun failedEmptyAndMismatchedResponsesDoNotPopulateCache() {
        val cache = CacheFixture()
        cache.answer = { null }
        assertNull(cache.match("song"))
        cache.answer = { it.copy(lines = emptyList()) }
        cache.match("song")
        cache.answer = { it.copy(trackKey = "other") }
        cache.match("song")
        cache.answer = { it }
        assertEquals("lookup-4", cache.match("song")?.source)
        assertEquals("lookup-4", cache.match("song")?.source)
        assertEquals(4, cache.lookups)
    }

    @Test fun sixtyFirstSongEvictsLeastRecentlyUsedRatherThanFirstInserted() {
        val cache = CacheFixture()
        for (i in 1..60) assertEquals("lookup-" + i, cache.match("song-" + i)?.source)
        // Touch the oldest entry at full capacity: song-2 must now be the eviction victim.
        assertEquals("lookup-1", cache.match("song-1")?.source)
        assertEquals("lookup-61", cache.match("song-61")?.source)
        assertEquals("lookup-1", cache.match("song-1")?.source)
        assertEquals("lookup-62", cache.match("song-2")?.source)
        assertEquals(62, cache.lookups)
    }

    @Test fun newSongDeliversBeforeOldWorkerExitsAndStalePreviewIsIgnored() {
        val oldStarted = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val unblock = CountDownLatch(1)
        val oldFinished = CountDownLatch(1)
        val complete = CountDownLatch(1)
        val events = CopyOnWriteArrayList<String>()
        val matcher = LatestLyricMatcher { preview ->
            object : LyricLookup {
                override fun cancel() = cancelled.countDown()
                override fun fetchBilingualLyric(metadata: TrackMetadata): TimedLyricTrack {
                    val track = TimedLyricTrack(metadata.stableKey, metadata.title, "a", "LRC", emptyList())
                    if (metadata.title == "old") {
                        oldStarted.countDown()
                        unblock.await(5, TimeUnit.SECONDS)
                        preview(track)
                        oldFinished.countDown()
                    } else preview(track)
                    return track.copy(source = "KRC")
                }
            }
        }
        try {
            matcher.start("1", TrackMetadata("p", "old", "a")) { _, _ -> events.add("stale") }
            assertTrue(oldStarted.await(2, TimeUnit.SECONDS))
            matcher.start("2", TrackMetadata("p", "new", "a")) { result, done ->
                events.add(result!!.source)
                if (done) complete.countDown()
            }
            assertTrue(cancelled.await(2, TimeUnit.SECONDS))
            assertTrue(complete.await(2, TimeUnit.SECONDS))
        } finally {
            unblock.countDown()
        }
        assertTrue(oldFinished.await(2, TimeUnit.SECONDS))
        assertEquals(listOf("LRC", "KRC"), events.toList())
    }
}
