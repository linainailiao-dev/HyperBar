package com.hyperlyric.status.lyric.hook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingBarBindingTest {
    private val queue = mutableListOf<Runnable>()
    private val bound = mutableListOf<Any>()
    private val binding = PendingBarBinding<Any>({ queue.add(it) }, { queue.remove(it) }, { bound.add(it) })

    @Test fun detachingOldBarDoesNotDropReplacement() {
        val old = Any()
        val next = Any()
        binding.schedule(old)
        queue.removeAt(0).run()
        binding.schedule(next)
        binding.cancel(old)
        queue.removeAt(0).run()
        assertEquals(listOf(old, next), bound)
        assertTrue(queue.isEmpty())
    }

    @Test fun supersededAndDisabledCallbacksCannotRebindEvenWhenDequeued() {
        val bar = Any()
        binding.schedule(bar)
        val stale = queue.removeAt(0)
        binding.schedule(bar)
        stale.run()
        assertTrue(bound.isEmpty())
        val pending = queue.single()
        binding.cancelAll()
        assertTrue(queue.isEmpty())
        pending.run()
        assertTrue(bound.isEmpty())
    }

    @Test fun immediateBindConsumesTheQueuedBindForItsOwnHost() {
        val bar = Any()
        binding.schedule(bar)
        binding.cancel(bar)
        assertTrue(queue.isEmpty())
    }
}
