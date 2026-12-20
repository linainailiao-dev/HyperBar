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
import com.hyperlyric.status.common.systemui.NotificationGridSlot
import com.hyperlyric.status.notifgrid.model.NotifGridConfig
import com.hyperlyric.status.notifgrid.model.NotifGridLayout
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Native zero-XML 2x2 ("four-in-one") notification icon cluster view.
 * Renders real StatusBarIconView drawables cleanly inside com.android.systemui's
 * @id/notification_icon_area without fighting MIUI Folme animations or IconState layouts.
 */
class NotifGridClusterView(context: Context) : View(context), NotificationGridSlot {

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
    private var hasOrderedSlot = false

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
    private var geometry = NotifGridLayout(config, density, 0)
    private var drawPlan = geometry.plan(0)
    private var badgeLabel = ""

    private var lastRenderedGroupCount: Int = 0
    private var lastRenderedWidthPx: Int = 0

    // applyIconStates and the ordering hook can both run inside the parent layout.
    // Coalesce their changes and measure with the final slot after that traversal.
    private var layoutPosted = false
    private val deferredLayout = Runnable {
        layoutPosted = false
        if (isAttachedToWindow) requestLayout()
    }

    private fun requestGridLayout() {
        if (layoutPosted) return
        if (isInLayout) layoutPosted = post(deferredLayout)
        if (!layoutPosted) requestLayout()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(deferredLayout)
        layoutPosted = false
        super.onDetachedFromWindow()
    }

    init {
        isClickable = false
        isFocusable = false
        updateTintPaints()
    }

    fun applyConfig(newConfig: NotifGridConfig) {
        if (config == newConfig) return
        config = newConfig
        geometry = NotifGridLayout(config, density, icons.size)
        updateDrawPlan()
        requestGridLayout()
        invalidate()
    }

    fun setTintColor(color: Int) {
        if (color == 0 || tintColor == color) return
        tintColor = color
        updateTintPaints()
        invalidate()
    }

    fun setMaxAvailableWidthPx(maxWidthPx: Int, ordered: Boolean = false) {
        val safe = maxWidthPx.coerceAtLeast(0)
        if (maxAvailableWidthPx != safe || hasOrderedSlot != ordered) {
            hasOrderedSlot = ordered
            maxAvailableWidthPx = safe
            // A new slot can take effect after onLayout but before this frame is drawn.
            updateDrawPlan()
            requestGridLayout()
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
        if (sizeChanged) {
            geometry = NotifGridLayout(config, density, icons.size)
            updateDrawPlan()
            requestGridLayout()
        }
        invalidate()
    }

    internal val iconSnapshot: List<IconItem> get() = icons

    fun getIconCount(): Int = icons.size

    fun getMeasuredContentWidthPx(): Int = computeDesiredWidthPx(maxAvailableWidthPx)

    // Cache only numbers, never a View callback in a layout snapshot. Recompute on padding changes.
    private var cachedGeometry: NotifGridLayout? = null
    private var cachedPadding = -1
    private var cachedWidths = emptyList<Int>()
    override val slotWidthsPx: List<Int>
        get() {
            val padding = paddingLeft + paddingRight
            if (cachedGeometry !== geometry || cachedPadding != padding) {
                cachedGeometry = geometry
                cachedPadding = padding
                cachedWidths = geometry.slotWidths(padding)
            }
            return cachedWidths
        }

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

    private fun computeDesiredWidthPx(budgetPx: Int): Int {
        val pad = paddingLeft + paddingRight
        val innerBudget = if (budgetPx == Int.MAX_VALUE) Int.MAX_VALUE else (budgetPx - pad).coerceAtLeast(0)
        val plan = geometry.plan(innerBudget)
        return if (plan.totalWidthPx <= 0) 0 else plan.totalWidthPx + pad
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val parentMode = MeasureSpec.getMode(widthMeasureSpec)
        val parentSize = MeasureSpec.getSize(widthMeasureSpec)
        // The native frame is measured for the original side. In unified mode this child
        // is positioned directly in contents, and may have a wider slot on its new side.
        val ordered = hasOrderedSlot && maxAvailableWidthPx != Int.MAX_VALUE
        val budget = if (ordered || parentMode == MeasureSpec.UNSPECIFIED) maxAvailableWidthPx
            else min(parentSize, maxAvailableWidthPx)
        val desiredW = computeDesiredWidthPx(budget)
        val measuredW = if (ordered) desiredW else resolveSize(desiredW, widthMeasureSpec)
        val minH = ceil((config.miniIconSizeDp * 2f + config.cellGapDp + 6f) * density).toInt() + paddingTop + paddingBottom
        val measuredH = resolveSize(minH, heightMeasureSpec)
        setMeasuredDimension(measuredW, measuredH)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        updateDrawPlan()
    }

    private fun updateDrawPlan() {
        val innerW = (min(width, maxAvailableWidthPx) - paddingLeft - paddingRight).coerceAtLeast(0)
        drawPlan = geometry.plan(innerW)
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
        // A narrowed ordered slot is clipped from the start edge until remeasurement.
        val startX = if (layoutDirection == LAYOUT_DIRECTION_RTL) {
            (width - paddingRight - plan.totalWidthPx).toFloat()
        } else paddingLeft.toFloat()

        val usePill = geometry.pillPadPx > 0f
        val pillRadius = 5f * density
        var cursorX = startX

        for (g in 0 until plan.visibleClusterCount) {
            val baseIdx = g * 4
            val cluster = geometry.cluster(g)
            val isSingleCellMore = plan.useSingleCellOverflow && g == 0
            val chunkCount = if (isSingleCellMore) 3 else cluster.cells
            val clusterTop = centerY - cluster.heightPx / 2f

            if (usePill) {
                tempRectF.set(cursorX, clusterTop, cursorX + cluster.widthPx, clusterTop + cluster.heightPx)
                canvas.drawRoundRect(tempRectF, pillRadius, pillRadius, pillFillPaint)
                canvas.drawRoundRect(tempRectF, pillRadius, pillRadius, pillStrokePaint)
            }

            val iconPx = cluster.iconPx
            val step = iconPx + geometry.cellGapPx
            val innerLeft = cursorX + geometry.pillPadPx
            val innerTop = clusterTop + geometry.pillPadPx

            for (slot in 0 until chunkCount) {
                val col = slot % cluster.columns
                val row = slot / cluster.columns
                val x = innerLeft + col * step
                val y = innerTop + row * step
                drawIconItem(canvas, icons[baseIdx + slot], x, y, iconPx)
            }

            // 4th cell "+N" badge in single-cluster overflow mode
            if (isSingleCellMore && plan.overflowCount > 0) {
                val x = innerLeft + step
                val y = innerTop + step
                val r = iconPx * 0.28f
                tempRectF.set(x, y, x + iconPx, y + iconPx)
                canvas.drawRoundRect(tempRectF, r, r, badgeBgPaint)
                val label = badgeLabel
                badgeTextPaint.textSize = iconPx * 0.66f
                val fm = badgeMetrics
                badgeTextPaint.getFontMetrics(fm)
                val baseline = y + (iconPx - fm.bottom - fm.top) / 2f
                canvas.drawText(label, x + iconPx / 2f, baseline, badgeTextPaint)
            }

            cursorX += cluster.widthPx + geometry.groupGapPx
        }

        // Trailing "+N" pill badge when multiple clusters overflow
        if (!plan.useSingleCellOverflow && plan.overflowCount > 0 && plan.overflowBadgeW > 0f) {
            val badgeH = 14f * density
            val top = centerY - badgeH / 2f
            val label = badgeLabel
            badgeTextPaint.textSize = 8.5f * density
            val pillW = plan.overflowBadgeW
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
