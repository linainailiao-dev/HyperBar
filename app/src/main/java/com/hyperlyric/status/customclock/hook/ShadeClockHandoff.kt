package com.hyperlyric.status.customclock.hook

import kotlin.math.abs

/** The header can own the last frames long after the spring stops. Drive the whole
 * handoff from measured geometry so slow drags and reversals follow the same path. */
internal object ShadeClockHandoff {
    fun progress(
        headerCenterY: Float, statusCenterY: Float, statusHeight: Int,
        headerTextPx: Float, statusTextPx: Float
    ): Float {
        if (statusHeight <= 0 || !headerCenterY.isFinite() || !statusCenterY.isFinite()) return 0f
        if (!headerTextPx.isFinite() || !statusTextPx.isFinite() || headerTextPx <= 0f || statusTextPx <= 0f) return 0f

        // Start within one slot height and ~2x the normal type size. Leave a flat
        // landing around the slot so rounding and a small spring overshoot are invisible.
        val distance = abs(headerCenterY - statusCenterY) / statusHeight
        val ratio = headerTextPx / statusTextPx
        val sizeError = if (ratio >= 1f) ratio - 1f else (1f - ratio) * 2f
        val t = (1.08f - maxOf(distance, sizeError)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    fun mix(native: Float, slot: Float, progress: Float): Float =
        native + (slot - native) * progress
}
