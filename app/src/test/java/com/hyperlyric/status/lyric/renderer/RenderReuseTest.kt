package com.hyperlyric.status.lyric.renderer

import org.junit.Assert.*
import org.junit.Test

class RenderReuseTest {
    @Test fun outgoingLayerIsLazyAndReusedAcrossLines() {
        var created = 0
        val slot = OutgoingSlot { created++; Any() }
        assertNull(slot.current)
        assertEquals(0, created)
        val layer = slot.acquire()
        repeat(100) {
            assertSame(layer, slot.release())
            assertNull(slot.current)
            assertSame(layer, slot.acquire())
        }
        assertEquals(1, created)
    }

    @Test fun staleAnimationEndCannotRetireReusedLayer() {
        val slot = OutgoingSlot { Any() }
        slot.acquire()
        val generation = slot.generation
        slot.release()
        val next = slot.acquire()
        assertNull(slot.release(generation))
        assertSame(next, slot.current)
    }

    @Test fun sharedTypefaceCacheSeparatesBasesWeightsAndEvictsLeastRecent() {
        val cache = WeightedFaceCache<Any>(2) { _, _ -> Any() }
        val a = Any()
        val b = Any()
        val regular = cache.resolve(a, 400)
        val bold = cache.resolve(a, 700)
        assertNotSame(regular, bold)
        assertSame(regular, cache.resolve(a, 400))
        assertNotSame(regular, cache.resolve(b, 400))
        assertSame(regular, cache.resolve(a, 400))
        assertNotSame(bold, cache.resolve(a, 700))
    }
}
