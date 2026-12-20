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
    private var latestSequence = 0L

    fun start(
        id: String,
        metadata: TrackMetadata,
        sequence: Long = 0L,
        deliver: (TimedLyricTrack?, Boolean) -> Unit
    ): Boolean {
        val previous = synchronized(this) {
            // Binder submissions can arrive after a newer start or their own cancel.
            if (sequence > 0L && sequence <= latestSequence) return false
            latestSequence = maxOf(latestSequence, sequence)
            val old = current
            val match = Match(id, metadata, deliver)
            current = match
            if (old != null) workers.remove(old)
            workers.execute(match)
            old
        }
        // A network cancellation must not hold the lock needed by the next Binder request.
        previous?.lookup?.cancel()
        return true
    }

    fun cancel(id: String, sequence: Long = 0L) {
        val match = synchronized(this) {
            latestSequence = maxOf(latestSequence, sequence)
            val old = current?.takeIf { it.id == id } ?: return
            current = null
            workers.remove(old)
            old
        }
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
