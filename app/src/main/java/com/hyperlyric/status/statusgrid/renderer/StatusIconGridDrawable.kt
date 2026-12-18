package com.hyperlyric.status.statusgrid.renderer

import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.util.SparseArray
import com.hyperlyric.status.notifgrid.model.NotifGridMode
import com.hyperlyric.status.statusgrid.hook.StatusIconGridPlan
import com.hyperlyric.status.statusgrid.model.StatusIconGridConfig
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Lightweight zero-child overlay Drawable for right-side 2x2 ("four-in-one") system status icons.
 * Mounted on MiuiStatusIconContainer.overlay so it never inserts foreign Views into
 * MiuiStatusIconContainer (which casts every child to StatusIconDisplayable) and never fights Folme.
 */
internal class StatusIconGridDrawable(private val density: Float) : Drawable() {

    data class IconItem(
        val slot: String,
        val drawable: Drawable,
        val colorFilter: ColorFilter? = null,
        val tintList: ColorStateList? = null,
        val isMonochrome: Boolean = true
    )

    private var config: StatusIconGridConfig = StatusIconGridConfig()
    private var icons: List<IconItem> = emptyList()
    private var plan: StatusIconGridPlan = StatusIconGridPlan()
    private var tintColor: Int = Color.WHITE
    private var opacity: Int = 255
    private var badgeLabel: String = ""

    private val pillFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val pillStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.85f * density
    }
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }

    private val tempRectF = RectF()
    private val savedBounds = Rect()
    private val badgeMetrics = Paint.FontMetrics()
    private val tintFilters = SparseArray<PorterDuffColorFilter>()

    init {
        updateTintPaints()
    }

    fun update(
        newIcons: List<IconItem>,
        newConfig: StatusIconGridConfig,
        newPlan: StatusIconGridPlan,
        foreground: Int
    ): Boolean {
        val nextTint = if (foreground != 0) foreground else tintColor
        val sameIcons = icons.size == newIcons.size && icons.indices.all { i ->
            val a = icons[i]
            val b = newIcons[i]
            a.slot == b.slot &&
                a.drawable === b.drawable &&
                a.colorFilter == b.colorFilter &&
                a.tintList == b.tintList &&
                a.isMonochrome == b.isMonochrome
        }
        if (sameIcons && config == newConfig && plan == newPlan && tintColor == nextTint) {
            return false
        }
        icons = newIcons
        config = newConfig
        plan = newPlan
        if (tintColor != nextTint) {
            tintColor = nextTint
            updateTintPaints()
        }
        badgeLabel = if (plan.overflowCount > 0) {
            if (plan.overflowCount > 9) "9+" else "+${plan.overflowCount}"
        } else {
            ""
        }
        invalidateSelf()
        return true
    }

    private fun updateTintPaints() {
        val r = Color.red(tintColor)
        val g = Color.green(tintColor)
        val b = Color.blue(tintColor)
        val luma = 0.299f * r + 0.587f * g + 0.114f * b
        val isLightInk = luma > 128f
        if (isLightInk) {
            pillFillPaint.color = Color.argb(38, 255, 255, 255)
            pillStrokePaint.color = Color.argb(64, 255, 255, 255)
            badgeBgPaint.color = Color.argb(56, 255, 255, 255)
            badgeTextPaint.color = Color.WHITE
        } else {
            pillFillPaint.color = Color.argb(26, 0, 0, 0)
            pillStrokePaint.color = Color.argb(48, 0, 0, 0)
            badgeBgPaint.color = Color.argb(38, 0, 0, 0)
            badgeTextPaint.color = Color.argb(235, 20, 20, 24)
        }
        ensureTintFilter(tintColor)
    }

    private fun ensureTintFilter(color: Int): PorterDuffColorFilter {
        var cached = tintFilters.get(color)
        if (cached == null) {
            cached = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
            tintFilters.put(color, cached)
        }
        return cached
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty || icons.isEmpty() || plan.clusters <= 0) return

        val saveRoot = canvas.save()
        canvas.translate(b.left.toFloat(), b.top.toFloat())
        try {
            val centerY = b.height() / 2f
            if (plan.singleFullIcon) {
                val size = min(b.width(), b.height()).toFloat().coerceAtMost(15.5f * density)
                val x = (b.width() - size) / 2f
                val y = centerY - size / 2f
                drawIconItem(canvas, icons[0], x, y, size)
                return
            }

            val usePill = config.mode == NotifGridMode.PILL_2X2
            val isSingleCompactRow = icons.size == 2 && config.compactTwoIcons && plan.clusters == 1
            var cursorX = 0f
            var iconCursor = 0

            for (g in 0 until plan.clusters) {
                val clusterTop = centerY - plan.clusterHeightPx / 2f
                if (usePill) {
                    val radius = 5.5f * density
                    tempRectF.set(cursorX, clusterTop, cursorX + plan.clusterWidthPx, clusterTop + plan.clusterHeightPx)
                    canvas.drawRoundRect(tempRectF, radius, radius, pillFillPaint)
                    canvas.drawRoundRect(tempRectF, radius, radius, pillStrokePaint)
                }

                val isLastCluster = g == plan.clusters - 1
                val cellsToDrawIcons = if (isLastCluster && plan.useSingleCellOverflow) 3 else 4
                val innerLeft = cursorX + plan.pillPadH
                val innerTop = clusterTop + plan.pillPadV

                for (cell in 0 until cellsToDrawIcons) {
                    if (iconCursor >= icons.size) break
                    val col = cell % 2
                    val row = if (isSingleCompactRow) 0 else (cell / 2)
                    val x = innerLeft + col * (plan.miniPx + plan.cellGapPx)
                    val y = innerTop + row * (plan.miniPx + plan.cellGapPx)
                    drawIconItem(canvas, icons[iconCursor], x, y, plan.miniPx)
                    iconCursor++
                }

                if (isLastCluster && plan.useSingleCellOverflow && plan.overflowCount > 0) {
                    val x = innerLeft + (plan.miniPx + plan.cellGapPx)
                    val y = innerTop + (plan.miniPx + plan.cellGapPx)
                    val r = plan.miniPx * 0.28f
                    tempRectF.set(x, y, x + plan.miniPx, y + plan.miniPx)
                    canvas.drawRoundRect(tempRectF, r, r, badgeBgPaint)
                    badgeTextPaint.textSize = plan.miniPx * 0.66f
                    badgeTextPaint.getFontMetrics(badgeMetrics)
                    val baseline = y + (plan.miniPx - badgeMetrics.bottom - badgeMetrics.top) / 2f
                    canvas.drawText(badgeLabel, x + plan.miniPx / 2f, baseline, badgeTextPaint)
                }

                cursorX += plan.clusterWidthPx
                if (g < plan.clusters - 1) {
                    cursorX += plan.groupGapPx
                }
            }

            if (!plan.useSingleCellOverflow && plan.overflowCount > 0 && plan.overflowBadgeW > 0f) {
                val badgeGap = plan.groupGapPx * 0.7f
                cursorX += badgeGap
                val badgeH = 13.5f * density
                val top = centerY - badgeH / 2f
                badgeTextPaint.textSize = 8.2f * density
                val textW = badgeTextPaint.measureText(badgeLabel)
                val maxBadgeW = (plan.overflowBadgeW - badgeGap).coerceAtLeast(14f * density)
                val pillW = (textW + 5.5f * density)
                    .coerceIn(14f * density, maxBadgeW)
                tempRectF.set(cursorX, top, cursorX + pillW, top + badgeH)
                canvas.drawRoundRect(tempRectF, badgeH / 2f, badgeH / 2f, badgeBgPaint)
                badgeTextPaint.getFontMetrics(badgeMetrics)
                val baseline = top + (badgeH - badgeMetrics.bottom - badgeMetrics.top) / 2f
                canvas.drawText(badgeLabel, cursorX + pillW / 2f, baseline, badgeTextPaint)
            }
        } finally {
            canvas.restoreToCount(saveRoot)
        }
    }

    private fun drawIconItem(canvas: Canvas, item: IconItem, left: Float, top: Float, cellSizePx: Float) {
        val d = item.drawable
        val cellInt = ceil(cellSizePx).toInt().coerceAtLeast(1)

        // Preserve original Drawable aspect ratio (fitCenter) so wide status icons like HD/VoLTE/VPN
        // stay crisp instead of getting squashed into a square.
        val iw = d.intrinsicWidth
        val ih = d.intrinsicHeight
        val drawW: Int
        val drawH: Int
        if (iw > 0 && ih > 0 && iw != ih) {
            val scale = min(cellSizePx / iw.toFloat(), cellSizePx / ih.toFloat())
            drawW = (iw * scale).roundToInt().coerceIn(1, cellInt)
            drawH = (ih * scale).roundToInt().coerceIn(1, cellInt)
        } else {
            drawW = cellInt
            drawH = cellInt
        }
        val dx = left + (cellSizePx - drawW) / 2f
        val dy = top + (cellSizePx - drawH) / 2f

        savedBounds.set(d.bounds)
        val oldAlpha = d.alpha
        val oldFilter = d.colorFilter

        val saveCount = canvas.save()
        try {
            canvas.translate(dx, dy)
            d.setBounds(0, 0, drawW, drawH)
            d.alpha = opacity
            when {
                item.isMonochrome -> d.colorFilter = ensureTintFilter(tintColor)
                item.colorFilter != null -> d.colorFilter = item.colorFilter
                item.tintList != null && item.tintList.defaultColor != 0 ->
                    d.colorFilter = ensureTintFilter(item.tintList.defaultColor)
            }
            d.draw(canvas)
        } catch (_: Throwable) {
        } finally {
            d.bounds = savedBounds
            d.alpha = oldAlpha
            d.colorFilter = oldFilter
            canvas.restoreToCount(saveCount)
        }
    }

    override fun setAlpha(alpha: Int) {
        if (opacity == alpha) return
        opacity = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Drawable opacity")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
