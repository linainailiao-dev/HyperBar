package com.hyperlyric.status.lyric.renderer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.Choreographer
import android.view.View
import com.hyperlyric.status.lyric.model.LyricColors
import com.hyperlyric.status.lyric.model.LyricConfig
import com.hyperlyric.status.lyric.model.LyricLine
import kotlin.math.ceil
import kotlin.math.max

/**
 * Seamless vertical infinite bilingual lyric ticker ("纵向无限滚屏" mode).
 * Renders the song's bilingual lyric list head-to-tail continuously scrolling upward
 * with soft 18% top and bottom fade masks.
 */
class VerticalInfiniteTickerView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density

    private val mainPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        color = Color.WHITE
    }
    private val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        color = Color.WHITE
    }
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }

    private val mainMetrics = Paint.FontMetrics()
    private val subMetrics = Paint.FontMetrics()
    private var mainHeight = 0f
    private var subHeight = 0f
    private var cachedMaskHeight = -1
    private var textWidth = -1f
    private val mainLabels = android.util.LruCache<String, String>(16)
    private val subLabels = android.util.LruCache<String, String>(16)

    private fun label(text: String, paint: android.text.TextPaint, cache: android.util.LruCache<String, String>): String {
        return cache.get(text) ?: TextUtils.ellipsize(text, paint, textWidth, TextUtils.TruncateAt.END)
            .toString().also { cache.put(text, it) }
    }

    private fun resetLabels() {
        mainLabels.evictAll()
        subLabels.evictAll()
    }
    private var colors = LyricColors()
    private var tintColor = Color.WHITE
    private var subOpacity = 0.78f
    private var showTranslation = true
    private var gapPx = 1.5f * density
    private val itemPadVPx = 4f * density
    private var scrollSpeedPxPerSec = 18f * density

    private var lines: List<LyricLine> = emptyList()
    private var startIndex: Int = 0
    private var scrollYPx: Float = 0f
    private var contentHeightPx = 0f
    private var cycleHeightPx: Float = 0f

    private var isRunning = false
    private var screenInteractive = true
    private var lastFrameNanos = 0L

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!isRunning || !screenInteractive || !isAttachedToWindow || !isShown || windowVisibility != VISIBLE || cycleHeightPx <= 1f) {
                isRunning = false
                return
            }
            if (lastFrameNanos == 0L) {
                lastFrameNanos = frameTimeNanos
            }
            val dtSec = ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
            lastFrameNanos = frameTimeNanos

            scrollYPx = (scrollYPx + scrollSpeedPxPerSec * dtSec) % cycleHeightPx
            invalidate()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun applyConfig(config: LyricConfig, baseTypeface: Typeface?) {
        resetLabels()
        mainPaint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, config.mainTextSizeSp, resources.displayMetrics)
        subPaint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, config.subTextSizeSp, resources.displayMetrics)
        mainPaint.typeface = KaraokeMarqueeLineView.resolveWeightedTypeface(baseTypeface, config.mainFontWeight)
        subPaint.typeface = KaraokeMarqueeLineView.resolveWeightedTypeface(baseTypeface, config.subFontWeight)
        colors = config.lyricColors
        subOpacity = config.subOpacity
        showTranslation = config.showTranslation
        gapPx = config.lineGapDp * density
        scrollSpeedPxPerSec = max(12f, config.scrollSpeedDpPerSec * 0.42f) * density
        applyTintColors()
        recomputeCycleHeight()
        invalidate()
    }

    fun setTintColor(color: Int) {
        if (tintColor == color) return
        tintColor = color
        applyTintColors()
        invalidate()
    }

    private fun applyTintColors() {
        mainPaint.color = colors.main ?: tintColor
        subPaint.color = KaraokeMarqueeLineView.applyAlpha(colors.translation ?: tintColor, subOpacity)
    }

    fun setLines(newLines: List<LyricLine>, startIndex: Int, resetScroll: Boolean) {
        val safeLines = newLines.filter { it.main.isNotBlank() }
        val changed = safeLines != this.lines || (resetScroll && startIndex != this.startIndex)
        if (safeLines.isEmpty()) resetLabels()
        this.lines = safeLines
        this.startIndex = if (safeLines.isEmpty()) 0 else startIndex.coerceIn(0, safeLines.lastIndex)
        if (resetScroll || changed) {
            scrollYPx = 0f
            recomputeCycleHeight()
        }
        updateRunningState()
        invalidate()
    }

    fun setScreenInteractive(interactive: Boolean) {
        screenInteractive = interactive
        updateRunningState()
    }

    private fun measureItemHeight(line: LyricLine): Float = itemPadVPx * 2f + mainHeight +
        if (showTranslation && line.sub.isNotBlank()) gapPx + subHeight else 0f

    private fun recomputeCycleHeight() {
        mainPaint.getFontMetrics(mainMetrics)
        subPaint.getFontMetrics(subMetrics)
        mainHeight = ceil(mainMetrics.bottom - mainMetrics.top)
        subHeight = ceil(subMetrics.bottom - subMetrics.top)
        var sum = 0f
        for (line in lines) {
            sum += measureItemHeight(line)
        }
        // Extra space between repeats is not lyric content and must not force a fade layer.
        contentHeightPx = sum
        // Guarantee seamless visual repetition even if track has only 1 line
        if (lines.size == 1 && sum < 48f * density) {
            sum = max(sum, 40f * density)
        }
        cycleHeightPx = sum
    }

    private fun updateRunningState() {
        val shouldRun = isAttachedToWindow && isShown && windowVisibility == VISIBLE && screenInteractive && lines.isNotEmpty() && cycleHeightPx > 1f
        if (shouldRun && !isRunning) {
            isRunning = true
            lastFrameNanos = 0L
            Choreographer.getInstance().postFrameCallback(frameCallback)
        } else if (!shouldRun && isRunning) {
            isRunning = false
            Choreographer.getInstance().removeFrameCallback(frameCallback)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (h != cachedMaskHeight && h > 0) {
            cachedMaskHeight = h
            maskPaint.shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(0x00000000, 0xFF000000.toInt(), 0xFF000000.toInt(), 0x00000000),
                floatArrayOf(0f, 0.18f, 0.82f, 1f),
                Shader.TileMode.CLAMP
            )
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateRunningState()
    }

    override fun onDetachedFromWindow() {
        isRunning = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        updateRunningState()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        updateRunningState()
    }

    override fun onDraw(canvas: Canvas) {
        if (lines.isEmpty() || width <= 0 || height <= 0 || cycleHeightPx <= 1f) return

        val availW = (width - paddingLeft - paddingRight).toFloat().coerceAtLeast(1f)
        if (textWidth != availW) {
            textWidth = availW
            resetLabels()
        }
        val overflow = contentHeightPx > height
        val saveLayer = if (overflow) canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null) else -1

        val mFm = mainMetrics
        val mH = mainHeight
        val sFm = subMetrics

        val count = lines.size
        var y = -scrollYPx
        // Draw up to 2 full cycles so viewport is always filled seamlessly
        for (cycle in 0..2) {
            for (offset in 0 until count) {
                val line = lines[(startIndex + offset) % count]
                val itemH = measureItemHeight(line)
                if (y + itemH >= 0f && y <= height) {
                    val mainText = label(line.main, mainPaint, mainLabels)
                    val mainBaseline = y + itemPadVPx - mFm.top
                    canvas.drawText(mainText, paddingLeft.toFloat(), mainBaseline, mainPaint)

                    if (showTranslation && line.sub.isNotBlank()) {
                        val subText = label(line.sub, subPaint, subLabels)
                        val subBaseline = y + itemPadVPx + mH + gapPx - sFm.top
                        canvas.drawText(subText, paddingLeft.toFloat(), subBaseline, subPaint)
                    }
                }
                y += itemH
                if (y > height + itemH) break
            }
            if (y > height) break
        }

        if (saveLayer >= 0) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), maskPaint)
            canvas.restoreToCount(saveLayer)
        }
    }
}
