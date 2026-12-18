package com.hyperlyric.status.notifgrid.renderer

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.util.SparseArray
import android.view.View
import com.hyperlyric.status.notifgrid.model.NotifGridConfig
import com.hyperlyric.status.notifgrid.model.NotifGridMode
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Native zero-XML 2x2 ("four-in-one") notification icon cluster view.
 * Renders real StatusBarIconView drawables cleanly inside com.android.systemui's
 * @id/notification_icon_area without fighting MIUI Folme animations or IconState layouts.
 */
class NotifGridClusterView(context: Context) : View(context) {

    data class IconItem(
        val drawable: Drawable,
        val colorFilter: ColorFilter? = null,
        val tintList: ColorStateList? = null,
        val isMonochrome: Boolean = false
    )

    private val density = resources.displayMetrics.density
    private var config: NotifGridConfig = NotifGridConfig()
    private var icons: List<IconItem> = emptyList()
    private var tintColor: Int = Color.WHITE
    private var maxAvailableWidthPx: Int = Int.MAX_VALUE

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
    private val clipPath = Path()
    private val savedBounds = Rect()
    private val badgeMetrics = Paint.FontMetrics()
    private val tintFilters = SparseArray<PorterDuffColorFilter>()
    private var drawPlan = LayoutPlan()
    private var badgeLabel = ""

    private var lastRenderedGroupCount: Int = 0
    private var lastRenderedWidthPx: Int = 0

    init {
        isClickable = false
        isFocusable = false
        updateTintPaints()
    }

    fun applyConfig(newConfig: NotifGridConfig) {
        if (config == newConfig) return
        config = newConfig
        requestLayout()
        invalidate()
    }

    fun setTintColor(color: Int) {
        if (color == 0 || tintColor == color) return
        tintColor = color
        updateTintPaints()
        invalidate()
    }

    fun setMaxAvailableWidthPx(maxWidthPx: Int) {
        val safe = maxWidthPx.coerceAtLeast(0)
        if (maxAvailableWidthPx != safe) {
            maxAvailableWidthPx = safe
            requestLayout()
            invalidate()
        }
    }

    fun setIcons(newIcons: List<IconItem>) {
        val sizeChanged = icons.size != newIcons.size
        if (!sizeChanged && icons.indices.all { i ->
                val old = icons[i]
                val next = newIcons[i]
                old.drawable === next.drawable && old.colorFilter == next.colorFilter &&
                    old.tintList == next.tintList && old.isMonochrome == next.isMonochrome
            }) return

        icons = newIcons
        // Prime every tint used by this snapshot outside onDraw. Discard historical theme colors.
        if (tintFilters.size() > 32) tintFilters.clear()
        for (item in icons) {
            if (item.colorFilter != null) continue
            val color = item.tintList?.defaultColor ?: continue
            if (color != 0 && tintFilters.get(color) == null) {
                tintFilters.put(color, PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN))
            }
        }
        if (sizeChanged) requestLayout()
        invalidate()
    }

    internal val iconSnapshot: List<IconItem> get() = icons

    fun getIconCount(): Int = icons.size

    fun getMeasuredContentWidthPx(): Int = computeDesiredWidthPx(maxAvailableWidthPx)

    private var summaryCount = -1
    private var summaryWidth = -1
    private var summaryGroups = -1
    private var summary = ""

    fun getDebugSummary(): String {
        val n = icons.size
        if (!config.enabled) return "已关闭（系统原生平铺）"
        if (n == 0) return "已接管 · 当前无通知"
        if (n == summaryCount && lastRenderedWidthPx == summaryWidth && lastRenderedGroupCount == summaryGroups) {
            return summary
        }
        summaryCount = n
        summaryWidth = lastRenderedWidthPx
        summaryGroups = lastRenderedGroupCount
        val wDp = (lastRenderedWidthPx / density).roundToInt()
        summary = "已接管 · $n 个通知 -> ${lastRenderedGroupCount} 组 (约 ${wDp}dp)"
        return summary
    }

    private fun updateTintPaints() {
        val luminance = (0.299 * Color.red(tintColor) + 0.587 * Color.green(tintColor) + 0.114 * Color.blue(tintColor)) / 255.0
        val isDarkTextOnLightBg = luminance < 0.5
        if (isDarkTextOnLightBg) {
            pillFillPaint.color = Color.argb(24, 15, 23, 42)
            pillStrokePaint.color = Color.argb(34, 15, 23, 42)
            badgeBgPaint.color = Color.argb(36, 15, 23, 42)
            badgeTextPaint.color = tintColor
        } else {
            pillFillPaint.color = Color.argb(36, 255, 255, 255)
            pillStrokePaint.color = Color.argb(46, 255, 255, 255)
            badgeBgPaint.color = Color.argb(56, 255, 255, 255)
            badgeTextPaint.color = tintColor
        }
    }

    private data class LayoutPlan(
        val singleNormalIcon: Boolean = false,
        val useSingleCellOverflow: Boolean = false,
        val visibleClusterCount: Int = 0,
        val overflowCount: Int = 0,
        val totalWidthPx: Int = 0,
        val clusterWidthPx: Float = 0f,
        val clusterHeightPx: Float = 0f,
        val miniPx: Float = 0f,
        val cellGapPx: Float = 0f,
        val groupGapPx: Float = 0f,
        val pillPadPx: Float = 0f,
        val overflowBadgeW: Float = 0f
    )

    private fun buildLayoutPlan(budgetPx: Int): LayoutPlan {
        val count = icons.size
        if (count == 0 || budgetPx <= 0) return LayoutPlan()

        val miniPx = config.miniIconSizeDp * density
        val cellGapPx = config.cellGapDp * density
        val groupGapPx = config.groupGapDp * density
        val usePill = config.mode == NotifGridMode.PILL_2X2 || config.mode == NotifGridMode.SINGLE_BADGE
        val pillPadPx = if (usePill) 2.2f * density else 0f

        // Smart hybrid mode: keep a single notification at full normal status-bar size
        if (config.mode == NotifGridMode.SMART_HYBRID && count == 1) {
            val normalPx = 15f * density
            val w = ceil(normalPx).toInt()
            return LayoutPlan(
                singleNormalIcon = true,
                visibleClusterCount = 1,
                totalWidthPx = min(w, budgetPx),
                clusterWidthPx = normalPx,
                clusterHeightPx = normalPx,
                miniPx = normalPx
            )
        }

        val clusterW = miniPx * 2f + cellGapPx + pillPadPx * 2f
        val clusterH = miniPx * 2f + cellGapPx + pillPadPx * 2f

        // Single-cluster +N mode (or tight space where only 1 cluster fits!)
        if (config.mode == NotifGridMode.SINGLE_BADGE) {
            val w = ceil(clusterW).toInt()
            return LayoutPlan(
                useSingleCellOverflow = count > 4,
                visibleClusterCount = 1,
                overflowCount = (count - 3).coerceAtLeast(0),
                totalWidthPx = min(w, budgetPx),
                clusterWidthPx = clusterW,
                clusterHeightPx = clusterH,
                miniPx = miniPx,
                cellGapPx = cellGapPx,
                groupGapPx = groupGapPx,
                pillPadPx = pillPadPx
            )
        }

        val maxGroupsByConfig = config.maxGroups.coerceIn(1, 3)
        val neededGroups = ((count + 3) / 4).coerceAtMost(maxGroupsByConfig)
        val overflowBadgeW = 19f * density

        // Fit as many groups as possible inside budgetPx (never overflowing into HyperIsland!)
        var fitGroups = neededGroups
        while (fitGroups > 1) {
            val shown = min(count, fitGroups * 4)
            val hasRem = count > shown
            val reqW = fitGroups * clusterW + (fitGroups - 1) * groupGapPx +
                if (hasRem) (groupGapPx + overflowBadgeW) else 0f
            if (reqW <= budgetPx + 1f) break
            fitGroups--
        }

        val shownCount = min(count, fitGroups * 4)
        val remaining = (count - shownCount).coerceAtLeast(0)

        // If even 1 group + trailing +N pill won't fit in tight width, fold +N into the 4th cell!
        if (fitGroups == 1 && remaining > 0 && (clusterW + groupGapPx + overflowBadgeW > budgetPx)) {
            return LayoutPlan(
                useSingleCellOverflow = true,
                visibleClusterCount = 1,
                overflowCount = count - 3,
                totalWidthPx = min(ceil(clusterW).toInt(), budgetPx),
                clusterWidthPx = clusterW,
                clusterHeightPx = clusterH,
                miniPx = miniPx,
                cellGapPx = cellGapPx,
                groupGapPx = groupGapPx,
                pillPadPx = pillPadPx
            )
        }

        val totalW = fitGroups * clusterW + (fitGroups - 1) * groupGapPx +
            if (remaining > 0) (groupGapPx + overflowBadgeW) else 0f

        return LayoutPlan(
            visibleClusterCount = fitGroups,
            overflowCount = remaining,
            totalWidthPx = min(ceil(totalW).toInt(), budgetPx),
            clusterWidthPx = clusterW,
            clusterHeightPx = clusterH,
            miniPx = miniPx,
            cellGapPx = cellGapPx,
            groupGapPx = groupGapPx,
            pillPadPx = pillPadPx,
            overflowBadgeW = overflowBadgeW
        )
    }

    private fun computeDesiredWidthPx(budgetPx: Int): Int {
        val pad = paddingLeft + paddingRight
        val innerBudget = if (budgetPx == Int.MAX_VALUE) Int.MAX_VALUE else (budgetPx - pad).coerceAtLeast(0)
        val plan = buildLayoutPlan(innerBudget)
        return if (plan.totalWidthPx <= 0) 0 else plan.totalWidthPx + pad
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val parentMode = MeasureSpec.getMode(widthMeasureSpec)
        val parentSize = MeasureSpec.getSize(widthMeasureSpec)
        val budget = when (parentMode) {
            MeasureSpec.EXACTLY, MeasureSpec.AT_MOST -> min(parentSize, maxAvailableWidthPx)
            else -> maxAvailableWidthPx
        }
        val desiredW = computeDesiredWidthPx(budget)
        val measuredW = if (parentMode == MeasureSpec.EXACTLY) parentSize else resolveSize(desiredW, widthMeasureSpec)
        val minH = ceil((config.miniIconSizeDp * 2f + config.cellGapDp + 6f) * density).toInt() + paddingTop + paddingBottom
        val measuredH = resolveSize(minH, heightMeasureSpec)
        setMeasuredDimension(measuredW, measuredH)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val innerW = (min(width, maxAvailableWidthPx) - paddingLeft - paddingRight).coerceAtLeast(0)
        drawPlan = buildLayoutPlan(innerW)
        val count = drawPlan.overflowCount
        badgeLabel = when {
            count <= 0 -> ""
            drawPlan.useSingleCellOverflow && count > 9 -> "9+"
            count > 99 -> "99+"
            else -> "+$count"
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (icons.isEmpty() || width <= 0 || height <= 0) {
            lastRenderedGroupCount = 0
            lastRenderedWidthPx = 0
            return
        }

        val plan = drawPlan
        lastRenderedGroupCount = plan.visibleClusterCount
        lastRenderedWidthPx = plan.totalWidthPx
        if (plan.visibleClusterCount <= 0 || plan.totalWidthPx <= 0) return

        val centerY = height / 2f
        val startX = paddingLeft.toFloat()

        // Smart hybrid single normal icon
        if (plan.singleNormalIcon) {
            val size = plan.miniPx
            val left = startX
            val top = centerY - size / 2f
            drawIconItem(canvas, icons[0], left, top, size)
            return
        }

        val usePill = config.mode == NotifGridMode.PILL_2X2 || config.mode == NotifGridMode.SINGLE_BADGE
        val pillRadius = 5f * density
        var cursorX = startX

        for (g in 0 until plan.visibleClusterCount) {
            val baseIdx = g * 4
            val isSingleCellMore = plan.useSingleCellOverflow && g == 0
            val chunkEnd = if (isSingleCellMore) min(3, icons.size) else min(baseIdx + 4, icons.size)
            val chunkCount = (chunkEnd - baseIdx).coerceAtLeast(0)
            val singleRow = !isSingleCellMore && config.compactTwoIcons && chunkCount in 1..2

            val actualClusterH = if (singleRow) {
                plan.miniPx + plan.pillPadPx * 2f
            } else {
                plan.clusterHeightPx
            }
            val clusterTop = centerY - actualClusterH / 2f

            if (usePill) {
                tempRectF.set(cursorX, clusterTop, cursorX + plan.clusterWidthPx, clusterTop + actualClusterH)
                canvas.drawRoundRect(tempRectF, pillRadius, pillRadius, pillFillPaint)
                canvas.drawRoundRect(tempRectF, pillRadius, pillRadius, pillStrokePaint)
            }

            val innerLeft = cursorX + plan.pillPadPx
            val innerTop = clusterTop + plan.pillPadPx

            for (slot in 0 until chunkCount) {
                val col = slot % 2
                val row = if (singleRow) 0 else (slot / 2)
                val x = innerLeft + col * (plan.miniPx + plan.cellGapPx)
                val y = innerTop + row * (plan.miniPx + plan.cellGapPx)
                drawIconItem(canvas, icons[baseIdx + slot], x, y, plan.miniPx)
            }

            // 4th cell "+N" badge in single-cluster overflow mode
            if (isSingleCellMore && plan.overflowCount > 0) {
                val x = innerLeft + (plan.miniPx + plan.cellGapPx)
                val y = innerTop + (plan.miniPx + plan.cellGapPx)
                val r = plan.miniPx * 0.28f
                tempRectF.set(x, y, x + plan.miniPx, y + plan.miniPx)
                canvas.drawRoundRect(tempRectF, r, r, badgeBgPaint)
                val label = badgeLabel
                badgeTextPaint.textSize = plan.miniPx * 0.66f
                val fm = badgeMetrics
                badgeTextPaint.getFontMetrics(fm)
                val baseline = y + (plan.miniPx - fm.bottom - fm.top) / 2f
                canvas.drawText(label, x + plan.miniPx / 2f, baseline, badgeTextPaint)
            }

            cursorX += plan.clusterWidthPx + plan.groupGapPx
        }

        // Trailing "+N" pill badge when multiple clusters overflow
        if (!plan.useSingleCellOverflow && plan.overflowCount > 0 && plan.overflowBadgeW > 0f) {
            val badgeH = 14f * density
            val top = centerY - badgeH / 2f
            val label = badgeLabel
            badgeTextPaint.textSize = 8.5f * density
            val textW = badgeTextPaint.measureText(label)
            val pillW = (textW + 7f * density).coerceAtLeast(16f * density).coerceAtMost(plan.overflowBadgeW + 6f * density)
            tempRectF.set(cursorX, top, cursorX + pillW, top + badgeH)
            canvas.drawRoundRect(tempRectF, badgeH / 2f, badgeH / 2f, badgeBgPaint)
            val fm = badgeMetrics
            badgeTextPaint.getFontMetrics(fm)
            val baseline = top + (badgeH - fm.bottom - fm.top) / 2f
            canvas.drawText(label, cursorX + pillW / 2f, baseline, badgeTextPaint)
        }
    }

    private fun drawIconItem(canvas: Canvas, item: IconItem, left: Float, top: Float, sizePx: Float) {
        val d = item.drawable
        val sizeInt = ceil(sizePx).toInt().coerceAtLeast(1)

        // Preserve original Drawable state completely so we never corrupt SystemUI's StatusBarIconView
        savedBounds.set(d.bounds)
        val oldAlpha = d.alpha
        val oldFilter = d.colorFilter

        val saveCount = canvas.save()
        try {
            canvas.translate(left, top)
            // Subtle rounded corner clip only for full-color app icons
            val isColorAppIcon = !item.isMonochrome && item.colorFilter == null && item.tintList == null
            if (isColorAppIcon) {
                val radius = sizePx * 0.24f
                clipPath.rewind()
                tempRectF.set(0f, 0f, sizePx, sizePx)
                clipPath.addRoundRect(tempRectF, radius, radius, Path.Direction.CW)
                canvas.clipPath(clipPath)
            }

            d.setBounds(0, 0, sizeInt, sizeInt)
            d.alpha = 255
            when {
                item.colorFilter != null -> d.colorFilter = item.colorFilter
                item.tintList != null -> {
                    val color = item.tintList.defaultColor
                    if (color != 0) {
                        d.colorFilter = tintFilters.get(color)
                    }
                }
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
}
