package com.hyperlyric.status.customclock.renderer

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import com.hyperlyric.status.customclock.model.ClockChart
import com.hyperlyric.status.customclock.model.ClockNodeType
import com.hyperlyric.status.customclock.model.ClockReadings
import com.hyperlyric.status.customclock.model.CustomClockFormatter
import com.hyperlyric.status.customclock.model.ResolvedColor
import kotlin.math.min

/** Use raw units on both sides, including signed tenths of watts and MiB. */
internal fun ClockChart.fraction(value: Int?): Float? {
    if (value == null || max <= min) return null
    return ((value.toLong() - min) / (max.toLong() - min).toFloat()).coerceIn(0f, 1f)
}

internal enum class SparkPoint { START, LINE, DOT }

private val ClockChart.window get() = samples.coerceIn(2, 60)

/** Newest is on the right. Empty slots, including gaps at the end, still consume time. */
internal inline fun ClockChart.visitSparkline(
    readings: ClockReadings, point: (SparkPoint, Float, Float) -> Unit
) {
    val history = readings.history[metric].orEmpty()
    if (history.isEmpty()) {
        fraction(readings[metric])?.let { point(SparkPoint.DOT, 1f, it) }
        return
    }
    val first = (history.size - window).coerceAtLeast(0)
    for (i in first..history.lastIndex) {
        val value = fraction(history[i]) ?: continue
        val kind = when {
            i > first && history[i - 1] != null -> SparkPoint.LINE
            history.getOrNull(i + 1) != null -> SparkPoint.START
            else -> SparkPoint.DOT
        }
        point(kind, 1f - (history.lastIndex - i).toFloat() / (window - 1), value)
    }
}

/** Geometry is local to the layer so moving it or changing the system tint reuses the path. */
internal class MeasuredClockChart(
    chart: ClockChart, type: ClockNodeType, readings: ClockReadings, unit: Float, val color: ResolvedColor
) : MeasuredClockBlock(chart.widthDp * unit, chart.heightDp * unit) {
    val track = ResolvedColor.Solid(CustomClockFormatter.parseHexColor(chart.trackHex, 0x334F718B))
    private val progress = if (type == ClockNodeType.PROGRESS) chart.fraction(readings[chart.metric]) else null
    // Leave vertical travel even for a line thicker than the requested chart height.
    private val stroke = min(chart.thicknessDp * unit, min(width, height * 0.75f))
    private val radius = if (type == ClockNodeType.PROGRESS) min(width, height) / 2f else stroke / 2f
    private val line = if (type == ClockNodeType.SPARKLINE) Path() else null
    private val dots = if (line == null) null else FloatArray(chart.window * 2)
    private var dotFloats = 0

    init {
        if (line != null && dots != null) {
            chart.visitSparkline(readings) { kind, xFraction, value ->
                val x = stroke / 2f + xFraction * (width - stroke)
                val y = stroke / 2f + (1f - value) * (height - stroke)
                when (kind) {
                    SparkPoint.START -> line.moveTo(x, y)
                    SparkPoint.LINE -> line.lineTo(x, y)
                    SparkPoint.DOT -> {
                        dots[dotFloats++] = x
                        dots[dotFloats++] = y
                    }
                }
            }
        }
    }

    fun draw(canvas: Canvas, background: Paint, foreground: Paint) {
        canvas.drawRoundRect(0f, 0f, width, height, radius, radius, background)
        foreground.style = Paint.Style.FILL
        when {
            progress != null -> {
                val end = width * progress
                if (end <= 0f) return
                // A very short rounded rectangle would stick out of the track at the corners.
                if (end < 2f * radius) {
                    val save = canvas.save()
                    canvas.clipRect(0f, 0f, end, height)
                    canvas.drawRoundRect(0f, 0f, 2f * radius, height, radius, radius, foreground)
                    canvas.restoreToCount(save)
                } else canvas.drawRoundRect(0f, 0f, end, height, radius, radius, foreground)
            }
            line != null && (!line.isEmpty || dotFloats > 0) -> {
                foreground.style = Paint.Style.STROKE
                foreground.strokeWidth = stroke
                if (!line.isEmpty) canvas.drawPath(line, foreground)
                if (dots != null && dotFloats > 0) canvas.drawPoints(dots, 0, dotFloats, foreground)
            }
            else -> {
                // A pair of dashes distinguishes an unavailable reading from a real empty bar.
                val dash = min(width * 0.24f, height * 0.9f)
                val r = dash * 0.2f
                val cx = width / 2f
                val cy = height / 2f
                canvas.drawRoundRect(cx - r - dash, cy - r, cx - r, cy + r, r, r, foreground)
                canvas.drawRoundRect(cx + r, cy - r, cx + r + dash, cy + r, r, r, foreground)
            }
        }
    }
}
