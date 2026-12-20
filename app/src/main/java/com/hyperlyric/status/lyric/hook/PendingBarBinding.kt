package com.hyperlyric.status.lyric.hook

import java.lang.ref.WeakReference

/** Main-thread queue. Detaching an older host must not cancel its replacement. */
internal class PendingBarBinding<T : Any>(
    private val post: (Runnable) -> Unit,
    private val remove: (Runnable) -> Unit,
    private val bind: (T) -> Unit
) {
    private var generation = 0L
    private var target: WeakReference<T>? = null
    private var pending: Runnable? = null

    fun schedule(host: T) {
        cancelAll()
        val expected = ++generation
        target = WeakReference(host)
        val task = Runnable {
            if (generation != expected) return@Runnable
            val current = target?.get()
            pending = null
            target = null
            if (current != null) bind(current)
        }
        pending = task
        post(task)
    }

    fun cancel(host: T) {
        if (host === target?.get()) cancelAll()
    }

    fun cancelAll() {
        val task = pending ?: return
        generation++
        pending = null
        target = null
        remove(task)
    }
}
