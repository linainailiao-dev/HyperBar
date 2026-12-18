package com.hyperlyric.status.lyric.renderer

/** A snapshot never escapes the owning view. A stale end action cannot retire a newer line. */
internal class OutgoingSlot<T : Any>(private val create: () -> T) {
    private var pooled: T? = null
    var current: T? = null
        private set
    var generation = 0L
        private set

    fun acquire(): T {
        generation++
        val layer = pooled ?: create().also { pooled = it }
        current = layer
        return layer
    }

    fun release(expected: Long = generation): T? {
        if (generation != expected) return null
        val old = current
        current = null
        return old
    }
}

/** Different system/custom base faces must never share a weighted derivative. */
internal class WeightedFaceCache<T : Any>(private val limit: Int, private val create: (T, Int) -> T) {
    private val entries = LinkedHashMap<Pair<T, Int>, T>(limit, 0.75f, true)

    @Synchronized
    fun resolve(base: T, weight: Int): T {
        val key = base to weight
        entries[key]?.let { return it }
        val face = create(base, weight)
        entries[key] = face
        if (entries.size > limit) entries.remove(entries.keys.first())
        return face
    }
}
