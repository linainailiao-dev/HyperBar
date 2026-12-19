package com.hyperlyric.status.statusbarorder.model

import kotlin.math.roundToInt

/**
 * A single ordered track per physical side. Slots are retained by view identity, never by
 * planner index (a hidden notification or a second SIM can renumber the entire row).
 * Coordinates are relative to status_bar_contents, excluding the common host spring.
 */
internal class IslandSlotMotion {
    class Slot {
        internal var seen = -1L
        internal var start = 0
        internal var target = 0
        internal var width = 0
        internal var gap = 0
        internal var moveAt = 0L
        internal var showAt = 0L
        internal var leftZone = false
        var x = 0
            internal set
        var opacity = 1f
            internal set
    }

    private val row = ArrayList<Slot>(10)
    private var pass = 0L
    private var low = 0
    private var high = 0
    private var now = 0L
    private var animate = false
    private var releasing = false
    private var leftZone = false

    fun begin(leftZone: Boolean, low: Int, high: Int, now: Long, animate: Boolean) {
        pass++
        row.clear()
        // Island callbacks can report the final (smaller) capsule before it actually shrinks.
        releasing = if (leftZone) high > this.high else low < this.low
        this.leftZone = leftZone
        this.low = low
        this.high = high
        this.now = now
        this.animate = animate && pass > 1
    }

    /** Submit only visible slots, in physical left-to-right order. Dropped pieces disappear now. */
    fun add(slot: Slot, target: Int, width: Int) {
        val continuing = slot.leftZone == leftZone && slot.seen == pass - 1
        if (!animate || !continuing) {
            slot.x = target
            slot.start = target
            slot.moveAt = now - MOVE_MS
            slot.showAt = if (animate) now + RELEASE_MS else now - FADE_MS
            slot.opacity = if (animate) 0f else 1f
        } else if (slot.target != target) {
            // Rebase on the last *displayed* frame, not a parent onLayout reset.
            slot.start = slot.x
            slot.moveAt = now + if (releasing) RELEASE_MS else 0L
        }
        slot.seen = pass
        slot.leftZone = leftZone
        slot.target = target
        slot.width = width
        row.add(slot)
    }

    /**
     * Apply the destination host spring once to the whole visible row. The planner may
     * already have used part of this travel. Replace that shift instead of adding it.
     * Keep this offset out of Slot.x so subsequent measurement cannot feed it back.
     */
    fun hostCorrection(restEdge: Int, translation: Int): Int {
        if (translation == 0 || row.isEmpty()) return 0
        val first = row.firstOrNull { it.opacity > 0f } ?: return 0
        val last = row.last { it.opacity > 0f }
        val edge = if (leftZone) first.x else last.x + last.width
        val outward = if (leftZone) minOf(translation, 0) else maxOf(translation, 0)
        val min = low - first.x
        val max = high - last.x - last.width
        if (min > max || outward == 0) return 0
        return (restEdge + outward - edge).coerceIn(min, max)
    }

    /** Project moving survivors into this frame’s safe corridor before admitting returning slots. */
    fun frame(time: Long): Boolean {
        var running = false
        var end = low
        var hasPrevious = false
        for (i in row.indices) {
            val s = row[i]
            if (s.opacity == 0f) {
                s.x = s.target
                continue
            }
            val remaining = ((s.moveAt + MOVE_MS - time).toFloat() / MOVE_MS).coerceIn(0f, 1f)
            val desired = s.target + ((s.start - s.target) * remaining * remaining).roundToInt()
            // Keep the actual inter-icon clearance, but do not reserve an empty returning slot.
            s.gap = if (!hasPrevious) 0 else (s.target - row[i - 1].target - row[i - 1].width).coerceAtLeast(0)
            s.x = maxOf(desired, end + s.gap)
            end = s.x + s.width
            hasPrevious = true
        }
        var limit = high
        for (i in row.indices.reversed()) {
            val s = row[i]
            if (s.opacity == 0f) continue
            s.x = minOf(s.x, limit - s.width)
            limit = s.x - s.gap
            if (s.x != s.target || time < s.moveAt + MOVE_MS && s.start != s.target) running = true
        }
        // Never fade a new icon in underneath a moving neighbour. All its siblings have
        // reached their final positions by the time we let it draw its first pixel.
        val moving = running
        for (i in row.indices) {
            val s = row[i]
            if (s.opacity >= 1f) continue
            if (s.opacity == 0f && moving) s.showAt = maxOf(s.showAt, time)
            else s.opacity = ((time - s.showAt).toFloat() / FADE_MS).coerceIn(0f, 1f)
            if (s.opacity < 1f) running = true
        }
        return running
    }

    companion object {
        // Only the start side can use a few dp of free space outside its resting inset.
        fun shiftStart(base: ZoneBounds, corridor: ZoneBounds, pieces: List<LayoutPieceInput>, rtl: Boolean): ZoneBounds {
            val room = if (rtl) corridor.rightEnd - base.rightEnd else base.leftStart - corridor.leftStart
            if (room <= 0 || pieces.isEmpty()) return base
            val width = if (rtl) base.rightEnd - base.rightStart else base.leftEnd - base.leftStart
            val requested = pieces.sumOf { it.gapStart + it.gapEnd + if (it.flexible) it.minWidth else it.width }
            val travel = (requested - width).coerceIn(0, room)
            return if (rtl) base.copy(rightEnd = base.rightEnd + travel)
            else base.copy(leftStart = base.leftStart - travel)
        }

        const val MOVE_MS = 165L
        const val RELEASE_MS = 90L
        const val FADE_MS = 100L
    }
}
