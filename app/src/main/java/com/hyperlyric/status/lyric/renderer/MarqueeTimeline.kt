package com.hyperlyric.status.lyric.renderer

import kotlin.math.ceil

/** A pending delayed frame also owns the clock. Layout changes must not move its deadline. */
internal class MarqueeTimeline {
    var running = false
        private set
    var elapsedMs = 0f
        private set
    private var lastNanos = 0L
    private var wakeNanos = 0L

    /** Returns the initial Choreographer delay, or null if a frame is already scheduled. */
    fun start(nowNanos: Long, withHold: Boolean): Long? {
        if (running) return null
        running = true
        val delay = if (withHold) ceil((HOLD_MS - elapsedMs).coerceAtLeast(0f)).toLong() else 0L
        lastNanos = nowNanos
        wakeNanos = nowNanos + delay * 1_000_000L
        return delay
    }

    /** Exclude the static hold from motion and clamp only actual scrolling after a dropped frame. */
    fun advance(frameNanos: Long): Float {
        if (!running || frameNanos <= lastNanos) return 0f
        val held = (minOf(frameNanos, wakeNanos) - lastNanos).coerceAtLeast(0L)
        val moving = (frameNanos - lastNanos - held).coerceAtMost(50_000_000L)
        lastNanos = frameNanos
        elapsedMs += (held + moving) / 1_000_000f
        return moving / 1_000_000_000f
    }

    fun pause(nowNanos: Long) {
        if (running && lastNanos < wakeNanos) advance(minOf(nowNanos, wakeNanos))
        running = false
    }

    fun reset() {
        running = false
        elapsedMs = 0f
    }

    companion object {
        const val HOLD_MS = 800f
    }
}
