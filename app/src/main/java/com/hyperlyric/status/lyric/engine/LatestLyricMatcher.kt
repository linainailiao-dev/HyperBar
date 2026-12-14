package com.hyperlyric.status.lyric.engine

import com.hyperlyric.status.lyric.model.TimedLyricTrack
import com.hyperlyric.status.lyric.model.TrackMetadata
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal interface LyricLookup {
    fun fetchBilingualLyric(metadata: TrackMetadata): TimedLyricTrack?
    fun cancel()
}

/** One current song. A second worker lets the new song start while a cancelled call unwinds. */
internal class LatestLyricMatcher(
    private val createLookup: ((TimedLyricTrack) -> Unit) -> LyricLookup = ::OnlineLyricFetcher
) {
    private val workers = ThreadPoolExecutor(
        2, 2, 30L, TimeUnit.SECONDS, LinkedBlockingQueue()
    ) { task -> Thread(task, "HyperBar-Match").apply { isDaemon = true } }
        .apply { allowCoreThreadTimeOut(true) }
    @Volatile private var current: Match? = null
    // Access order mutates on get, so both reads and writes are guarded by the matcher lock.
    private val results = object : LinkedHashMap<String, TimedLyricTrack>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TimedLyricTrack>): Boolean = size > 60
    }

    @Synchronized fun start(
        id: String,
        metadata: TrackMetadata,
        explicitRematch: Boolean = false,
        deliver: (TimedLyricTrack?, Boolean) -> Unit
    ) {
        current?.let { cancel(it.id) }
        val key = metadata.stableKey
        val hit = if (explicitRematch) null else results[key]
        val match = Match(id, metadata, key, hit, deliver)
        current = match
        workers.execute(match)
    }

    @Synchronized fun cancel(id: String) {
        val match = current?.takeIf { it.id == id } ?: return
        current = null
        workers.remove(match)
        match.lookup?.cancel()
    }

    private inner class Match(
        val id: String,
        val metadata: TrackMetadata,
        val key: String,
        val hit: TimedLyricTrack?,
        val deliver: (TimedLyricTrack?, Boolean) -> Unit
    ) : Runnable {
        val lookup = if (hit != null) null else createLookup { reference ->
            if (current === this) deliver(reference, false)
        }

        override fun run() {
            if (current !== this) return
            val result = hit ?: runCatching { lookup?.fetchBilingualLyric(metadata) }.getOrNull()
            synchronized(this@LatestLyricMatcher) {
                if (current !== this) return
                // Never cache previews, cancelled workers, failures or another song's response.
                if (hit == null && result != null && result.trackKey == key && result.lines.isNotEmpty()) {
                    results[key] = result
                }
                current = null
            }
            deliver(result, true)
        }
    }
}
