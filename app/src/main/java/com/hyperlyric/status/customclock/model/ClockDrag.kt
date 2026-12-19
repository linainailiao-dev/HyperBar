package com.hyperlyric.status.customclock.model

import kotlin.math.abs

/** Unscaled layout coordinates, shared by the text stage and the blueprint. */
internal data class ClockBox(val id: String, val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun contains(x: Float, y: Float) = x in left..right && y in top..bottom
}

internal data class ClockSnap(val dx: Float = 0f, val dy: Float = 0f, val guideX: Float? = null, val guideY: Float? = null)

/** Keep the unsnapped pointer separate: small movements add up and can always escape a guide. */
internal class ClockDrag(
    moving: ClockBox,
    boxes: List<ClockBox>,
    threshold: Float,
    centerY: Boolean = false,
    private val rangeX: ClosedFloatingPointRange<Float>? = null,
    private val rangeY: ClosedFloatingPointRange<Float>? = null
) {
    private data class Guide(val delta: Float, val position: Float)

    private class Axis(private val radius: Float) {
        private val guides = mutableListOf<Guide>()
        private var lock: Guide? = null
        private var pointer = 0f

        fun align(start: Float, end: Float, refStart: Float, refEnd: Float) {
            guides += Guide(refStart - start, refStart)
            guides += Guide(refEnd - end, refEnd)
            center(start, end, (refStart + refEnd) / 2f)
        }

        fun center(start: Float, end: Float, target: Float) {
            guides += Guide(target - (start + end) / 2f, target)
        }

        fun move(delta: Float, range: ClosedFloatingPointRange<Float>?): Float {
            pointer += delta
            if (range != null) pointer = pointer.coerceIn(range)
            if (radius <= 0f) return pointer
            val held = lock
            if (held != null && abs(pointer - held.delta) <= radius * 1.6f) return held.delta
            lock = guides.minByOrNull { abs(pointer - it.delta) }?.takeIf {
                abs(pointer - it.delta) <= radius && (range == null || it.delta in range)
            }
            return lock?.delta ?: pointer
        }

        val guide: Float? get() = lock?.position
    }

    private val x = Axis(threshold)
    private val y = Axis(threshold)

    init {
        for (box in boxes) {
            if (box.id == moving.id) continue
            x.align(moving.left, moving.right, box.left, box.right)
            y.align(moving.top, moving.bottom, box.top, box.bottom)
        }
        if (centerY) y.center(moving.top, moving.bottom, 0f)
    }

    fun move(dx: Float, dy: Float): ClockSnap {
        val targetX = x.move(dx, rangeX)
        val targetY = y.move(dy, rangeY)
        return ClockSnap(targetX, targetY, x.guide, y.guide)
    }
}
