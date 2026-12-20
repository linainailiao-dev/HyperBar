package com.hyperlyric.status.lyric.engine

import com.hyperlyric.status.lyric.model.LyricLine
import com.hyperlyric.status.lyric.model.TimedLyricTrack
import com.hyperlyric.status.lyric.model.TrackMetadata
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LatestLyricMatcherTest {
    private class Fixture {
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

        fun match(title: String): TimedLyricTrack? {
            val result = CompletableFuture<TimedLyricTrack?>()
            matcher.start((++requestId).toString(), TrackMetadata("player", title, "artist")) { track, complete ->
                if (complete) result.complete(track)
            }
            return result.get(2L, TimeUnit.SECONDS)
        }
    }

    @Test fun returningToStableKeyAlwaysStartsAFreshLookup() {
        val requests = Fixture()
        for ((i, title) in listOf("Song A", "Song B", "  SONG a ", "Song A", "Song B", "Song A").withIndex()) {
            assertEquals("lookup-" + (i + 1), requests.match(title)?.source)
        }
        assertEquals(6, requests.lookups)
    }

    @Test fun failedLookupCannotReturnAPreviousHit() {
        val requests = Fixture()
        assertEquals("lookup-1", requests.match("song")?.source)
        requests.answer = { null }
        assertNull(requests.match("song"))
        requests.answer = { it }
        assertEquals("lookup-3", requests.match("song")?.source)
    }

    @Test fun failedEmptyAndMismatchedResponsesDoNotPopulateCache() {
        val requests = Fixture()
        requests.answer = { null }
        assertNull(requests.match("song"))
        requests.answer = { it.copy(lines = emptyList()) }
        requests.match("song")
        requests.answer = { it.copy(trackKey = "other") }
        requests.match("song")
        requests.answer = { it }
        assertEquals("lookup-4", requests.match("song")?.source)
        assertEquals("lookup-5", requests.match("song")?.source)
        assertEquals(5, requests.lookups)
    }

    @Test fun cancellationOfAnOldRequestDoesNotCancelTheNewerOne() {
        val started = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val complete = CompletableFuture<String>()
        val matcher = LatestLyricMatcher {
            object : LyricLookup {
                override fun cancel() { complete.complete("cancelled") }
                override fun fetchBilingualLyric(metadata: TrackMetadata): TimedLyricTrack? {
                    started.countDown()
                    finish.await(2, TimeUnit.SECONDS)
                    return null
                }
            }
        }
        matcher.start("current", TrackMetadata("p", "song", "a")) { _, _ -> complete.complete("done") }
        assertTrue(started.await(2, TimeUnit.SECONDS))
        matcher.cancel("previous")
        finish.countDown()
        assertEquals("done", complete.get(2, TimeUnit.SECONDS))
    }

    @Test fun delayedStartCannotDisplaceANewerSongOrRestartACancelledRequest() {
        val finish = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val complete = CompletableFuture<String>()
        val matcher = LatestLyricMatcher {
            object : LyricLookup {
                override fun cancel() = cancelled.countDown()
                override fun fetchBilingualLyric(metadata: TrackMetadata): TimedLyricTrack? {
                    finish.await(2, TimeUnit.SECONDS)
                    return null
                }
            }
        }
        val song = TrackMetadata("player", "Song", "Artist")
        assertTrue(matcher.start("new", song, 2L) { _, _ -> complete.complete("new") })
        assertFalse(matcher.start("old", song.copy(title = "Old"), 1L) { _, _ -> complete.complete("old") })
        matcher.cancel("old", 1L)
        assertEquals(1L, cancelled.count)
        finish.countDown()
        assertEquals("new", complete.get(2, TimeUnit.SECONDS))
        matcher.cancel("next", 3L)
        assertFalse(matcher.start("next", song, 3L) { _, _ -> error("cancelled") })
        assertTrue(matcher.start("retry", song, 4L) { _, _ -> })
    }

    @Test fun pendingNetworkCancellationDoesNotBlockTheNextProviderRequest() {
        val oldStarted = CountDownLatch(1)
        val cancelling = CountDownLatch(1)
        val release = CountDownLatch(1)
        val result = CompletableFuture<String>()
        val matcher = LatestLyricMatcher {
            object : LyricLookup {
                override fun cancel() {
                    cancelling.countDown()
                    release.await(6, TimeUnit.SECONDS)
                }
                override fun fetchBilingualLyric(metadata: TrackMetadata): TimedLyricTrack? {
                    if (metadata.title == "Old") {
                        oldStarted.countDown()
                        release.await(6, TimeUnit.SECONDS)
                    }
                    return null
                }
            }
        }
        val old = TrackMetadata("player", "Old", "Artist")
        matcher.start("old", old, 1L) { _, _ -> result.complete("old") }
        assertTrue(oldStarted.await(2, TimeUnit.SECONDS))
        val cancel = CompletableFuture.runAsync { matcher.cancel("old", 1L) }
        try {
            assertTrue(cancelling.await(2, TimeUnit.SECONDS))
            val started = CompletableFuture.supplyAsync {
                matcher.start("new", old.copy(title = "New"), 2L) { _, _ -> result.complete("new") }
            }
            assertTrue(started.get(2, TimeUnit.SECONDS))
            assertEquals("new", result.get(2, TimeUnit.SECONDS))
        } finally {
            release.countDown()
            cancel.get(2, TimeUnit.SECONDS)
        }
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
