package com.hyperlyric.status.customclock.renderer

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Build
import com.hyperlyric.status.customclock.model.CharTintTarget
import com.hyperlyric.status.customclock.model.ClockAnchor
import com.hyperlyric.status.customclock.model.ClockBox
import com.hyperlyric.status.customclock.model.ClockNodeType
import com.hyperlyric.status.customclock.model.ClockReadings
import com.hyperlyric.status.customclock.model.CompiledClockConfig
import com.hyperlyric.status.customclock.model.CompiledClockLayer
import com.hyperlyric.status.customclock.model.CustomClockFormatter
import com.hyperlyric.status.customclock.model.ResolvedColor
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal const val AUTO_WIDTH_EDGE_PAD_DP = 0.75f

/** Keep a manually vacated leading edge, but never reserve the old trailing space when
 * shortening a row. Text, pill and anchor geometry have already been measured in pixels. */
internal fun clockSlotBounds(left: Float, right: Float, dx: Float, align: ClockAnchor): ClosedFloatingPointRange<Float> {
    val start = if (align == ClockAnchor.RIGHT || dx <= 0f) left else left - dx
    val end = if (align == ClockAnchor.LEFT || dx >= 0f) right else right - dx
    return start..end
}

internal data class ClockStageMetrics(val boxes: List<ClockBox>, val width: Float, val origin: Float)

internal sealed class MeasuredClockBlock(val width: Float, val height: Float)

internal fun computeAutoClockWidthPx(
    contentMinX: Float,
    contentMaxX: Float,
    edgePadPx: Float
): Int = ceil((contentMaxX - contentMinX).coerceAtLeast(0f) + edgePadPx * 2f).toInt().coerceAtLeast(1)

internal fun resolveClockOriginX(
    left: Float,
    width: Float,
    align: ClockAnchor,
    autoWidth: Boolean,
    contentMinX: Float,
    contentMaxX: Float,
    edgePadPx: Float
): Float {
    if (!autoWidth) {
        return when (align) {
            ClockAnchor.LEFT -> left
            ClockAnchor.CENTER -> left + width / 2f
            ClockAnchor.RIGHT -> left + width
        }
    }
    val contentW = (contentMaxX - contentMinX).coerceAtLeast(0f)
    return when (align) {
        ClockAnchor.LEFT -> left + edgePadPx - contentMinX
        ClockAnchor.CENTER -> left + (width - contentW) / 2f - contentMinX
        ClockAnchor.RIGHT -> left + width - edgePadPx - contentMaxX
    }
}

/** Lightweight Canvas renderer shared by the SystemUI MiuiClock hook and in-app previews. */
class CustomClockDrawable : Drawable() {
    var config: CompiledClockConfig = CompiledClockConfig(ClockAnchor.LEFT, 72f, 1f, emptyList(), autoWidth = true)
    var readings: ClockReadings = ClockReadings.EMPTY
    var systemTintColor: Int = Color.WHITE
    var density: Float = 2.75f
    var nowMsProvider: () -> Long = System::currentTimeMillis

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        fontFeatureSettings = "tnum"
        textAlign = Paint.Align.LEFT
    }
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val chartPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val pillRect = RectF()
    private val typefaceCache = HashMap<Int, Typeface>(12)
    private val calendar = Calendar.getInstance()

    private class TextRun(
        val text: String,
        val width: Float,
        val sizePx: Float,
        val typeface: Typeface,
        val baselineOffset: Float,
        val color: ResolvedColor
    )

    private class MeasuredText(
        val lines: List<Pair<List<TextRun>, Float>>,
        maxLineW: Float,
        val lineHeight: Float
    ) : MeasuredClockBlock(maxLineW, lineHeight * lines.size)

    private class MeasuredLayer(
        val layer: CompiledClockLayer,
        val block: MeasuredClockBlock,
        val relBlockLeft: Float
    )

    private val scenes = ClockSceneCache(::measureContent, ::layoutScene)

    private class MeasuredScene(
        val layers: List<MeasuredLayer>,
        val minX: Float,
        val maxX: Float
    )

    private fun typefaceFor(weight: Int): Typeface {
        val w = (weight / 50 * 50).coerceIn(300, 900)
        return typefaceCache.getOrPut(w) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                Typeface.create(Typeface.DEFAULT, w, false)
            } else {
                if (w >= 650) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
        }
    }

    private fun measureScene(d: Float, nowMs: Long): MeasuredScene =
        scenes.get(config, d, nowMs, TimeZone.getDefault(), readings)

    private fun measureContent(
        config: CompiledClockConfig, d: Float, nowMs: Long, zone: TimeZone, readings: ClockReadings
    ): List<MeasuredClockBlock?> {
        calendar.timeZone = zone
        calendar.timeInMillis = nowMs
        val scale = config.scale
        return config.layers.map { layer ->
            if (!layer.isVisible(readings)) return@map null
            val hot = layer.hotColor(readings)
            val chart = layer.chart
            if (chart != null) {
                return@map MeasuredClockChart(chart, layer.type, readings, d * scale, hot ?: layer.baseColor)
            }
            val rawText = CustomClockFormatter.formatLayer(layer, calendar, readings)
            if (rawText.isBlank()) return@map null

            val lines = rawText.split('\n')
            val baseSizePx = layer.sizeDp * d * scale
            val baseTypeface = typefaceFor(layer.weight)
            val first = layer.firstChar
            val firstCount = if (first != null) first.count.coerceAtLeast(0) else 0
            val totalVisChars = rawText.count { it != '\n' }

            val measuredLines = ArrayList<Pair<List<TextRun>, Float>>(lines.size)
            var maxLineW = 0f
            var visIndex = 0
            for (line in lines) {
                val runs = ArrayList<TextRun>(line.length)
                var lineW = 0f
                var i = 0
                while (i < line.length) {
                    val cp = line.codePointAt(i)
                    val chStr = String(Character.toChars(cp))
                    var matchedColor: ResolvedColor? = null
                    var sizePx = baseSizePx
                    var tf = baseTypeface

                    for (tint in layer.charTints) {
                        val hit = when (tint.target) {
                            CharTintTarget.COLON -> chStr == ":" || chStr == "："
                            CharTintTarget.LAST1 -> visIndex == totalVisChars - 1
                            CharTintTarget.LAST2 -> visIndex >= totalVisChars - 2
                        }
                        if (hit) matchedColor = tint.color
                    }
                    if (matchedColor == null && first != null && visIndex < firstCount) {
                        matchedColor = first.color
                        sizePx = baseSizePx * first.scale
                        tf = typefaceFor(first.weight)
                    }

                    textPaint.shader = null
                    textPaint.textSize = sizePx
                    textPaint.typeface = tf
                    textPaint.letterSpacing = if (sizePx > 0f) (layer.letterSpacing * d * scale) / sizePx else 0f
                    val cw = textPaint.measureText(chStr)
                    val baselineOffset = (textPaint.ascent() + textPaint.descent()) / 2f
                    runs.add(TextRun(chStr, cw, sizePx, tf, baselineOffset, hot ?: matchedColor ?: layer.baseColor))
                    lineW += cw
                    visIndex++
                    i += Character.charCount(cp)
                }
                if (lineW > maxLineW) maxLineW = lineW
                measuredLines.add(runs to lineW)
            }

            MeasuredText(measuredLines, maxLineW, baseSizePx * 1.08f)
        }
    }

    private fun layoutScene(config: CompiledClockConfig, d: Float, content: List<MeasuredClockBlock?>): MeasuredScene {
        val scale = config.scale
        val measured = ArrayList<MeasuredLayer>(config.layers.size)
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY

        for ((index, layer) in config.layers.withIndex()) {
            val block = content[index] ?: continue
            val relAnchorX = layer.oxDp * d * scale
            val relBlockLeft = when (layer.anchor) {
                ClockAnchor.LEFT -> relAnchorX
                ClockAnchor.CENTER -> relAnchorX - block.width / 2f
                ClockAnchor.RIGHT -> relAnchorX - block.width
            }
            val pillPadX = (layer.pill?.padXDp ?: 0f) * d * scale
            val left = relBlockLeft - pillPadX
            val right = relBlockLeft + block.width + pillPadX
            if (config.autoWidth && layer.restXDp != null) {
                val slot = clockSlotBounds(left, right, (layer.oxDp - layer.restXDp) * d * scale, config.align)
                minX = min(minX, slot.start)
                maxX = max(maxX, slot.endInclusive)
            } else {
                minX = min(minX, left)
                maxX = max(maxX, right)
            }

            measured.add(MeasuredLayer(layer, block, relBlockLeft))
        }

        if (measured.isEmpty()) return MeasuredScene(emptyList(), 0f, 0f)
        return MeasuredScene(measured, minX, maxX)
    }

    /** Hit targets include only visible layers. Resolve their origin from the same slot as drawInto. */
    internal fun stageMetrics(dens: Float, nowMs: Long): ClockStageMetrics {
        val d = dens.coerceAtLeast(1f)
        val unit = d * config.scale
        val scene = measureScene(d, nowMs)
        val width = desiredWidthPx(d, scene).toFloat()
        val origin = resolveClockOriginX(-width / 2f, width, config.align, config.autoWidth,
            scene.minX, scene.maxX, AUTO_WIDTH_EDGE_PAD_DP * d)
        val boxes = scene.layers.map { measured ->
            val layer = measured.layer
            val padX = layer.pill?.padXDp ?: 0f
            val halfHeight = measured.block.height / (2f * unit) + (layer.pill?.padYDp ?: 0f)
            ClockBox(
                layer.nodeId, measured.relBlockLeft / unit - padX, layer.oyDp - halfHeight,
                (measured.relBlockLeft + measured.block.width) / unit + padX, layer.oyDp + halfHeight
            )
        }
        return ClockStageMetrics(boxes, width, origin)
    }

    /** Exact layout width in pixels, including any intentional horizontal inset. */
    fun desiredWidthPx(dens: Float = density, nowMs: Long = nowMsProvider()): Int {
        val d = dens.coerceAtLeast(1f)
        return desiredWidthPx(d, if (config.autoWidth) measureScene(d, nowMs) else null)
    }

    /** The native status clock keeps its original width when every layer is hidden or blank. */
    internal fun replacementWidthPx(nowMs: Long): Int? {
        if (!config.hasDisplayContent) return null
        val d = density.coerceAtLeast(1f)
        val scene = measureScene(d, nowMs)
        return if (scene.layers.isEmpty()) null else desiredWidthPx(d, scene)
    }

    private fun desiredWidthPx(d: Float, scene: MeasuredScene?): Int {
        if (scene == null || !config.autoWidth) {
            return (config.widthDp * config.scale * d).roundToInt().coerceAtLeast(1)
        }
        if (scene.layers.isEmpty()) {
            return (12f * d).roundToInt().coerceAtLeast(1)
        }
        return computeAutoClockWidthPx(scene.minX, scene.maxX, AUTO_WIDTH_EDGE_PAD_DP * d)
    }

    fun desiredWidthDp(dens: Float = density, nowMs: Long = nowMsProvider()): Float {
        val d = dens.coerceAtLeast(1f)
        return desiredWidthPx(d, nowMs) / d
    }

    override fun getIntrinsicWidth(): Int = desiredWidthPx()

    override fun getIntrinsicHeight(): Int = (28f * density).roundToInt().coerceAtLeast(1)

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        drawInto(canvas, b.left.toFloat(), b.top.toFloat(), b.width().toFloat(), b.height().toFloat())
    }

    /** Apply a transient transform inside the saved canvas and return the blueprint opacity. */
    internal fun interface Transition {
        fun apply(canvas: Canvas, timeX: Float, timeY: Float, timeWidth: Float, textPx: Float): Float
    }

    fun drawInto(
        canvas: Canvas,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        nowMs: Long = nowMsProvider()
    ) {
        drawInto(canvas, left, top, width, height, nowMs, null)
    }

    internal fun drawInto(
        canvas: Canvas,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        nowMs: Long,
        transition: Transition?
    ): Boolean {
        if (!config.hasDisplayContent) return false
        val d = density.coerceAtLeast(1f)
        val scene = measureScene(d, nowMs)
        if (scene.layers.isEmpty()) return false

        val scale = config.scale
        val centerY = top + height / 2f
        val edgePadPx = AUTO_WIDTH_EDGE_PAD_DP * d
        val originX = resolveClockOriginX(
            left = left,
            width = width,
            align = config.align,
            autoWidth = config.autoWidth,
            contentMinX = scene.minX,
            contentMaxX = scene.maxX,
            edgePadPx = edgePadPx
        )

        val save = canvas.save()
        try {
            val opacity = if (transition == null) 1f else {
                // Measure every layer at its final position, including the fading date and
                // weekday. Their width must not shift the time midway through the handoff.
                val time = scene.layers.firstOrNull { it.layer.type == ClockNodeType.TIME }
                if (time == null) {
                    transition.apply(canvas, left + width / 2f, centerY, 0f, 0f)
                } else {
                    transition.apply(
                        canvas, originX + time.relBlockLeft + time.block.width / 2f,
                        centerY + time.layer.oyDp * d * scale, time.block.width, time.layer.sizeDp * d * scale
                    )
                }
            }
            for (ml in scene.layers) {
                val layer = ml.layer
                val block = ml.block
                val alphaByte = (layer.opacity.coerceIn(0f, 1f) * opacity * 255f).roundToInt()
                val blockLeft = originX + ml.relBlockLeft
                val blockCenterY = centerY + layer.oyDp * d * scale
                val blockTop = blockCenterY - block.height / 2f

                layer.pill?.let { pill ->
                    val px = pill.padXDp * d * scale
                    val py = pill.padYDp * d * scale
                    val rad = pill.radiusDp * d * scale
                    pillRect.set(
                        blockLeft - px,
                        blockTop - py,
                        blockLeft + block.width + px,
                        blockTop + block.height + py
                    )
                    applyFill(bgPaint, pill.bgColor, pillRect.left, pillRect.right, alphaByte)
                    canvas.drawRoundRect(pillRect, rad, rad, bgPaint)
                }

                if (block is MeasuredClockChart) {
                    val local = canvas.save()
                    canvas.translate(blockLeft, blockTop)
                    applyFill(bgPaint, block.track, 0f, block.width, alphaByte)
                    applyFill(chartPaint, block.color, 0f, block.width, alphaByte)
                    block.draw(canvas, bgPaint, chartPaint)
                    canvas.restoreToCount(local)
                    continue
                }
                if (block !is MeasuredText) continue
                for ((li, linePair) in block.lines.withIndex()) {
                    val (runs, lineW) = linePair
                    var x = when (layer.anchor) {
                        ClockAnchor.LEFT -> blockLeft
                        ClockAnchor.CENTER -> blockLeft + (block.width - lineW) / 2f
                        ClockAnchor.RIGHT -> blockLeft + (block.width - lineW)
                    }
                    val rowCenterY = blockTop + li * block.lineHeight + block.lineHeight / 2f
                    for (run in runs) {
                        textPaint.textSize = run.sizePx
                        textPaint.typeface = run.typeface
                        textPaint.letterSpacing = if (run.sizePx > 0f) (layer.letterSpacing * d * scale) / run.sizePx else 0f
                        val gradStart = if (run.color is ResolvedColor.Gradient) blockLeft else x
                        val gradEnd = if (run.color is ResolvedColor.Gradient) max(blockLeft + 1f, blockLeft + block.width) else x + run.width
                        applyFill(textPaint, run.color, gradStart, gradEnd, alphaByte)
                        canvas.drawText(run.text, x, rowCenterY - run.baselineOffset, textPaint)
                        x += run.width
                    }
                }
            }
        } finally {
            textPaint.shader = null
            bgPaint.shader = null
            chartPaint.shader = null
            canvas.restoreToCount(save)
        }
        return true
    }

    private fun applyFill(paint: Paint, color: ResolvedColor, startX: Float, endX: Float, alphaByte: Int) {
        when (color) {
            ResolvedColor.SystemTint -> {
                paint.shader = null
                paint.color = withAlpha(systemTintColor, alphaByte)
            }
            is ResolvedColor.Solid -> {
                paint.shader = null
                paint.color = withAlpha(color.argb, alphaByte)
            }
            is ResolvedColor.Gradient -> {
                paint.color = Color.WHITE
                paint.alpha = alphaByte
                paint.shader = LinearGradient(
                    startX,
                    0f,
                    max(startX + 1f, endX),
                    0f,
                    color.startArgb,
                    color.endArgb,
                    Shader.TileMode.CLAMP
                )
            }
        }
    }

    private fun withAlpha(argb: Int, alphaByte: Int): Int {
        val baseA = Color.alpha(argb)
        val finalA = ((baseA * alphaByte) / 255).coerceIn(0, 255)
        return (argb and 0x00FFFFFF) or (finalA shl 24)
    }

    override fun setAlpha(alpha: Int) {
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        textPaint.colorFilter = colorFilter
        bgPaint.colorFilter = colorFilter
        chartPaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
