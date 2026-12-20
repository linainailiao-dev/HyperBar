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
import com.hyperlyric.status.lyric.animation.GlyphAdvances
import com.hyperlyric.status.lyric.animation.GlyphMotionRenderer
import com.hyperlyric.status.lyric.model.AnimationMode
import java.text.Bidi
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
    private var bidi: Bidi? = null

    private var motionMode = AnimationMode.NONE
    private var glyphs: GlyphMotionRenderer? = null
    private var glyphsDirty = true
    private var waveProgress = 1f

    fun setMotionMode(mode: AnimationMode) {
        if (motionMode == mode) return
        motionMode = mode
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
    private var cachedRtlShader: LinearGradient? = null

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
    private val timeline = MarqueeTimeline()
    private var pausedForOutgoing: Boolean = false
    private var screenInteractive: Boolean = true

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!timeline.running || !canAnimate()) {
                timeline.pause(frameTimeNanos)
                return
            }
            val dtSec = timeline.advance(frameTimeNanos)

            val boxW = (width - paddingLeft - paddingRight).toFloat()
            if (boxW <= 0f || textWidthPx <= 0f) {
                timeline.pause(frameTimeNanos)
                return
            }

            val isOverflow = textWidthPx > boxW + 2f * density
            if (!isOverflow && !forceLoop) {
                scrollOffsetPx = 0f
                targetScrollOffsetPx = 0f
                timeline.pause(frameTimeNanos)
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
                        timeline.pause(frameTimeNanos)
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
                    if (dtSec > 0f) {
                        val cycleDist = textWidthPx + marqueeGapPx
                        scrollOffsetPx = (scrollOffsetPx + scrollSpeedPxPerSec * dtSec) % cycleDist
                        invalidate()
                    }
                    Choreographer.getInstance().postFrameCallback(this)
                }

                else -> {
                    val overflow = (textWidthPx - boxW + 4f * density).coerceAtLeast(0f)
                    val scrollTimeMs = max(1400f, min((lineDurationMs - 1100L).toFloat(), overflow / density * 26f))
                    val t = ((timeline.elapsedMs - MarqueeTimeline.HOLD_MS) / scrollTimeMs).coerceIn(0f, 1f)
                    if (t > 0f) {
                        scrollOffsetPx = overflow * t
                        invalidate()
                    }
                    if (t < 1f) Choreographer.getInstance().postFrameCallback(this)
                    else timeline.pause(frameTimeNanos)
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
            invalidateShaderCache()
            invalidate()
        }
        if (changed) {
            glyphsDirty = true
            textWidthPx = if (text.isEmpty()) 0f else textPaint.measureText(text)
            updateScrollMode()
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
            bidi = if (newText.isNotEmpty() && Bidi.requiresBidi(newText.toCharArray(), 0, newText.length)) {
                Bidi(newText, Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT)
            } else null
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
            stopScrollLoop()
            timeline.reset()
            lineProgress = 0f
            updateScrollMode()
        }
        invalidate()
    }

    /** Word timing is a fractional UTF-16 offset. Interpolate only between shaped grapheme edges. */
    fun setLineProgress(progress: Float, isTimed: Boolean, charProgress: Float = -1f) {
        val clampedRatio = progress.coerceIn(0f, 1f)
        val exactSungPx = if (charProgress >= 0f && text.isNotEmpty() && textWidthPx > 0f) {
            if (charProgress >= text.length) textWidthPx else shapedGlyphs().advances.distanceAt(charProgress)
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
                targetScrollOffsetPx = syncedTarget(boxW)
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

    private fun shapedGlyphs(): GlyphMotionRenderer {
        val renderer = glyphs ?: GlyphMotionRenderer().also { glyphs = it }
        if (glyphsDirty) {
            renderer.reset(text, textPaint, bidi)
            glyphsDirty = false
        }
        return renderer
    }

    private fun syncedTarget(boxW: Float): Float {
        val overflow = (textWidthPx - boxW + 4f * density).coerceAtLeast(0f)
        // Keep 62% of the viewport ahead in the active reading direction.
        val run = if (bidi == null) null else shapedGlyphs().advances.runAt(lastExactSungPx)
        val x = run?.visualX(lastExactSungPx) ?: lastExactSungPx
        val anchorX = boxW * if (run?.rtl == true) 0.62f else 0.38f
        return (x - anchorX).coerceIn(0f, overflow)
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
        this.bidi = other.bidi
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
        if (!timeline.running) return
        timeline.pause(System.nanoTime())
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    private fun ensureScrollLoopRunning() {
        if (timeline.running || !canAnimate()) return
        val withHold = !forceLoop && !(syncScrollToLyric && hasTimedProgress)
        val delay = timeline.start(System.nanoTime(), withHold) ?: return
        Choreographer.getInstance().postFrameCallbackDelayed(frameCallback, delay)
    }

    private fun restartScrollMode() {
        stopScrollLoop()
        updateScrollMode()
    }

    private fun updateScrollMode() {
        val boxW = (width - paddingLeft - paddingRight).toFloat()
        if (!canAnimate() || boxW <= 0f || textWidthPx <= 0f) {
            stopScrollLoop()
            return
        }
        val isOverflow = textWidthPx > boxW + 2f * density
        if (!isOverflow && !forceLoop) {
            stopScrollLoop()
            scrollOffsetPx = 0f
            targetScrollOffsetPx = 0f
            return
        }

        if (forceLoop) {
            ensureScrollLoopRunning()
        } else if (syncScrollToLyric && hasTimedProgress) {
            targetScrollOffsetPx = syncedTarget(boxW)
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
                val target = syncedTarget(boxW)
                targetScrollOffsetPx = target
                if (timeline.elapsedMs < 180f) {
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
        updateScrollMode()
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

    private fun prepareTextPaint(run: GlyphAdvances.Run? = null) {
        shaderOrigin = 0f
        if (!karaokeEnabled || textWidthPx <= 0f) {
            textPaint.shader = null
            textPaint.color = litColor
            return
        }
        val p = karaokeProgress.coerceIn(0f, 1f)
        when {
            p <= UNLIT_EDGE || (run != null && lastExactSungPx <= run.start) -> {
                textPaint.shader = null
                textPaint.color = unlitColor
            }
            p >= LIT_EDGE || (run != null && lastExactSungPx >= run.end) -> {
                textPaint.shader = null
                textPaint.color = litColor
            }
            else -> {
                if (cachedShaderLit != litColor || cachedShaderUnlit != unlitColor) {
                    cachedKaraokeShader = null
                    cachedRtlShader = null
                    cachedShaderLit = litColor
                    cachedShaderUnlit = unlitColor
                }
                // Keep shaders immutable. Translate the canvas and compensate the text origin.
                shaderOrigin = run?.visualX(lastExactSungPx) ?: p * textWidthPx
                textPaint.color = litColor
                textPaint.shader = if (run?.rtl == true) {
                    cachedRtlShader ?: LinearGradient(0f, 0f, -3f * density, 0f, litColor, unlitColor, Shader.TileMode.CLAMP)
                        .also { cachedRtlShader = it }
                } else {
                    cachedKaraokeShader ?: LinearGradient(0f, 0f, 3f * density, 0f, litColor, unlitColor, Shader.TileMode.CLAMP)
                        .also { cachedKaraokeShader = it }
                }
            }
        }
    }

    fun drawDrumNeighbor(canvas: Canvas, line: String, alpha: Float) {
        textPaint.shader = null
        textPaint.color = applyAlpha(customLit ?: litColorBase, alpha)
        canvas.drawText(line, 0f, -(textPaint.ascent() + textPaint.descent()) * 0.5f, textPaint)
    }

    private fun drawCopy(canvas: Canvas, start: Float, baseline: Float) {
        val partial = karaokeEnabled && karaokeProgress > UNLIT_EDGE && karaokeProgress < LIT_EDGE
        val runs = if (bidi != null && partial) shapedGlyphs().advances.visualRuns else null
        if (runs == null || runs.size <= 1) {
            prepareTextPaint(runs?.firstOrNull())
            drawShapedCopy(canvas, start, baseline)
            return
        }
        // Mixed directions can have disjoint lit regions. Clip the complete shaped line to
        // visible runs, giving only the active run a gradient in its own reading direction.
        val em = textPaint.textSize
        for (i in runs.indices) {
            val run = runs[i]
            val left = start + run.left - if (i == 0) em else 0f
            val right = start + run.right + if (i == runs.lastIndex) em else 0f
            if (right <= 0f || left >= width) continue
            canvas.save()
            canvas.clipRect(left, -em, right, height + em)
            prepareTextPaint(run)
            drawShapedCopy(canvas, start, baseline)
            canvas.restore()
        }
    }

    private fun drawShapedCopy(canvas: Canvas, start: Float, baseline: Float) {
        canvas.save()
        canvas.translate(start + shaderOrigin, 0f)
        val flipping = motionMode == AnimationMode.WAVE_3D && (waveProgress < 1f || pausedForOutgoing)
        val lifting = motionMode.movesGlyphs && hasTimedProgress && !pausedForOutgoing &&
            lastExactSungPx > 0f && lastExactSungPx < textWidthPx
        if (flipping || lifting) {
            shapedGlyphs().draw(canvas, text, textPaint, baseline, motionMode,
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
