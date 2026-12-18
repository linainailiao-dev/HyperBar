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
import android.util.TypedValue
import android.view.Choreographer
import android.view.View
import androidx.core.graphics.ColorUtils
import com.hyperlyric.status.lyric.animation.GlyphMotionRenderer
import com.hyperlyric.status.lyric.model.AnimationMode
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Single lyric line renderer supporting:
 * - Karaoke progressive horizontal highlight gradient (lit -> 3dp soft edge -> unlit)
 * - Lyric-progress-synced smooth scrolling (holds steady at x=0 until sung highlight passes center,
 *   then smoothly follows singing progress without premature scrolling)
 * - Seamless double-copy infinite horizontal marquee (forced MARQUEE_INFINITE or untimed fallback)
 * - Smart directional left/right edge fade masks (no left dimming when scrollOffset == 0)
 */
class KaraokeMarqueeLineView(context: Context) : View(context) {

    private enum class FadeMaskMode { NONE, LEFT_ONLY, RIGHT_ONLY, BOTH }

    private val density = resources.displayMetrics.density
    private val metrics = Paint.FontMetrics()
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.DEFAULT
    }

    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private var cachedMaskWidth = -1
    private var cachedMaskMode = FadeMaskMode.NONE

    private var text: String = ""
    private var textWidthPx: Float = 0f

    private var motionMode = AnimationMode.NONE
    private var glyphs: GlyphMotionRenderer? = null
    private var glyphsDirty = true
    private var waveProgress = 1f

    fun setMotionMode(mode: AnimationMode) {
        if (motionMode == mode) return
        motionMode = mode
        glyphsDirty = true
        waveProgress = 1f
        recomputeColors(litColorBase)
        invalidateShaderCache()
        invalidate()
    }

    fun setWaveProgress(progress: Float) {
        if (waveProgress == progress) return
        waveProgress = progress
        invalidate()
    }

    private var customLit: Int? = null
    private var customUnlit: Int? = null

    fun setCustomColors(lit: Int?, unlit: Int? = null) {
        if (customLit == lit && customUnlit == unlit) return
        customLit = lit
        customUnlit = unlit
        recomputeColors(litColorBase)
        invalidateShaderCache()
        invalidate()
    }

    private var litColorBase: Int = Color.WHITE
    private var litColor: Int = Color.WHITE
    private var unlitColor: Int = applyAlpha(Color.WHITE, 0.44f)
    private var lineOpacity: Float = 1f
    private var karaokeEnabled: Boolean = false
    private var karaokeProgress: Float = 1f

    // Cached karaoke shader state
    private var shaderOrigin = 0f
    private var lastRedrawPx = Float.NaN
    private var cachedShaderLit = 0
    private var cachedShaderUnlit = 0
    private var cachedKaraokeShader: LinearGradient? = null

    // Scroll / marquee state
    private var infiniteMarquee: Boolean = true
    private var syncScrollToLyric: Boolean = true
    private var forceLoop: Boolean = false
    private var hasTimedProgress: Boolean = false
    private var lineProgress: Float = 0f
    private var scrollSpeedPxPerSec: Float = 42f * density
    private val marqueeGapPx: Float = 34f * density
    private var lineDurationMs: Long = 4000L

    private var scrollOffsetPx: Float = 0f
    private var targetScrollOffsetPx: Float = 0f
    private var lastExactSungPx: Float = 0f
    private var pendingLayoutAfterTextChange: Boolean = false
    private var scrollElapsedMs: Float = 0f
    private var isAnimatingScroll: Boolean = false
    private var lastFrameNanos: Long = 0L
    private var pausedForOutgoing: Boolean = false
    private var screenInteractive: Boolean = true

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!isAnimatingScroll || !canAnimate()) {
                isAnimatingScroll = false
                return
            }
            if (lastFrameNanos == 0L) {
                lastFrameNanos = frameTimeNanos
            }
            val dtSec = ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
            lastFrameNanos = frameTimeNanos
            scrollElapsedMs += dtSec * 1000f

            val boxW = (width - paddingLeft - paddingRight).toFloat()
            if (boxW <= 0f || textWidthPx <= 0f) {
                isAnimatingScroll = false
                return
            }

            val isOverflow = textWidthPx > boxW + 2f * density
            if (!isOverflow && !forceLoop) {
                scrollOffsetPx = 0f
                targetScrollOffsetPx = 0f
                isAnimatingScroll = false
                invalidate()
                return
            }

            when {
                // 1. Explicit "横向无限跑马灯" mode: always seamless double-copy infinite scroll
                forceLoop -> {
                    val cycleDist = textWidthPx + marqueeGapPx
                    scrollOffsetPx = (scrollOffsetPx + scrollSpeedPxPerSec * dtSec) % cycleDist
                    invalidate()
                    Choreographer.getInstance().postFrameCallback(this)
                }

                // 2. Lyric-progress-synced scroll: locks tightly to the exact sung glyph with minimal lag
                syncScrollToLyric && hasTimedProgress -> {
                    val diff = targetScrollOffsetPx - scrollOffsetPx
                    if (abs(diff) <= 0.35f) {
                        scrollOffsetPx = targetScrollOffsetPx
                        isAnimatingScroll = false
                        invalidate()
                    } else {
                        val blend = 1f - exp(-28f * dtSec)
                        scrollOffsetPx += diff * blend
                        invalidate()
                        Choreographer.getInstance().postFrameCallback(this)
                    }
                }

                // 3. Untimed fallback (Car/Notification lyric) or syncScroll disabled
                infiniteMarquee -> {
                    val delayMs = 800f
                    if (scrollElapsedMs > delayMs) {
                        val cycleDist = textWidthPx + marqueeGapPx
                        scrollOffsetPx = (scrollOffsetPx + scrollSpeedPxPerSec * dtSec) % cycleDist
                    }
                    invalidate()
                    Choreographer.getInstance().postFrameCallback(this)
                }

                else -> {
                    val overflow = (textWidthPx - boxW + 4f * density).coerceAtLeast(0f)
                    val delayMs = 800f
                    val scrollTimeMs = max(1400f, min((lineDurationMs - 1100L).toFloat(), overflow / density * 26f))
                    if (scrollElapsedMs > delayMs) {
                        val t = ((scrollElapsedMs - delayMs) / scrollTimeMs).coerceIn(0f, 1f)
                        scrollOffsetPx = overflow * t
                        invalidate()
                        if (t < 1f) {
                            Choreographer.getInstance().postFrameCallback(this)
                        } else {
                            isAnimatingScroll = false
                        }
                    } else {
                        Choreographer.getInstance().postFrameCallback(this)
                    }
                }
            }
        }
    }

    private fun canAnimate(): Boolean = !pausedForOutgoing && screenInteractive &&
        isAttachedToWindow && isShown && windowVisibility == VISIBLE

    fun needsContinuousProgress(): Boolean {
        if (visibility != VISIBLE || text.isEmpty()) return false
        val box = (width - paddingLeft - paddingRight).toFloat()
        return karaokeEnabled || motionMode.movesGlyphs ||
            (!forceLoop && syncScrollToLyric && box > 0f && textWidthPx > box + 2f * density)
    }

    fun getText(): String = text

    fun getMeasuredTextWidthPx(): Float = textWidthPx

    fun setStyle(
        textSizeSp: Float,
        fontWeight: Int,
        opacity: Float,
        typeface: Typeface? = null
    ) {
        val px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, textSizeSp, resources.displayMetrics)
        var changed = false
        if (textPaint.textSize != px) {
            textPaint.textSize = px
            changed = true
        }
        val targetTf = resolveWeightedTypeface(typeface, fontWeight)
        if (textPaint.typeface != targetTf) {
            textPaint.typeface = targetTf
            changed = true
        }
        val clampedOpacity = opacity.coerceIn(0.1f, 1f)
        if (lineOpacity != clampedOpacity) {
            lineOpacity = clampedOpacity
            recomputeColors(litColorBase)
            changed = true
        }
        if (changed) {
            glyphsDirty = true
            textWidthPx = if (text.isEmpty()) 0f else textPaint.measureText(text)
            invalidateShaderCache()
            requestLayout()
            invalidate()
        }
    }

    fun setTintColor(color: Int) {
        if (litColorBase == color) return
        litColorBase = color
        recomputeColors(color)
        invalidateShaderCache()
        invalidate()
    }

    private fun recomputeColors(baseColor: Int) {
        val accent = motionMode.accent3d
        if (accent != null && karaokeEnabled) {
            // Light status icons imply a dark background. Lighten the accent accordingly.
            val mix = if (Color.luminance(baseColor) > 0.5f) 0.40f else 0.10f
            val highlight = ColorUtils.blendARGB(accent, baseColor, mix)
            litColor = applyAlpha(highlight, lineOpacity * Color.alpha(baseColor) / 255f)
            unlitColor = applyAlpha(baseColor, lineOpacity * 0.84f)
        } else {
            litColor = applyAlpha(baseColor, lineOpacity)
            unlitColor = applyAlpha(baseColor, lineOpacity * 0.44f)
        }
        customLit?.let { litColor = applyAlpha(it, lineOpacity) }
        customUnlit?.let { unlitColor = applyAlpha(it, lineOpacity) }
    }

    fun setKaraokeConfig(enabled: Boolean) {
        if (karaokeEnabled != enabled) {
            karaokeEnabled = enabled
            recomputeColors(litColorBase)
            invalidateShaderCache()
            invalidate()
        }
    }

    fun setMarqueeConfig(
        infinite: Boolean,
        syncToLyric: Boolean,
        forceLoop: Boolean,
        speedDpPerSec: Float
    ) {
        val speedPx = speedDpPerSec.coerceIn(20f, 90f) * density
        val changed = (this.infiniteMarquee != infinite) ||
            (this.syncScrollToLyric != syncToLyric) ||
            (this.forceLoop != forceLoop) ||
            (abs(this.scrollSpeedPxPerSec - speedPx) > 0.5f)
        this.infiniteMarquee = infinite
        this.syncScrollToLyric = syncToLyric
        this.forceLoop = forceLoop
        this.scrollSpeedPxPerSec = speedPx
        if (changed) {
            restartScrollMode()
            invalidate()
        }
    }

    fun setLineContent(
        newText: String,
        durationMs: Long = 4000L,
        resetScroll: Boolean = true
    ) {
        val textChanged = text != newText
        text = newText
        lineDurationMs = durationMs.coerceAtLeast(1000L)
        if (textChanged) {
            glyphsDirty = true
            textWidthPx = if (newText.isEmpty()) 0f else textPaint.measureText(newText)
            pendingLayoutAfterTextChange = true
            invalidateShaderCache()
            requestLayout()
        }
        if (resetScroll || textChanged) {
            scrollOffsetPx = 0f
            targetScrollOffsetPx = 0f
            lastExactSungPx = 0f
            lastRedrawPx = Float.NaN
            scrollElapsedMs = 0f
            lineProgress = 0f
            lastFrameNanos = 0L
            restartScrollMode()
        }
        invalidate()
    }

    /**
     * Updates playback progress for this line.
     * - When [charProgress] >= 0f (KRC/YRC word-by-word timings), measures the EXACT glyph pixel X
     *   using TextPaint.measureText() so both karaoke highlight and horizontal scroll lock to the
     *   exact sung syllable pixel rather than uniform character/duration ratio!
     * - When [charProgress] < 0f (plain LRC / translation line), uses normalized [progress] ratio.
     */
    fun setLineProgress(progress: Float, isTimed: Boolean, charProgress: Float = -1f) {
        val clampedRatio = progress.coerceIn(0f, 1f)
        val exactSungPx = if (charProgress >= 0f && text.isNotEmpty() && textWidthPx > 0f) {
            measureExactCharX(charProgress)
        } else {
            textWidthPx * clampedRatio
        }
        val pixelRatio = if (textWidthPx > 0f) (exactSungPx / textWidthPx).coerceIn(0f, 1f) else clampedRatio

        val timedModeChanged = (hasTimedProgress != isTimed)
        hasTimedProgress = isTimed
        lineProgress = pixelRatio
        lastExactSungPx = exactSungPx

        karaokeProgress = pixelRatio
        // Accumulate slow sub-pixel movement relative to the last requested redraw, not the last tick.
        // Entering either solid color must drop the gradient even if the final step is < 1px.
        // The coordinator may not send another sweep frame until the next line.
        val atEdge = pixelRatio <= UNLIT_EDGE || pixelRatio >= LIT_EDGE
        val needsInvalidate = timedModeChanged || ((karaokeEnabled || motionMode.movesGlyphs) &&
            (lastRedrawPx.isNaN() || abs(exactSungPx - lastRedrawPx) >= 1f ||
                (atEdge && lastRedrawPx != exactSungPx)))

        if (timedModeChanged) {
            restartScrollMode()
        }

        if (syncScrollToLyric && isTimed && !forceLoop && !pendingLayoutAfterTextChange) {
            val boxW = (width - paddingLeft - paddingRight).toFloat()
            if (boxW > 0f && textWidthPx > boxW + 2f * density) {
                val overflow = (textWidthPx - boxW + 4f * density).coerceAtLeast(0f)
                // Anchor sung glyph at ~38% of visible box so ~62% of upcoming text stays readable ahead
                // and fast/long lines never crowd into the right edge fade zone.
                val anchorX = boxW * 0.38f
                val newTarget = (exactSungPx - anchorX).coerceIn(0f, overflow)
                targetScrollOffsetPx = newTarget
                if (abs(targetScrollOffsetPx - scrollOffsetPx) > 0.35f) {
                    ensureScrollLoopRunning()
                }
            } else {
                targetScrollOffsetPx = 0f
                scrollOffsetPx = 0f
            }
        }

        if (needsInvalidate) {
            lastRedrawPx = exactSungPx
            invalidate()
        }
    }

    private fun measureExactCharX(charProgress: Float): Float {
        val len = text.length
        if (len == 0) return 0f
        val clamped = charProgress.coerceIn(0f, len.toFloat())
        val whole = clamped.toInt().coerceIn(0, len)
        val frac = (clamped - whole).coerceIn(0f, 1f)
        val x0 = if (whole == 0) 0f else textPaint.measureText(text, 0, whole)
        if (whole >= len || frac <= 0.001f) return x0
        val x1 = textPaint.measureText(text, 0, whole + 1)
        return x0 + (x1 - x0) * frac
    }

    fun copyStateFrom(other: KaraokeMarqueeLineView) {
        customLit = other.customLit
        customUnlit = other.customUnlit
        motionMode = other.motionMode
        glyphsDirty = true
        this.litColorBase = other.litColorBase
        this.lineOpacity = other.lineOpacity
        this.litColor = other.litColor
        this.unlitColor = other.unlitColor
        this.textPaint.textSize = other.textPaint.textSize
        this.textPaint.typeface = other.textPaint.typeface
        this.karaokeEnabled = other.karaokeEnabled
        this.karaokeProgress = other.karaokeProgress
        this.infiniteMarquee = other.infiniteMarquee
        this.syncScrollToLyric = other.syncScrollToLyric
        this.forceLoop = other.forceLoop
        this.hasTimedProgress = other.hasTimedProgress
        this.lineProgress = other.lineProgress
        this.scrollSpeedPxPerSec = other.scrollSpeedPxPerSec
        this.text = other.text
        this.textWidthPx = other.textWidthPx
        this.scrollOffsetPx = other.scrollOffsetPx
        this.targetScrollOffsetPx = other.targetScrollOffsetPx
        this.lastExactSungPx = other.lastExactSungPx
        this.pendingLayoutAfterTextChange = false
        this.pausedForOutgoing = true
        stopScrollLoop()
        invalidateShaderCache()
        requestLayout()
        invalidate()
    }

    fun setScreenInteractive(interactive: Boolean) {
        if (screenInteractive == interactive) return
        screenInteractive = interactive
        if (interactive) {
            restartScrollMode()
        } else {
            stopScrollLoop()
        }
    }

    private fun stopScrollLoop() {
        if (isAnimatingScroll) {
            isAnimatingScroll = false
            Choreographer.getInstance().removeFrameCallback(frameCallback)
        }
    }

    private fun ensureScrollLoopRunning() {
        if (isAnimatingScroll || !canAnimate()) return
        lastFrameNanos = 0L
        isAnimatingScroll = true
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun restartScrollMode() {
        stopScrollLoop()
        if (!canAnimate()) return
        val boxW = (width - paddingLeft - paddingRight).toFloat()
        if (boxW <= 0f || textWidthPx <= 0f) return
        val isOverflow = textWidthPx > boxW + 2f * density
        if (!isOverflow && !forceLoop) {
            scrollOffsetPx = 0f
            targetScrollOffsetPx = 0f
            return
        }

        if (forceLoop) {
            ensureScrollLoopRunning()
        } else if (syncScrollToLyric && hasTimedProgress) {
            val overflow = (textWidthPx - boxW + 4f * density).coerceAtLeast(0f)
            val anchorX = boxW * 0.38f
            targetScrollOffsetPx = (lastExactSungPx - anchorX).coerceIn(0f, overflow)
            if (abs(targetScrollOffsetPx - scrollOffsetPx) > 0.35f) {
                ensureScrollLoopRunning()
            }
        } else {
            ensureScrollLoopRunning()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val fm = metrics
        textPaint.getFontMetrics(fm)
        val desiredH = ceil((fm.bottom - fm.top).toDouble()).toInt() + paddingTop + paddingBottom
        val desiredW = ceil(textWidthPx.toDouble()).toInt() + paddingLeft + paddingRight

        val measuredW = resolveSize(desiredW, widthMeasureSpec)
        val measuredH = resolveSize(desiredH, heightMeasureSpec)
        setMeasuredDimension(measuredW, measuredH)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (pendingLayoutAfterTextChange) {
            pendingLayoutAfterTextChange = false
            val boxW = (width - paddingLeft - paddingRight).toFloat()
            if (syncScrollToLyric && hasTimedProgress && !forceLoop && boxW > 0f && textWidthPx > boxW + 2f * density) {
                val overflow = (textWidthPx - boxW + 4f * density).coerceAtLeast(0f)
                val target = (lastExactSungPx - boxW * 0.38f).coerceIn(0f, overflow)
                targetScrollOffsetPx = target
                if (scrollElapsedMs < 180f) {
                    scrollOffsetPx = target
                } else if (abs(targetScrollOffsetPx - scrollOffsetPx) > 0.35f) {
                    ensureScrollLoopRunning()
                }
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != cachedMaskWidth) {
            cachedMaskWidth = -1
            cachedMaskMode = FadeMaskMode.NONE
        }
        restartScrollMode()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        restartScrollMode()
    }

    override fun onDetachedFromWindow() {
        stopScrollLoop()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) restartScrollMode() else stopScrollLoop()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) {
            restartScrollMode()
        } else {
            stopScrollLoop()
        }
    }

    private fun invalidateShaderCache() {
        lastRedrawPx = Float.NaN
    }

    private fun ensureMaskShader(w: Int, mode: FadeMaskMode) {
        if (cachedMaskWidth == w && cachedMaskMode == mode) return
        cachedMaskWidth = w
        cachedMaskMode = mode
        val wf = w.toFloat().coerceAtLeast(1f)
        val opaque = 0xFF000000.toInt()
        val transparent = 0x00000000
        maskPaint.shader = when (mode) {
            FadeMaskMode.BOTH -> LinearGradient(
                0f, 0f, wf, 0f,
                intArrayOf(transparent, opaque, opaque, transparent),
                floatArrayOf(0f, 0.07f, 0.93f, 1f),
                Shader.TileMode.CLAMP
            )
            FadeMaskMode.RIGHT_ONLY -> LinearGradient(
                0f, 0f, wf, 0f,
                intArrayOf(opaque, opaque, transparent),
                floatArrayOf(0f, 0.90f, 1f),
                Shader.TileMode.CLAMP
            )
            FadeMaskMode.LEFT_ONLY -> LinearGradient(
                0f, 0f, wf, 0f,
                intArrayOf(transparent, opaque, opaque),
                floatArrayOf(0f, 0.08f, 1f),
                Shader.TileMode.CLAMP
            )
            FadeMaskMode.NONE -> null
        }
    }

    private fun prepareTextPaint() {
        shaderOrigin = 0f
        if (!karaokeEnabled || textWidthPx <= 0f) {
            textPaint.shader = null
            textPaint.color = litColor
            return
        }
        val p = karaokeProgress.coerceIn(0f, 1f)
        when {
            p <= UNLIT_EDGE -> {
                textPaint.shader = null
                textPaint.color = unlitColor
            }
            p >= LIT_EDGE -> {
                textPaint.shader = null
                textPaint.color = litColor
            }
            else -> {
                var shader = cachedKaraokeShader
                if (shader == null || cachedShaderLit != litColor || cachedShaderUnlit != unlitColor) {
                    shader = LinearGradient(0f, 0f, 3f * density, 0f, litColor, unlitColor, Shader.TileMode.CLAMP)
                    cachedKaraokeShader = shader
                    cachedShaderLit = litColor
                    cachedShaderUnlit = unlitColor
                }
                // Keep the native shader immutable. Translate the canvas and compensate the text
                // origin (including glyph pivots), instead of invalidating Shader's native instance.
                shaderOrigin = p * textWidthPx
                textPaint.color = litColor
                textPaint.shader = shader
            }
        }
    }

    fun drawDrumNeighbor(canvas: Canvas, line: String, alpha: Float) {
        textPaint.shader = null
        textPaint.color = applyAlpha(customLit ?: litColorBase, alpha)
        canvas.drawText(line, 0f, -(textPaint.ascent() + textPaint.descent()) * 0.5f, textPaint)
    }

    private fun drawCopy(canvas: Canvas, start: Float, baseline: Float) {
        canvas.save()
        canvas.translate(start + shaderOrigin, 0f)
        val flipping = motionMode == AnimationMode.WAVE_3D && (waveProgress < 1f || pausedForOutgoing)
        val lifting = motionMode.movesGlyphs && hasTimedProgress && !pausedForOutgoing &&
            lastExactSungPx > 0f && lastExactSungPx < textWidthPx
        if (flipping || lifting) {
            val renderer = glyphs ?: GlyphMotionRenderer().also { glyphs = it }
            if (glyphsDirty) {
                renderer.reset(text, textPaint)
                glyphsDirty = false
            }
            renderer.draw(canvas, text, textPaint, baseline, motionMode,
                if (lifting) lastExactSungPx else 0f, waveProgress, pausedForOutgoing, -start, width - start, shaderOrigin)
        } else {
            canvas.drawText(text, -shaderOrigin, baseline, textPaint)
        }
        canvas.restore()
    }

    override fun onDraw(canvas: Canvas) {
        if (text.isEmpty() || width <= 0 || height <= 0) return

        val contentW = (width - paddingLeft - paddingRight).toFloat()
        val isOverflow = textWidthPx > contentW + 2f * density
        val isSyncedMode = syncScrollToLyric && hasTimedProgress && !forceLoop
        val shouldLoop = forceLoop || (!isSyncedMode && infiniteMarquee && isOverflow)

        val maskMode = when {
            shouldLoop && isOverflow -> FadeMaskMode.BOTH
            isOverflow -> {
                val fadeL = scrollOffsetPx > 1f * density
                val fadeR = scrollOffsetPx < (textWidthPx - contentW - 1f * density)
                when {
                    fadeL && fadeR -> FadeMaskMode.BOTH
                    fadeR -> FadeMaskMode.RIGHT_ONLY
                    fadeL -> FadeMaskMode.LEFT_ONLY
                    else -> FadeMaskMode.NONE
                }
            }
            else -> FadeMaskMode.NONE
        }

        prepareTextPaint()

        val fm = metrics
        textPaint.getFontMetrics(fm)
        val baseline = (height - fm.bottom - fm.top) / 2f

        val extraY = if (motionMode.movesGlyphs) textPaint.textSize * 0.35f else 0f
        val layerSave = if (maskMode != FadeMaskMode.NONE) {
            ensureMaskShader(width, maskMode)
            canvas.saveLayer(0f, -extraY, width.toFloat(), height + extraY, null)
        } else {
            -1
        }

        val startX = paddingLeft.toFloat()

        // Primary copy
        drawCopy(canvas, startX - scrollOffsetPx, baseline)

        // Seamless clone copy only when in continuous double-copy loop mode
        if (shouldLoop) {
            val secondX = startX - scrollOffsetPx + textWidthPx + marqueeGapPx
            if (secondX < width) {
                drawCopy(canvas, secondX, baseline)
            }
        }

        if (maskMode != FadeMaskMode.NONE && layerSave != -1) {
            canvas.drawRect(0f, -extraY, width.toFloat(), height + extraY, maskPaint)
            canvas.restoreToCount(layerSave)
        }
    }

    companion object {
        private const val UNLIT_EDGE = 0.002f
        private const val LIT_EDGE = 0.998f
        private const val MIN_FONT_WEIGHT = 300
        private const val MAX_FONT_WEIGHT = 900

        private val weightedFaces = WeightedFaceCache<Typeface>(32) { base, weight ->
            Typeface.create(base, weight, false)
        }

        fun resolveWeightedTypeface(baseTypeface: Typeface?, fontWeight: Int): Typeface {
            val weight = fontWeight.coerceIn(MIN_FONT_WEIGHT, MAX_FONT_WEIGHT)
            return weightedFaces.resolve(baseTypeface ?: Typeface.DEFAULT, weight)
        }

        fun applyAlpha(color: Int, factor: Float): Int {
            val origAlpha = Color.alpha(color)
            val newAlpha = (origAlpha * factor.coerceIn(0f, 1f)).toInt().coerceIn(0, 255)
            return (color and 0x00FFFFFF) or (newAlpha shl 24)
        }
    }
}
