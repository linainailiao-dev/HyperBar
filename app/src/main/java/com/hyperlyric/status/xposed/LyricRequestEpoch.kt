package com.hyperlyric.status.xposed

import java.util.concurrent.atomic.AtomicLong

/**
 * Tracks the latest lyric lookup allowed to update coordinator state.
 * Normal automatic lookups yield to arriving embedded LRC, while an active explicit
 * user rematch survives arriving embedded LRC until that rematch finishes.
 */
internal class LyricRequestEpoch {
    private val nextId = AtomicLong(0L)

    @Volatile private var activeId: Long = 0L
    @Volatile private var activeExplicitRematch: Boolean = false

    @Synchronized
    fun begin(explicitRematch: Boolean = false): Long {
        val id = nextId.incrementAndGet()
        activeId = id
        activeExplicitRematch = explicitRematch
        return id
    }

    @Synchronized
    fun invalidate() {
        activeId = nextId.incrementAndGet()
        activeExplicitRematch = false
    }

    @Synchronized
    fun invalidateUnlessExplicitRematch(): Boolean {
        if (activeExplicitRematch) return false
        activeId = nextId.incrementAndGet()
        activeExplicitRematch = false
        return true
    }

    @Synchronized
    fun finish(request: Long) {
        if (request == activeId) {
            activeExplicitRematch = false
        }
    }

    fun isCurrent(request: Long): Boolean = request == activeId
}
