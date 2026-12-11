package com.hyperlyric.status.lyric

import android.content.Context
import android.util.LruCache
import com.hyperlyric.status.model.TimedLyricTrack
import com.hyperlyric.status.model.TrackMetadata

class LyricRepository private constructor(context: Context) {

    private val memoryCache = LruCache<String, TimedLyricTrack>(48)
    private val diskCache = LyricCacheStore(context.applicationContext)
    private val fetcher = OnlineLyricFetcher()

    private val memoryStorage = object : TimedTrackStorage {
        override fun get(key: String): TimedLyricTrack? = memoryCache.get(key)
        override fun put(track: TimedLyricTrack) {
            memoryCache.put(track.trackKey, track)
        }
        override fun remove(key: String) {
            memoryCache.remove(key)
        }
        override fun clear() {
            memoryCache.evictAll()
        }
    }

    private val diskStorage = object : TimedTrackStorage {
        override fun get(key: String): TimedLyricTrack? = diskCache.get(key)
        override fun put(track: TimedLyricTrack) {
            diskCache.put(track)
        }
        override fun remove(key: String) {
            diskCache.remove(key)
        }
        override fun clear() {
            diskCache.clearAll()
        }
    }

    private val cache = LyricFetchCache(
        memoryCache = memoryStorage,
        diskCache = diskStorage,
        fetcher = { metadata -> fetcher.fetchBilingualLyric(metadata) },
        negativeTtlMs = NEGATIVE_TTL_MS
    )

    fun getOrFetch(metadata: TrackMetadata, forceRefresh: Boolean = false): TimedLyricTrack? =
        cache.getOrFetch(metadata, forceRefresh)

    fun getCachedCount(): Int = diskCache.count()

    fun clearCache() {
        cache.clearAll()
    }

    companion object {
        // Short negative cache (20s) prevents transient network/IPC errors from locking out lyrics for minutes
        private const val NEGATIVE_TTL_MS = 20_000L

        @Volatile
        private var instance: LyricRepository? = null

        fun getInstance(context: Context): LyricRepository =
            instance ?: synchronized(this) {
                instance ?: LyricRepository(context.applicationContext).also { instance = it }
            }
    }
}
