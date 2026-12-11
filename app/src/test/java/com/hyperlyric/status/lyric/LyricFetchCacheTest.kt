package com.hyperlyric.status.lyric

import com.hyperlyric.status.model.LyricLine
import com.hyperlyric.status.model.TimedLyricTrack
import com.hyperlyric.status.model.TrackMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class LyricFetchCacheTest {

    private class MapStorage : TimedTrackStorage {
        private val map = LinkedHashMap<String, TimedLyricTrack>()
        override fun get(key: String): TimedLyricTrack? = map[key]
        override fun put(track: TimedLyricTrack) {
            map[track.trackKey] = track
        }
        override fun remove(key: String) {
            map.remove(key)
        }
        override fun clear() {
            map.clear()
        }
    }

    @Test
    fun staleInitialLookupFinishingAfterForcedRematchCannotOverwriteCache() {
        val meta = TrackMetadata("pkg.music", "Song A", "Artist", durationMs = 200_000L)
        val staleTrack = track(meta.stableKey, "stale-old")
        val freshTrack = track(meta.stableKey, "rematched-new")

        val memory = MapStorage()
        val disk = MapStorage()
        val oldStarted = CountDownLatch(1)
        val allowOldFinish = CountDownLatch(1)
        val callNum = AtomicInteger(0)

        val cache = LyricFetchCache(
            memoryCache = memory,
            diskCache = disk,
            fetcher = {
                if (callNum.incrementAndGet() == 1) {
                    oldStarted.countDown()
                    allowOldFinish.await(5, TimeUnit.SECONDS)
                    staleTrack
                } else {
                    freshTrack
                }
            }
        )

        val pool = Executors.newFixedThreadPool(2)
        try {
            val oldFuture = pool.submit<TimedLyricTrack?> {
                cache.getOrFetch(meta, forceRefresh = false)
            }
            oldStarted.await(5, TimeUnit.SECONDS)

            val forcedResult = cache.getOrFetch(meta, forceRefresh = true)
            assertSame(freshTrack, forcedResult)

            allowOldFinish.countDown()
            val oldResult = oldFuture.get(5, TimeUnit.SECONDS)
            assertSame(freshTrack, oldResult)

            // Returning to Track A (A -> B -> A) must read the rematched track, never staleTrack.
            assertSame(freshTrack, cache.getOrFetch(meta, forceRefresh = false))
            memory.clear()
            assertSame(freshTrack, cache.getOrFetch(meta, forceRefresh = false))
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun staleFailureAfterForcedRematchCannotPoisonNegativeCache() {
        val meta = TrackMetadata("pkg.music", "Song A", "Artist", durationMs = 200_000L)
        val freshTrack = track(meta.stableKey, "rematched-new")

        val memory = MapStorage()
        val disk = MapStorage()
        val oldStarted = CountDownLatch(1)
        val allowOldFail = CountDownLatch(1)
        val callNum = AtomicInteger(0)

        val cache = LyricFetchCache(
            memoryCache = memory,
            diskCache = disk,
            fetcher = {
                if (callNum.incrementAndGet() == 1) {
                    oldStarted.countDown()
                    allowOldFail.await(5, TimeUnit.SECONDS)
                    null
                } else {
                    freshTrack
                }
            }
        )

        val pool = Executors.newFixedThreadPool(2)
        try {
            val oldFuture = pool.submit<TimedLyricTrack?> {
                cache.getOrFetch(meta, forceRefresh = false)
            }
            oldStarted.await(5, TimeUnit.SECONDS)

            assertSame(freshTrack, cache.getOrFetch(meta, forceRefresh = true))
            allowOldFail.countDown()
            oldFuture.get(5, TimeUnit.SECONDS)

            assertSame(freshTrack, cache.getOrFetch(meta, forceRefresh = false))
            assertEquals(2, callNum.get())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun forceRefreshClearsStaleCacheImmediatelyBeforeReturningToTrack() {
        val meta = TrackMetadata("pkg.music", "Song A", "Artist", durationMs = 200_000L)
        val brokenCached = track(meta.stableKey, "broken-cached")
        val freshTrack = track(meta.stableKey, "fresh-online")

        val memory = MapStorage().apply { put(brokenCached) }
        val disk = MapStorage().apply { put(brokenCached) }
        val forcedStarted = CountDownLatch(1)
        val allowForcedFinish = CountDownLatch(1)
        val fetchCount = AtomicInteger(0)

        val cache = LyricFetchCache(
            memoryCache = memory,
            diskCache = disk,
            fetcher = {
                val idx = fetchCount.incrementAndGet()
                if (idx == 1) {
                    forcedStarted.countDown()
                    allowForcedFinish.await(5, TimeUnit.SECONDS)
                }
                freshTrack
            }
        )

        val pool = Executors.newFixedThreadPool(2)
        try {
            val forcedFuture = pool.submit<TimedLyricTrack?> {
                cache.getOrFetch(meta, forceRefresh = true)
            }
            forcedStarted.await(5, TimeUnit.SECONDS)

            // Simulates A -> B -> A while forced rematch is still downloading.
            assertSame(freshTrack, cache.getOrFetch(meta, forceRefresh = false))
            allowForcedFinish.countDown()
            forcedFuture.get(5, TimeUnit.SECONDS)

            assertSame(freshTrack, memory.get(meta.stableKey))
            assertSame(freshTrack, disk.get(meta.stableKey))
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun clearAllPreventsInFlightFetchFromRepopulatingCaches() {
        val meta = TrackMetadata("pkg.music", "Song A", "Artist", durationMs = 200_000L)
        val staleTrack = track(meta.stableKey, "before-clear")

        val memory = MapStorage()
        val disk = MapStorage()
        val started = CountDownLatch(1)
        val allowFinish = CountDownLatch(1)
        val fetchCount = AtomicInteger(0)

        val cache = LyricFetchCache(
            memoryCache = memory,
            diskCache = disk,
            fetcher = {
                if (fetchCount.incrementAndGet() == 1) {
                    started.countDown()
                    allowFinish.await(5, TimeUnit.SECONDS)
                }
                staleTrack
            }
        )

        val pool = Executors.newSingleThreadExecutor()
        try {
            val future = pool.submit<TimedLyricTrack?> {
                cache.getOrFetch(meta, forceRefresh = false)
            }
            started.await(5, TimeUnit.SECONDS)
            cache.clearAll()
            allowFinish.countDown()

            assertNull(future.get(5, TimeUnit.SECONDS))
            assertNull(memory.get(meta.stableKey))
            assertNull(disk.get(meta.stableKey))
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun negativeCacheExpiresAfterTtlAndCanBeBypassedByForceRefresh() {
        val meta = TrackMetadata("pkg.music", "Song A", "Artist", durationMs = 200_000L)
        val recovered = track(meta.stableKey, "recovered")
        val now = AtomicLong(1_000L)
        val fetchCount = AtomicInteger(0)

        val cache = LyricFetchCache(
            memoryCache = MapStorage(),
            diskCache = MapStorage(),
            fetcher = {
                if (fetchCount.incrementAndGet() == 1) null else recovered
            },
            clockMs = { now.get() },
            negativeTtlMs = 20_000L
        )

        assertNull(cache.getOrFetch(meta, forceRefresh = false))
        assertNull(cache.getOrFetch(meta, forceRefresh = false))
        assertEquals(1, fetchCount.get())

        assertSame(recovered, cache.getOrFetch(meta, forceRefresh = true))
        assertEquals(2, fetchCount.get())
    }

    private fun track(key: String, source: String) = TimedLyricTrack(
        trackKey = key,
        title = "Song A",
        artist = "Artist",
        source = source,
        lines = listOf(LyricLine(10_000L, 15_000L, "Line"))
    )
}
