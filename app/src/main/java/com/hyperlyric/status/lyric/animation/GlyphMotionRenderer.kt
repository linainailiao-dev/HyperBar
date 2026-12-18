package com.hyperlyric.status.lyric.animation

import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.icu.text.BreakIterator
import com.hyperlyric.status.lyric.model.AnimationMode
import java.text.Bidi
import kotlin.math.abs

/** Cache grapheme boundaries and advances once per line, not once per progress tick. */
internal class GlyphMotionRenderer {
    private var starts = IntArray(0)
    private var edges = FloatArray(0)
    private var widths = FloatArray(0)
    private val breaks = BreakIterator.getCharacterInstance()
    private val camera = Camera()
    private val matrix = Matrix()
    private var count = 0

    fun reset(text: String, paint: Paint) {
        count = 0
        if (starts.size <= text.length) {
            val size = maxOf(64, text.length + 1)
            starts = IntArray(size)
            edges = FloatArray(size)
            widths = FloatArray(size)
        }
        if (text.isEmpty()) return
        // Keep bidirectional text as a single shaped run rather than reordering isolated glyphs.
        if (Bidi.requiresBidi(text.toCharArray(), 0, text.length)) {
            count = 1
            starts[1] = text.length
            edges[1] = paint.measureText(text)
        } else {
            paint.getTextWidths(text, widths)
            breaks.setText(text)
            var x = 0f
            for (i in text.indices) {
                // A zero advance can belong to a ligature or a combining sequence.
                if (i > 0 && widths[i] > 0f && breaks.isBoundary(i)) {
                    count++
                    starts[count] = i
                    edges[count] = x
                }
                x += widths[i]
            }
            count++
            starts[count] = text.length
            edges[count] = x
            breaks.setText("")
        }
    }

    fun draw(
        canvas: Canvas, text: String, paint: Paint, baseline: Float,
        mode: AnimationMode, sungX: Float, transition: Float, outgoing: Boolean,
        left: Float, right: Float, shaderOrigin: Float
    ) {
        val wave = mode == AnimationMode.WAVE_3D
        val flipping = wave && (transition < 1f || outgoing)
        val em = paint.textSize
        val originalAlpha = paint.alpha
        var i = (edges.binarySearch(left - em, 0, count + 1).let { if (it < 0) -it - 2 else it }).coerceAtLeast(0)
        while (i < count && edges[i] <= right + em) {
            val x = edges[i]
            val w = edges[i + 1] - x
            val v = if (flipping) {
                val q = Lyric3dMotion.wave(transition, i, count)
                if (outgoing) -q else 1f - q
            } else 0f
            val h = if (!outgoing && w > 0f) Lyric3dMotion.lift((sungX - x) / w) else 0f
            if (abs(v) < 1f) {
                val transformed = v != 0f || h > 0f
                if (transformed) {
                    val cx = x - shaderOrigin + w * 0.5f
                    val cy = baseline - em * 0.38f
                    val scale = 1f + h * if (wave) 0.06f else 0.08f
                    val dy = em * (v * 0.92f - h * if (wave) 0.20f else 0.26f)
                    camera.save()
                    camera.rotateX(if (wave) -90f * v else -16f * h)
                    camera.getMatrix(matrix)
                    camera.restore()
                    canvas.save()
                    canvas.translate(cx, cy + dy)
                    canvas.scale(scale, scale)
                    canvas.concat(matrix)
                    canvas.translate(-cx, -cy)
                    paint.alpha = (originalAlpha * (1f - abs(v))).toInt()
                }
                // Preserve shaping context and the original line-wide karaoke gradient.
                canvas.drawTextRun(text, starts[i], starts[i + 1], 0, text.length, x - shaderOrigin, baseline, false, paint)
                if (transformed) {
                    paint.alpha = originalAlpha
                    canvas.restore()
                }
            }
            i++
        }
    }
}
