package com.hyperlyric.status.common.systemui.coordinator

import android.os.Handler
import kotlin.math.ceil

/**
 * Adaptive main-thread lyric scheduler: sleeps across static lines and wakes at 33 ms cadence
 * only while continuous karaoke/sweep progress is visible and required.
 */
internal class LyricTicker(
    private val handler: () -> Handler?,
    private val isInteractive: () -> Boolean,
    private val onTick: () -> Long
) {
    var running: Boolean = false
    var queued: Boolean = false
    var waitingStatic: Boolean = false

    private val tickRunnable = object : Runnable {
        override fun run() {
            queued = false
            if (!running || !isInteractive()) return
            val delayMs = onTick()
            // A playback callback or a visibility change during onTick may already have rescheduled us.
            if (running && isInteractive() && !queued) schedule(delayMs)
        }
    }

    /** State changes (including seek, re-layout and becoming visible) preempt a long static wait. */
    fun refresh(shouldTick: Boolean, immediate: Boolean = false) {
        if (!shouldTick) {
            stop()
            return
        }
        running = true
        if (queued) handler()?.removeCallbacks(tickRunnable)
        if (immediate) tickRunnable.run() else schedule(0L)
    }

    fun schedule(delayMs: Long) {
        waitingStatic = delayMs > PROGRESS_TICK_MS
        queued = handler()?.postDelayed(tickRunnable, delayMs) == true
    }

    fun stop() {
        running = false
        if (queued) handler()?.removeCallbacks(tickRunnable)
        queued = false
    }

    fun reset() {
        stop()
        waitingStatic = false
    }

    companion object {
        const val STATIC_TICK_MS = 800L
        const val PROGRESS_TICK_MS = 33L

        fun nextTickDelayMs(remainingMs: Long, speed: Float, sleepCapMs: Long): Long {
            if (remainingMs <= 0L || speed <= 0f || !speed.isFinite()) return sleepCapMs
            val wallMs = ceil(remainingMs / speed.toDouble()).toLong().coerceAtLeast(1L)
            return when {
                wallMs > sleepCapMs + PROGRESS_TICK_MS -> sleepCapMs
                wallMs > 2 * PROGRESS_TICK_MS -> wallMs - PROGRESS_TICK_MS
                else -> minOf(sleepCapMs, wallMs)
            }
        }
    }
}
