package com.hyperlyric.status.lyric

import com.hyperlyric.status.model.TimedLyricTrack
import com.hyperlyric.status.model.TrackMetadata

internal interface TimedTrackStorage {
    fun get(key: String): TimedLyricTrack?
    fun put(track: TimedLyricTrack)
    fun remove(key: String)
    fun clear()
}

/**
 * Coordinates memory/disk/negative caches with per-key fetch generations so superseded
 * lookups (e.g. a slow initial request finishing after a forced rematch or cache clear)
 * can never overwrite newer cache entries or resurrect stale lyrics.
 */
internal class LyricFetchCache(
    private val memoryCache: TimedTrackStorage,
    private val diskCache: TimedTrackStorage,
    private val fetcher: (TrackMetadata) -> TimedLyricTrack?,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val negativeTtlMs: Long = 20_000L
) {
    private class InFlightState(
        var epoch: Long = 0L,
        var activeCount: Int = 0
    )

    private val lock = Any()
    private var clearEpoch: Long = 0L
    private val inFlightPerKey = HashMap<String, InFlightState>()
    private val negativeCache = HashMap<String, Long>()

    fun getOrFetch(metadata: TrackMetadata, forceRefresh: Boolean = false): TimedLyricTrack? {
        val key = metadata.stableKey
        val ticketClearEpoch: Long
        val ticketState: InFlightState
        val ticketFetchEpoch: Long

        synchronized(lock) {
            if (!forceRefresh) {
                memoryCache.get(key)?.let { return it }
                diskCache.get(key)?.let { cached ->
                    memoryCache.put(cached)
                    return cached
                }
                val failedAt = negativeCache[key]
                if (failedAt != null && (clockMs() - failedAt) < negativeTtlMs) {
                    return null
                }
            } else {
                negativeCache.remove(key)
                memoryCache.remove(key)
                diskCache.remove(key)
            }

            ticketClearEpoch = clearEpoch
            ticketState = inFlightPerKey.getOrPut(key) { InFlightState() }
            ticketState.epoch += 1L
            ticketState.activeCount += 1
            ticketFetchEpoch = ticketState.epoch
        }

        val fetched = try {
            fetcher(metadata)
        } catch (t: Throwable) {
            synchronized(lock) {
                releaseTicketLocked(key, ticketState)
            }
            throw t
        }

        synchronized(lock) {
            val isCurrent = ticketClearEpoch == clearEpoch &&
                inFlightPerKey[key] === ticketState &&
                ticketState.epoch == ticketFetchEpoch
            releaseTicketLocked(key, ticketState)

            if (isCurrent) {
                if (fetched != null) {
                    negativeCache.remove(key)
                    memoryCache.put(fetched)
                    diskCache.put(fetched)
                } else {
                    negativeCache[key] = clockMs()
                }
                return fetched
            }

            if (ticketClearEpoch != clearEpoch) {
                return null
            }
            return memoryCache.get(key) ?: diskCache.get(key)?.also { memoryCache.put(it) }
        }
    }

    fun clearAll() {
        synchronized(lock) {
            clearEpoch += 1L
            inFlightPerKey.clear()
            negativeCache.clear()
            memoryCache.clear()
            diskCache.clear()
        }
    }

    private fun releaseTicketLocked(key: String, ticketState: InFlightState) {
        ticketState.activeCount = (ticketState.activeCount - 1).coerceAtLeast(0)
        if (ticketState.activeCount == 0 && inFlightPerKey[key] === ticketState) {
            inFlightPerKey.remove(key)
        }
    }
}
