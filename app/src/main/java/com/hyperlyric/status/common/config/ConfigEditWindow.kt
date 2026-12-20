package com.hyperlyric.status.common.config

/** Main-thread scheduling only. Reads always see the latest draft, never the delayed write. */
internal class ConfigEditWindow(private val intervalMs: Long = 40L) {
    private var lastFlush = -intervalMs
    var pending = false
        private set

    fun changed(before: AppConfig, after: AppConfig, now: Long, accept: () -> Unit): Long? {
        if (before == after) return null
        accept()
        if (pending) return null
        pending = true
        return (lastFlush + intervalMs - now).coerceAtLeast(0L)
    }

    fun force() { pending = true }

    fun take(now: Long): Boolean {
        if (!pending) return false
        pending = false
        lastFlush = now
        return true
    }
}
