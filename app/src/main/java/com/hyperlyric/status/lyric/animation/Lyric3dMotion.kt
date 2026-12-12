package com.hyperlyric.status.lyric.animation

import com.hyperlyric.status.lyric.model.AnimationMode
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Signed distance from the front row. Both rows sample the same clock. */
internal class Lyric3dMotion {
    var alpha = 1f
    var scale = 1f
    var degreesX = 0f
    var degreesY = 0f
    var x = 0f
    var y = 0f

    fun sample(mode: AnimationMode, d: Float) {
        val a = abs(d)
        alpha = (1f - a).coerceIn(0f, 1f)
        x = 0f
        y = 0f
        scale = 1f
        degreesX = 0f
        degreesY = 0f
        when (mode) {
            AnimationMode.DRUM_3D -> {
                y = sin(d * 1.04f) * 19f
                scale = 200f / (200f + (1f - cos(d * 1.04f)) * 29f)
                degreesX = -54f * d
                alpha = (1f - a * 0.74f).coerceIn(0f, 1f)
            }
            AnimationMode.FLOAT_3D -> {
                y = d * 17f
                degreesX = -74f * d
            }
            AnimationMode.DEPTH_3D -> {
                x = d * 6f
                y = d * 12f
                scale = 245f / (245f + d * 91f)
                degreesX = -29f * d
                alpha = (1f - a * 1.18f).coerceAtLeast(0f)
            }
            AnimationMode.PAGE_3D -> {
                degreesY = -86f * d
                scale = 200f / (200f + a * 17f)
            }
            else -> Unit
        }
    }

    companion object {
        fun ease(t: Float): Float {
            val u = t.coerceIn(0f, 1f)
            return u * u * (3f - 2f * u)
        }

        // Limit total staggering to 40% so even a very long row finishes on time.
        fun wave(t: Float, index: Int, count: Int): Float {
            if (t <= 0f || t >= 1f) return t.coerceIn(0f, 1f)
            val delay = 0.4f * index / (count - 1).coerceAtLeast(1)
            return ease((t - delay) / 0.6f)
        }

        fun lift(fraction: Float): Float =
            if (fraction <= 0f || fraction >= 1f) 0f else sin(fraction * Math.PI).toFloat()
    }
}
