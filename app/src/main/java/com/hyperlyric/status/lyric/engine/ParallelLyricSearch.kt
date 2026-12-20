package com.hyperlyric.status.lyric.engine

import com.hyperlyric.status.lyric.model.TimedLyricTrack
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor

/** Called on the matcher worker. Only version-checked sources participate in this race. */
internal object ParallelLyricSearch {
    private const val FALLBACK_DELAY_MS = 1_200L
    private const val WORD_UPGRADE_MS = 2_500L
    private const val PRIMARY_WAIT_MS = 1_650L

    /** [primarySource] is one of [sources], not a fourth request. Identify its completion by
     * Future so that even a null result or exception releases the authority wait immediately. */
    fun find(
        sources: List<() -> TimedLyricTrack?>,
        preview: (TimedLyricTrack) -> Unit,
        cancelRemaining: () -> Unit,
        fallback: (() -> TimedLyricTrack?)? = null,
        primarySource: (() -> TimedLyricTrack?)? = null,
        executor: Executor = Dispatchers.IO.asExecutor()
    ): TimedLyricTrack? {
        val results = ExecutorCompletionService<TimedLyricTrack?>(executor)
        var remaining = 0
        var primary: Future<TimedLyricTrack?>? = null
        fun submit(source: () -> TimedLyricTrack?) {
            val job = results.submit { runCatching(source).getOrNull() }
            if (source === primarySource) primary = job
            remaining++
        }
        sources.forEach(::submit)
        var backup = fallback
        val backupAt = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(FALLBACK_DELAY_MS)
        var provisional: TimedLyricTrack? = null
        // One result per submitted source, at most two peers and the optional backup.
        val earlyWords = mutableListOf<TimedLyricTrack>()
        var reference: TimedLyricTrack? = null
        var waitUntil = 0L
        try {
            while (remaining > 0 || backup != null) {
                // Don't wait for three network timeouts to try LRCLIB. Skip it on a fast hit.
                if (backup != null && (remaining == 0 || System.nanoTime() >= backupAt)) {
                    submit(backup)
                    backup = null
                }
                val ready = when {
                    provisional != null || reference != null ->
                        results.poll(waitUntil - System.nanoTime(), TimeUnit.NANOSECONDS) ?: break
                    backup != null -> results.poll(backupAt - System.nanoTime(), TimeUnit.NANOSECONDS) ?: continue
                    else -> results.take()
                }
                remaining--
                val official = ready === primary
                if (official) primary = null
                val track = ready.get()?.takeIf { it.lines.isNotEmpty() }
                if (track == null) {
                    if (official && provisional != null) return provisional
                    continue
                }
                backup = null
                val words = track.lines.any { it.hasWordTimings }
                if (primary != null) {
                    // Never align two foreign timelines while the player's own master is pending.
                    if (words) earlyWords.add(track)
                    // Only the first usable hit starts the deadline, even if another source follows.
                    if (provisional == null) {
                        provisional = track
                        waitUntil = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(PRIMARY_WAIT_MS)
                        preview(track)
                    } else if (words && track.trackKey == provisional.trackKey) {
                        provisional = track
                    }
                    continue
                }

                val ref = reference
                if (ref != null) {
                    if (words && track.trackKey == ref.trackKey) {
                        LyricMatcher.alignWordTrackToReference(track, ref)?.let { return it }
                    }
                    continue
                }
                if (words) return track // native YRC/KRC, or the original unranked race
                if (official) {
                    for (early in earlyWords) {
                        if (early.trackKey != track.trackKey) continue
                        LyricMatcher.alignWordTrackToReference(early, track)?.let { return it }
                    }
                    earlyWords.clear()
                    provisional = null
                } else if (primarySource != null) {
                    // Official source already failed before the first usable result.
                    return track
                }
                if (remaining == 0) return track
                reference = track
                waitUntil = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WORD_UPGRADE_MS)
                preview(track)
            }
            return reference ?: provisional
        } finally {
            if (remaining > 0) cancelRemaining()
        }
    }
}
