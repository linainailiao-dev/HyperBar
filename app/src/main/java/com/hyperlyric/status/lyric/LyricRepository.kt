package com.hyperlyric.status.lyric

import android.content.Context
import android.util.LruCache
import com.hyperlyric.status.model.TimedLyricTrack
import com.hyperlyric.status.model.TrackMetadata
import java.util.concurrent.ConcurrentHashMap

class LyricRepository private constructor(context: Context) {

    private val memoryCache = LruCache<String, TimedLyricTrack>(48)
    private val diskCache = LyricCacheStore(context.applicationContext)
    private val fetcher = OnlineLyricFetcher()
    private val negativeCache = ConcurrentHashMap<String, Long>()

    fun getOrFetch(metadata: TrackMetadata, forceRefresh: Boolean = false): TimedLyricTrack? {
        val key = metadata.stableKey
        if (!forceRefresh) {
            memoryCache.get(key)?.let { return it }
            diskCache.get(key)?.let { cached ->
                memoryCache.put(key, cached)
                return cached
            }
            val failedAt = negativeCache[key]
            if (failedAt != null && (System.currentTimeMillis() - failedAt) < NEGATIVE_TTL_MS) {
                return null
            }
        }

        val fetched = fetcher.fetchBilingualLyric(metadata)
        if (fetched != null) {
            negativeCache.remove(key)
            memoryCache.put(key, fetched)
            diskCache.put(fetched)
            return fetched
        } else {
            negativeCache[key] = System.currentTimeMillis()
            return null
        }
    }

    fun getCachedCount(): Int = diskCache.count()

    fun clearCache() {
        memoryCache.evictAll()
        negativeCache.clear()
        diskCache.clearAll()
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
