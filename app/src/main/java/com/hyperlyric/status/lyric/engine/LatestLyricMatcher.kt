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

    @Synchronized fun start(
        id: String,
        metadata: TrackMetadata,
        deliver: (TimedLyricTrack?, Boolean) -> Unit
    ) {
        current?.let { cancel(it.id) }
        val match = Match(id, metadata, deliver)
        current = match
        workers.execute(match)
    }

    @Synchronized fun cancel(id: String) {
        val match = current?.takeIf { it.id == id } ?: return
        current = null
        workers.remove(match)
        match.lookup.cancel()
    }

    private inner class Match(
        val id: String,
        val metadata: TrackMetadata,
        val deliver: (TimedLyricTrack?, Boolean) -> Unit
    ) : Runnable {
        val lookup = createLookup { reference ->
            if (current === this) deliver(reference, false)
        }

        override fun run() {
            if (current !== this) return
            val result = runCatching { lookup.fetchBilingualLyric(metadata) }.getOrNull()
            synchronized(this@LatestLyricMatcher) {
                if (current !== this) return
                current = null
            }
            deliver(result, true)
        }
    }
}
