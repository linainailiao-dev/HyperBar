package com.hyperlyric.status.lyric.engine

import java.util.concurrent.atomic.AtomicLong

/** Source priority is decided by the coordinator; only the newest lookup can deliver. */
internal class LyricRequestEpoch {
    private val current = AtomicLong(0L)

    fun begin(): Long = current.incrementAndGet()

    fun invalidate() {
        current.incrementAndGet()
    }

    fun finish(request: Long) {
        current.compareAndSet(request, request + 1)
    }

    fun isCurrent(request: Long): Boolean = request == current.get()
}
