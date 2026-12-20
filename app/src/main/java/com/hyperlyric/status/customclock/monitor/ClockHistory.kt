package com.hyperlyric.status.customclock.monitor

import com.hyperlyric.status.customclock.model.ClockMetric
import com.hyperlyric.status.customclock.model.ClockReadings

internal const val CLOCK_SAMPLE_MS = 2_000L
private const val HISTORY_LIMIT = 60

/** One monotonic time axis for all curves. Never mutate a list already given to the renderer. */
internal class ClockHistory(private val metrics: Set<ClockMetric>) {
    var nextSample: Long? = null
        private set
    private var history: Map<ClockMetric, List<Int?>> = emptyMap()

    fun merge(readings: ClockReadings, now: Long): ClockReadings {
        if (metrics.isEmpty()) return readings
        val due = nextSample ?: now
        if (now >= due) {
            val skipped = ((now - due) / CLOCK_SAMPLE_MS).coerceAtMost(HISTORY_LIMIT - 1L).toInt()
            history = metrics.associateWith { metric ->
                val previous = history[metric].orEmpty()
                buildList {
                    addAll(previous.takeLast(HISTORY_LIMIT - 1 - skipped))
                    repeat(skipped) { add(null) }
                    add(readings[metric])
                }
            }
            nextSample = now + CLOCK_SAMPLE_MS
        }
        return readings.copy(history = history)
    }
}
