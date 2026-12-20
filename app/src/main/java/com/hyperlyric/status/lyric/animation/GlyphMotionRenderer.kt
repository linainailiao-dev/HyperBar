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
    val advances = GlyphAdvances()
    private var widths = FloatArray(0)
    private val breaks = BreakIterator.getCharacterInstance()
    private val camera = Camera()
    private val matrix = Matrix()

    fun reset(text: String, paint: Paint, bidi: Bidi?) {
        if (widths.size < text.length) widths = FloatArray(maxOf(64, text.length))
        if (text.isNotEmpty()) paint.getTextWidths(text, widths)
        breaks.setText(text)
        try {
            advances.reset(text.length, widths, bidi) { breaks.isBoundary(it) }
        } finally {
            breaks.setText("")
        }
    }

    fun draw(
        canvas: Canvas, text: String, paint: Paint, baseline: Float,
        mode: AnimationMode, sungX: Float, transition: Float, outgoing: Boolean,
        left: Float, right: Float, shaderOrigin: Float
    ) {
        val edges = advances.edges
        val starts = advances.starts
        val wholeLine = advances.visualRuns != null
        val count = if (wholeLine) 1 else advances.count
        val wave = mode == AnimationMode.WAVE_3D
        val flipping = wave && (transition < 1f || outgoing)
        val em = paint.textSize
        val originalAlpha = paint.alpha
        var i = if (wholeLine) 0 else
            (edges.binarySearch(left - em, 0, count + 1).let { if (it < 0) -it - 2 else it }).coerceAtLeast(0)
        while (i < count && edges[i] <= right + em) {
            val x = edges[i]
            val w = if (wholeLine) edges[advances.count] else edges[i + 1] - x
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
                // Canvas resolves bidi for the complete line. Individual LTR glyphs retain full context.
                if (wholeLine) canvas.drawText(text, -shaderOrigin, baseline, paint)
                else canvas.drawTextRun(text, starts[i], starts[i + 1], 0, text.length, x - shaderOrigin, baseline, false, paint)
                if (transformed) {
                    paint.alpha = originalAlpha
                    canvas.restore()
                }
            }
            i++
        }
    }
}
