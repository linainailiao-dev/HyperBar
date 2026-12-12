package com.hyperlyric.status.combinedstatus.renderer

import android.graphics.*
import android.graphics.drawable.Drawable
import com.hyperlyric.status.combinedstatus.model.CombinedStatusConfig
import com.hyperlyric.status.combinedstatus.model.CombinedStyle
import com.hyperlyric.status.combinedstatus.model.StatusSnapshot
import kotlin.math.acos
import kotlin.math.min
import kotlin.math.sqrt

/** Shared by the SystemUI overlay and Compose preview. Coordinates are in a 100-unit design grid. */
internal class CombinedStatusDrawable : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
    }
    private val outline = Path()
    private val level = Path()
    private val measure = PathMeasure()
    private val bolt = Path().apply {
        moveTo(6f, -27f); lineTo(-17f, 7f); lineTo(-3f, 7f)
        lineTo(-7f, 26f); lineTo(17f, -7f); lineTo(3f, -7f); close()
    }
    private var options = CombinedStatusConfig()
    private val config get() = options.active
    private var time = ""
    private var drop = 0f
    private var state = StatusSnapshot(0)
    private var tint = Color.WHITE
    private var opacity = 255
    private var rows = state.radio.rows(config.sim)
    private var digits = "0"
    private val dual get() = rows.second != null
    private val designWidth get() = 100f * options.aspect
    private val weight get() = config.stroke / 100f
    private val batteryColor get() = state.batteryTint(config, tint)

    init { rebuildPath() }

    fun update(options: CombinedStatusConfig, snapshot: StatusSnapshot, foreground: Int, clock: String, batteryDrop: Float) {
        val nextDrop = if (options.style == CombinedStyle.CAPSULE && options.active.numbers) batteryDrop else 0f
        val displayTime = if (options.showTime) clock else ""
        if (this.options == options && state == snapshot && tint == foreground && time == displayTime && drop == nextDrop) return
        val geometryChanged = this.options != options || state != snapshot || drop != nextDrop
        drop = nextDrop
        this.options = options
        time = displayTime
        tint = foreground
        state = snapshot
        if (geometryChanged) {
            rows = state.radio.rows(config.sim)
            digits = state.battery.coerceIn(0, 100).toString()
            rebuildPath()
        }
        invalidateSelf()
    }

    private val charging get() = config.bolt && state.charging
    private val capsule get() = options.style == CombinedStyle.CAPSULE
    private val rim get() = if (options.style == CombinedStyle.CRESCENT) 8.3f else 11f

    private fun rebuildPath() {
        outline.rewind()
        level.rewind()
        if (options.style == CombinedStyle.CRESCENT) {
            val end = when { dual -> -8f; rows.first != null -> -13f; else -> -35f }
            outline.arcTo(6f, 6f, 94f, 94f, 258f, end - 258f, true)
        } else {
            // The two sides are separate contours; neither crosses the text or the dots.
            val labelGap = when {
                !config.numbers && !charging -> 0f
                !config.numbers -> 17f
                charging || digits.length == 3 -> 33f
                else -> 28f
            }
            // Wait for the number to clear the rim before closing the gap over it.
            val topGap = labelGap * ((1f - drop) / .35f).coerceIn(0f, 1f)
            val bottomGap = when {
                rows.first == null -> 0f
                capsule -> 37f
                else -> 33f
            }
            val radius = if (capsule) 42f else 43f
            val cy = if (capsule) 50.5f else 50f
            val left = 7f + radius
            val right = designWidth - left
            val topX = designWidth / 2f - topGap
            val bottomX = designWidth / 2f - bottomGap
            val start = angle(bottomX, left, radius)
            val end = angle(topX, left, radius)
            if (bottomX > left) outline.moveTo(bottomX, cy + radius)
            outline.arcTo(7f, cy - radius, left + radius, cy + radius, start, 360f - end - start, bottomX <= left)
            if (topX > left) outline.lineTo(topX, cy - radius)
            if (topX > left) outline.moveTo(designWidth - topX, cy - radius)
            outline.arcTo(right - radius, cy - radius, designWidth - 7f, cy + radius,
                end - 180f, 360f - start - end, topX <= left)
            if (bottomX > left) outline.lineTo(designWidth - bottomX, cy + radius)
        }
        // Fill from bottom left to top, then down the right, skipping both openings.
        measure.setPath(outline, false)
        var remaining = measure.length * (if (options.style == CombinedStyle.CRESCENT) 1f else 2f) *
            state.battery.coerceIn(0, 100) / 100f
        do {
            measure.getSegment(0f, min(remaining, measure.length), level, true)
            remaining -= measure.length
        } while (remaining > 0f && measure.nextContour())
    }

    private fun angle(x: Float, cx: Float, radius: Float): Float =
        Math.toDegrees(acos(((x - cx) / radius).coerceIn(-1f, 0f).toDouble())).toFloat()

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val scale = min(b.width() / designWidth, b.height() / 100f)
        val save = canvas.save()
        try {
            canvas.translate(b.exactCenterX() - designWidth * scale * .5f, b.exactCenterY() - 50f * scale)
            canvas.scale(scale, scale)
            pen(batteryColor, rim * weight, .22f)
            canvas.drawPath(outline, paint)
            pen(batteryColor, rim * weight)
            canvas.drawPath(level, paint)
            when (options.style) {
                CombinedStyle.CRESCENT -> crescent(canvas, charging)
                else -> {
                    canvas.topLabel()
                    if (capsule) capsule(canvas) else ring(canvas)
                }
            }
        } finally { canvas.restoreToCount(save) }
    }

    private fun pen(color: Int, stroke: Float = 0f, alpha: Float = 1f) {
        paint.style = if (stroke == 0f) Paint.Style.FILL else Paint.Style.STROKE
        paint.color = color
        paint.alpha = (opacity * alpha * Color.alpha(color) / 255f).toInt()
        paint.strokeWidth = stroke
    }

    private inline fun Canvas.at(x: Float, y: Float, scale: Float, angle: Float = 0f, body: Canvas.() -> Unit) {
        val count = save()
        translate(x, y); rotate(angle); scale(scale, scale)
        body()
        restoreToCount(count)
    }

    private fun Canvas.label(value: String, x: Float, y: Float, size: Float, color: Int, limit: Float) {
        pen(color)
        paint.textSize = size
        val measured = paint.measureText(value)
        if (measured > limit) paint.textSize *= limit / measured
        drawText(value, x, y - (paint.ascent() + paint.descent()) / 2f, paint)
    }

    private fun Canvas.percent(x: Float, y: Float, k: Float) {
        label(digits, x, y, 56f * k * config.textScale / 100f, batteryColor, 71f * k)
    }

    private fun Canvas.flash(x: Float, y: Float, k: Float) = at(x, y, k) {
        pen(batteryColor); drawPath(bolt, paint)
    }

    private fun Canvas.network(x: Float, y: Float, k: Float, angle: Float = 0f) {
        val strength = state.radio.wifi
        if (strength == null) {
            label(state.radio.network, x, y, 50f * k, tint, 68f * k)
            return
        }
        at(x, y, k * config.wifiScale / 100f, angle) {
            for (i in 0..2) {
                val r = 43f - i * 13f
                pen(tint, 8.6f * weight, if (strength >= 4 - i) 1f else .2f)
                drawArc(-r, 21f - r, r, 21f + r, 218f, 104f, false, paint)
            }
            pen(tint, alpha = if (strength > 0) 1f else .2f)
            drawCircle(0f, 18f, 6.4f, paint)
        }
    }

    private fun Canvas.signal(x: Float, y: Float, k: Float, angle: Float = 0f, curved: Boolean = false) {
        val first = rows.first ?: return
        val radius = (if (dual) 4.55f else 5.45f) * sqrt(weight)
        at(x, y, k, angle) {
            for (row in 0..(if (dual) 1 else 0)) {
                val strength = if (row == 0) first else rows.second ?: 0
                val cy = if (dual) (row - .5f) * 11.8f else 0f
                for (i in 0..3) {
                    pen(tint, alpha = if (i < strength) 1f else .23f)
                    val offset = if (!curved) 0f else if (i == 0 || i == 3) -4f else 1f
                    drawCircle((i - 1.5f) * 14f, cy + offset, radius, paint)
                }
            }
        }
    }

    private fun Canvas.topLabel() {
        val center = designWidth / 2f
        val inside = if (config.swap) designWidth - 60f else 60f
        val slide = ((drop - .4f) / .6f).coerceIn(0f, 1f)
        val cx = center + (inside - center) * slide
        val cy = 10.5f + ((if (dual) 48f else 51f) - 10.5f) * drop
        if (config.numbers) {
            val limit = when { charging -> 34f; digits.length == 3 -> 45f; else -> 38f }
            val size = if (capsule) 28f + 18f * slide else 26f
            label(digits, cx + if (charging) 6f + 3f * slide else 0f, cy,
                size * config.textScale / 100f, batteryColor, limit + 23f * slide)
        }
        if (charging) flash(if (config.numbers) cx - 17f - 12f * slide else cx, cy, .37f + .24f * slide)
    }

    private fun capsule(canvas: Canvas) = with(canvas) {
        signal(designWidth / 2f, if (dual) 87f else 92f, 1f)
        val y = if (dual) 48f else 51f
        if (options.showTime || options.batteryInside) {
            if (options.showTime && drop < .3f) {
                val timeWidth = designWidth - 104f
                val timeCenter = 21f + timeWidth / 2f
                val alpha = ((1f - drop / .3f) * 255).toInt()
                val ink = (tint and 0x00FFFFFF) or (alpha shl 24)
                label(time, if (config.swap) designWidth - timeCenter else timeCenter, y, 36f, ink, timeWidth)
            }
            val distance = 44f + 6f * drop
            network(if (config.swap) distance else designWidth - distance, y, .64f + .10f * drop)
        } else {
            network(designWidth / 2f, y, .87f)
        }
    }

    private fun crescent(canvas: Canvas, charging: Boolean) = with(canvas) {
        signal(if (dual) 81f else 80f, if (dual) 35f else 34f, .62f, -40f)
        network(63f, 19.5f, .5f, -40f)
        if (config.numbers) percent(if (charging) 47f else 44f, 57f, if (charging) .56f else .65f)
        if (charging) flash(if (config.numbers) 23f else 45f, 54f, if (config.numbers) .41f else .98f)
    }

    private fun ring(canvas: Canvas) = with(canvas) {
        signal(50f, if (dual) 86f else 91f, if (dual) .92f else 1f, curved = true)
        val y = if (dual) 48f else 51f
        // Keep the outer Wi-Fi arc inside the ring, even at maximum stroke width.
        val k = if (state.radio.wifi == null) .82f else min(.94f, 98f / config.wifiScale)
        network(50f, y, k)
    }

    companion object { const val DROP_MS = 300 }

    override fun setAlpha(alpha: Int) { opacity = alpha; invalidateSelf() }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter; invalidateSelf() }
    @Deprecated("Drawable opacity") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
