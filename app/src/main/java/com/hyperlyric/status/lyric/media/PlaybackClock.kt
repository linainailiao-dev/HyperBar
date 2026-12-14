package com.hyperlyric.status.lyric.media

import kotlin.math.abs

/** All times are elapsedRealtime, never wall clock. No timer of its own: only an eligible lyric
 * tick may act on a poll deadline. Keep this policy independent of Binder and Android for tests. */
internal class PlaybackClock {
    private var trackAdoptedElapsedMs = 0L
    private var previousPositionMs = 0L
    private var convergeUntilMs = 0L
    private var lastLivePollElapsedMs = -1L

    fun reset() {
        trackAdoptedElapsedMs = 0L
        previousPositionMs = 0L
        convergeUntilMs = 0L
        lastLivePollElapsedMs = -1L
    }

    fun adoptTrack(nowMs: Long, previousPositionMs: Long) {
        trackAdoptedElapsedMs = nowMs
        this.previousPositionMs = previousPositionMs
        // A recent read of the previous song cannot satisfy the first eligible tick of this one.
        lastLivePollElapsedMs = -1L
        beginConvergence(nowMs)
    }

    fun beginConvergence(nowMs: Long) {
        convergeUntilMs = nowMs + CONVERGENCE_MS
    }

    /** Compare two playing anchors on the same time base. A null drift means the display
     * needs a sample but there is no timing evidence of a seek. Some players report only
     * position changes; treating those as jumps would keep fast polling alive forever. */
    fun observeProgress(
        oldBaseMs: Long, oldUpdatedMs: Long, oldSpeed: Float,
        newBaseMs: Long, newUpdatedMs: Long, nowMs: Long, fromCallback: Boolean
    ): Long? {
        if (oldBaseMs < 0L || newBaseMs < 0L || oldUpdatedMs <= 0L || newUpdatedMs <= 0L ||
            oldSpeed <= 0f || !oldSpeed.isFinite()
        ) {
            val changed = oldBaseMs != newBaseMs || (oldUpdatedMs > 0L) != (newUpdatedMs > 0L)
            return if (changed) null else 0L
        }
        val expected = oldBaseMs + ((newUpdatedMs - oldUpdatedMs) * oldSpeed).toLong()
        val driftMs = abs(newBaseMs - expected)
        // Read-backs may include projection jitter; require a larger jump than on a callback.
        val seekThresholdMs = if (fromCallback) 200L else 1_500L
        if (oldBaseMs != newBaseMs && driftMs >= seekThresholdMs) beginConvergence(nowMs)
        return driftMs
    }

    fun pollFinished(nowMs: Long) {
        lastLivePollElapsedMs = nowMs
    }

    fun untilPollMs(nowMs: Long, eligible: Boolean): Long {
        if (!eligible) return Long.MAX_VALUE
        if (lastLivePollElapsedMs < 0L) return 0L
        val interval = if (nowMs < convergeUntilMs) FAST_POLL_MS else STEADY_POLL_MS
        return (lastLivePollElapsedMs + interval - nowMs).coerceAtLeast(0L)
    }

    fun positionMs(
        baseMs: Long, updatedMs: Long, speed: Float, nowMs: Long, durationMs: Long
    ): Long {
        if (baseMs < 0L) return 0L
        val projected = if (updatedMs > 0L && speed > 0f && speed.isFinite()) {
            baseMs + ((nowMs - updatedMs).coerceAtLeast(0L) * speed).toLong()
        } else baseMs
        // Attaching to an already-playing session has no previous song. Never zero that clock.
        // Some media services also re-stamp the old position on read. For that case suppress
        // only a position still following the previous tail during the brief handover.
        val age = nowMs - trackAdoptedElapsedMs
        if (previousPositionMs >= OLD_TAIL_MS && age in 0L until HANDOVER_MS) {
            val stale = updatedMs < trackAdoptedElapsedMs - STALE_ANCHOR_MS
            val followsTail = abs(projected - previousPositionMs) <= STALE_ANCHOR_MS + age * 2L
            // Bound both checks: players with no update timestamp must not stay at zero forever.
            if (followsTail || (stale && projected >= OLD_TAIL_MS)) return 0L
            // Once a fresh, distinct anchor confirms the handover, a seek back to the old
            // numeric position belongs to the new song and must not be quarantined again.
            if (updatedMs >= trackAdoptedElapsedMs) previousPositionMs = 0L
        }
        return if (durationMs > 0L) projected.coerceIn(0L, durationMs) else projected.coerceAtLeast(0L)
    }

    private companion object {
        const val CONVERGENCE_MS = 3_500L
        const val FAST_POLL_MS = 350L
        const val STEADY_POLL_MS = 1_500L
        const val OLD_TAIL_MS = 5_000L
        const val STALE_ANCHOR_MS = 500L
        const val HANDOVER_MS = 1_200L
    }
}
