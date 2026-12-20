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

    private val ticker = VerticalTickerLayout(40f * density)

    private var isRunning = false
    private var screenInteractive = true
    private var lastFrameNanos = 0L

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!isRunning || !canScroll()) {
                isRunning = false
                return
            }
            if (lastFrameNanos == 0L) {
                lastFrameNanos = frameTimeNanos
            }
            val dtSec = ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
            lastFrameNanos = frameTimeNanos

            ticker.advance(scrollSpeedPxPerSec * dtSec)
            invalidate()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun applyConfig(config: LyricConfig, baseTypeface: Typeface?) {
        val mainPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, config.mainTextSizeSp, resources.displayMetrics)
        val subPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, config.subTextSizeSp, resources.displayMetrics)
        val mainFace = KaraokeMarqueeLineView.resolveWeightedTypeface(baseTypeface, config.mainFontWeight)
        val subFace = KaraokeMarqueeLineView.resolveWeightedTypeface(baseTypeface, config.subFontWeight)
        if (mainPaint.textSize != mainPx || subPaint.textSize != subPx ||
            mainPaint.typeface != mainFace || subPaint.typeface != subFace || mainHeight == 0f
        ) {
            resetLabels()
            mainPaint.textSize = mainPx
            subPaint.textSize = subPx
            mainPaint.typeface = mainFace
            subPaint.typeface = subFace
            mainPaint.getFontMetrics(mainMetrics)
            subPaint.getFontMetrics(subMetrics)
            mainHeight = ceil(mainMetrics.bottom - mainMetrics.top)
            subHeight = ceil(subMetrics.bottom - subMetrics.top)
        }
        colors = config.lyricColors
        subOpacity = config.subOpacity
        showTranslation = config.showTranslation
        gapPx = config.lineGapDp * density
        scrollSpeedPxPerSec = max(12f, config.scrollSpeedDpPerSec * 0.42f) * density
        applyTintColors()
        ticker.setMetrics(itemPadVPx * 2f + mainHeight, if (showTranslation) gapPx + subHeight else 0f)
        updateRunningState()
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
        if (ticker.setLines(newLines, startIndex, resetScroll)) resetLabels()
        updateRunningState()
        invalidate()
    }

    internal fun moveToLine(index: Int, resetScroll: Boolean) {
        ticker.moveToLine(index, resetScroll)
        updateRunningState()
        invalidate()
    }

    fun setScreenInteractive(interactive: Boolean) {
        screenInteractive = interactive
        updateRunningState()
    }

    private fun canScroll(): Boolean = isAttachedToWindow && isShown && windowVisibility == VISIBLE &&
        screenInteractive && width > 0 && height > 0 && ticker.cycleHeightPx > 1f

    private fun updateRunningState() {
        val shouldRun = canScroll()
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
        updateRunningState()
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
        if (ticker.count == 0 || width <= 0 || height <= 0 || ticker.cycleHeightPx <= 1f) return

        val availW = (width - paddingLeft - paddingRight).toFloat().coerceAtLeast(1f)
        if (textWidth != availW) {
            textWidth = availW
            resetLabels()
        }
        val overflow = ticker.contentHeightPx > height
        val saveLayer = if (overflow) canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null) else -1

        val mFm = mainMetrics
        val mH = mainHeight
        val sFm = subMetrics

        var row = ticker.firstVisibleRow()
        var y = ticker.top(row) - ticker.scrollPx
        while (y < height) {
            val line = ticker.lineAt(row)
            val mainText = label(line.main, mainPaint, mainLabels)
            val mainBaseline = y + itemPadVPx - mFm.top
            canvas.drawText(mainText, paddingLeft.toFloat(), mainBaseline, mainPaint)

            if (showTranslation && line.sub.isNotBlank()) {
                val subText = label(line.sub, subPaint, subLabels)
                val subBaseline = y + itemPadVPx + mH + gapPx - sFm.top
                canvas.drawText(subText, paddingLeft.toFloat(), subBaseline, subPaint)
            }
            val step = ticker.step(row)
            if (step <= 0f) break
            y += step
            if (++row == ticker.count) row = 0
        }

        if (saveLayer >= 0) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), maskPaint)
            canvas.restoreToCount(saveLayer)
        }
    }
}
