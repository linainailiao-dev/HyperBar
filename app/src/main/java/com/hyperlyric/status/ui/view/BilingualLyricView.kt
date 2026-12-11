package com.hyperlyric.status.ui.view

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import com.hyperlyric.status.model.AnimationMode
import com.hyperlyric.status.model.LyricConfig
import com.hyperlyric.status.model.LyricLine
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Root status bar bilingual lyric container.
 * Uses zero XML/app resources so it runs natively inside com.android.systemui
 * as well as inside the companion app's live Compose preview.
 */
class BilingualLyricView(context: Context) : FrameLayout(context) {

    private val density = resources.displayMetrics.density

    private var config: LyricConfig = LyricConfig()
    private var tintColor: Int = Color.WHITE
    private var baseTypeface: Typeface? = null
    private var availableSafeWidthPx: Int = Int.MAX_VALUE
    private var islandActive: Boolean = false
    private var islandMaxWidthPx: Int = Int.MAX_VALUE
    private var screenInteractive: Boolean = true

    private var currentMain: String = ""
    private var currentSub: String = ""
    private var currentLineDurationMs: Long = 4000L
    private var currentTrackLines: List<LyricLine> = emptyList()
    private var currentLineIndex: Int = 0

    // Stage for standard / marquee-infinite dual-layer animations
    private val stageContainer = FrameLayout(context).apply {
        clipChildren = false
        clipToPadding = false
    }
    private val currentLayer = LyricLayerView(context)
    private var outgoingLayer: LyricLayerView? = null
    private val activeAnimators = mutableListOf<Animator>()

    // Stage for vertical-infinite continuous ticker
    private val verticalTicker = VerticalInfiniteTickerView(context).apply {
        visibility = GONE
    }

    // Optional frosted glass micro-pill paint
    private val pillFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val pillStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val pillRect = RectF()

    private val easeOutQuint = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    private val easeInOut = PathInterpolator(0.4f, 0f, 0.6f, 1f)
    private val springOvershoot = OvershootInterpolator(1.55f)

    init {
        isClickable = false
        isFocusable = false
        clipChildren = true
        clipToPadding = false
        setWillNotDraw(false)

        stageContainer.addView(
            currentLayer,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL)
        )
        addView(
            stageContainer,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )
        addView(
            verticalTicker,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )

        updatePillPaints()
        applyConfig(config)
    }

    fun setBaseTypeface(typeface: Typeface?) {
        if (this.baseTypeface == typeface) return
        this.baseTypeface = typeface
        currentLayer.applyConfig(config, typeface)
        verticalTicker.applyConfig(config, typeface)
        requestLayout()
    }

    fun setAvailableSafeWidthPx(widthPx: Int) {
        val safe = widthPx.coerceAtLeast((56 * density).roundToInt())
        if (availableSafeWidthPx != safe) {
            availableSafeWidthPx = safe
            requestLayout()
        }
    }

    fun setIslandConstraint(active: Boolean, maxWidthPx: Int = Int.MAX_VALUE) {
        if (islandActive != active || islandMaxWidthPx != maxWidthPx) {
            islandActive = active
            islandMaxWidthPx = maxWidthPx
            currentLayer.mainLine.requestLayout()
            currentLayer.subLine.requestLayout()
            currentLayer.requestLayout()
            verticalTicker.requestLayout()
            requestLayout()
            invalidate()
        }
    }

    fun setTintColor(color: Int) {
        if (tintColor == color) return
        tintColor = color
        currentLayer.setTintColor(color)
        outgoingLayer?.setTintColor(color)
        verticalTicker.setTintColor(color)
        updatePillPaints()
        invalidate()
    }

    fun setScreenInteractive(interactive: Boolean) {
        screenInteractive = interactive
        currentLayer.setScreenInteractive(interactive)
        verticalTicker.setScreenInteractive(interactive)
    }

    private var configAppliedOnce: Boolean = false

    fun applyConfig(newConfig: LyricConfig) {
        if (configAppliedOnce && newConfig == config) return
        configAppliedOnce = true
        val prevMode = config.animationMode
        config = newConfig

        val padX = if (config.glassPillEnabled) (7f * density).roundToInt() else 0
        setPadding(padX, (2f * density).roundToInt(), padX, (2f * density).roundToInt())

        currentLayer.applyConfig(config, baseTypeface)
        currentLayer.setTintColor(tintColor)
        verticalTicker.applyConfig(config, baseTypeface)
        verticalTicker.setTintColor(tintColor)

        val isVertical = config.animationMode == AnimationMode.VERTICAL_INFINITE
        stageContainer.visibility = if (isVertical) GONE else VISIBLE
        verticalTicker.visibility = if (isVertical) VISIBLE else GONE

        if (isVertical) {
            clearOutgoingAndAnimations()
            refreshVerticalTickerLines(resetScroll = prevMode != AnimationMode.VERTICAL_INFINITE)
        } else {
            // Re-apply current text to reflect showTranslation / karaoke / marquee config changes immediately
            if (currentMain.isNotEmpty() || currentSub.isNotEmpty()) {
                currentLayer.setContent(
                    main = currentMain,
                    sub = currentSub,
                    showTranslation = config.showTranslation,
                    durationMs = currentLineDurationMs,
                    resetScroll = (prevMode != config.animationMode)
                )
            }
        }

        updatePillPaints()
        requestLayout()
        invalidate()
    }

    fun setTrackLinesForVerticalMode(lines: List<LyricLine>, startIndex: Int = 0) {
        if (lines == currentTrackLines && startIndex == currentLineIndex) return
        currentTrackLines = lines
        currentLineIndex = startIndex
        if (config.animationMode == AnimationMode.VERTICAL_INFINITE) {
            refreshVerticalTickerLines(resetScroll = true)
        }
    }

    fun updateLyricLine(
        main: String,
        sub: String,
        durationMs: Long = 4000L,
        animate: Boolean = true,
        lineIndex: Int = currentLineIndex,
        isTimed: Boolean = false
    ) {
        val cleanMain = main.trim()
        val cleanSub = sub.trim()
        val sameLine = (cleanMain == currentMain && cleanSub == currentSub)

        currentLineIndex = lineIndex
        currentLineDurationMs = durationMs.coerceAtLeast(800L)

        if (config.animationMode == AnimationMode.VERTICAL_INFINITE) {
            currentMain = cleanMain
            currentSub = cleanSub
            if (currentTrackLines.isEmpty() && cleanMain.isNotEmpty()) {
                verticalTicker.setLines(
                    listOf(LyricLine(0L, durationMs, cleanMain, cleanSub)),
                    startIndex = 0,
                    resetScroll = !sameLine
                )
            } else if (!sameLine) {
                refreshVerticalTickerLines(resetScroll = true)
            }
            requestLayout()
            return
        }

        if (sameLine) return

        val hadPrev = currentMain.isNotEmpty() || currentSub.isNotEmpty()
        val shouldAnimate = animate && hadPrev && config.animationMode != AnimationMode.NONE && visibility == VISIBLE

        clearOutgoingAndAnimations()

        if (shouldAnimate) {
            spawnOutgoingSnapshot()
        }

        currentMain = cleanMain
        currentSub = cleanSub
        currentLayer.resetVisualState()
        currentLayer.setContent(
            main = cleanMain,
            sub = cleanSub,
            showTranslation = config.showTranslation,
            durationMs = currentLineDurationMs,
            resetScroll = true
        )
        currentLayer.setLineProgress(if (isTimed) 0f else 1f, isTimed = isTimed)

        if (shouldAnimate) {
            runEnterAndExitAnimations()
        }

        requestLayout()
        invalidate()
    }

    fun updateLineProgress(progress: Float, isTimed: Boolean, charProgress: Float = -1f) {
        if (config.animationMode != AnimationMode.VERTICAL_INFINITE) {
            val effectiveProgress = if (config.karaokeEnabled || isTimed) progress else 1f
            currentLayer.setLineProgress(effectiveProgress, isTimed, if (isTimed) charProgress else -1f)
        }
    }

    fun clearContent() {
        clearOutgoingAndAnimations()
        currentMain = ""
        currentSub = ""
        currentTrackLines = emptyList()
        currentLayer.setContent("", "", showTranslation = false, durationMs = 4000L, resetScroll = true)
        verticalTicker.setLines(emptyList(), 0, resetScroll = true)
        requestLayout()
    }

    private fun refreshVerticalTickerLines(resetScroll: Boolean) {
        val list = if (currentTrackLines.isNotEmpty()) {
            currentTrackLines
        } else if (currentMain.isNotEmpty()) {
            listOf(LyricLine(0L, currentLineDurationMs, currentMain, currentSub))
        } else {
            emptyList()
        }
        verticalTicker.setLines(list, currentLineIndex, resetScroll)
    }

    private fun spawnOutgoingSnapshot() {
        val out = LyricLayerView(context)
        out.copyFrom(currentLayer)
        stageContainer.addView(
            out,
            0,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL)
        )
        outgoingLayer = out
    }

    private fun clearOutgoingAndAnimations() {
        for (anim in activeAnimators) {
            anim.cancel()
        }
        activeAnimators.clear()
        currentLayer.resetVisualState()
        outgoingLayer?.let { out ->
            out.resetVisualState()
            stageContainer.removeView(out)
        }
        outgoingLayer = null
    }

    private fun runEnterAndExitAnimations() {
        val dur = config.swapDurationMs.toLong()
        val out = outgoingLayer
        val incoming = currentLayer

        val cleanupOutgoing = Runnable {
            out?.let {
                it.resetVisualState()
                stageContainer.removeView(it)
            }
            if (outgoingLayer === out) outgoingLayer = null
        }

        when (config.animationMode) {
            AnimationMode.SLIDE_UP -> {
                val shift = 10f * density
                incoming.alpha = 0f
                incoming.translationY = shift
                incoming.animate().alpha(1f).translationY(0f).setDuration(dur).setInterpolator(easeOutQuint).start()

                out?.animate()?.alpha(0f)?.translationY(-shift)?.setDuration(dur)?.setInterpolator(easeInOut)
                    ?.withEndAction(cleanupOutgoing)?.start()
            }

            AnimationMode.SLIDE_DOWN -> {
                val shift = 10f * density
                incoming.alpha = 0f
                incoming.translationY = -shift
                incoming.animate().alpha(1f).translationY(0f).setDuration(dur).setInterpolator(easeOutQuint).start()

                out?.animate()?.alpha(0f)?.translationY(shift)?.setDuration(dur)?.setInterpolator(easeInOut)
                    ?.withEndAction(cleanupOutgoing)?.start()
            }

            AnimationMode.BLUR_FOCUS -> {
                incoming.alpha = 0f
                incoming.scaleX = 1.04f
                incoming.scaleY = 1.04f
                incoming.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(dur).setInterpolator(easeOutQuint).start()

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val blurIn = ValueAnimator.ofFloat(6f * density, 0f).apply {
                        duration = dur
                        interpolator = easeOutQuint
                        addUpdateListener { va ->
                            val r = va.animatedValue as Float
                            incoming.setRenderEffect(
                                if (r > 0.3f) RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP) else null
                            )
                        }
                        addListener(object : AnimatorListenerAdapter() {
                            override fun onAnimationEnd(animation: Animator) {
                                incoming.setRenderEffect(null)
                            }
                        })
                    }
                    activeAnimators.add(blurIn)
                    blurIn.start()
                }

                out?.let { o ->
                    o.animate().alpha(0f).scaleX(0.95f).scaleY(0.95f).setDuration(dur)
                        .setInterpolator(DecelerateInterpolator()).withEndAction(cleanupOutgoing).start()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        val blurOut = ValueAnimator.ofFloat(0f, 5f * density).apply {
                            duration = dur
                            addUpdateListener { va ->
                                val r = va.animatedValue as Float
                                if (r > 0.3f) {
                                    o.setRenderEffect(RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP))
                                }
                            }
                        }
                        activeAnimators.add(blurOut)
                        blurOut.start()
                    }
                }
            }

            AnimationMode.STAGGER_BILINGUAL -> {
                val shift = 9f * density
                incoming.mainLine.alpha = 0f
                incoming.mainLine.translationY = shift
                incoming.mainLine.animate().alpha(1f).translationY(0f).setDuration(dur).setInterpolator(easeOutQuint).start()

                if (incoming.subLine.visibility == VISIBLE) {
                    incoming.subLine.alpha = 0f
                    incoming.subLine.translationY = shift
                    incoming.subLine.animate().alpha(1f).translationY(0f)
                        .setStartDelay((dur * 0.22f).toLong())
                        .setDuration(dur).setInterpolator(easeOutQuint).start()
                }

                out?.animate()?.alpha(0f)?.translationY(-10f * density)
                    ?.setDuration((dur * 0.85f).toLong())
                    ?.setInterpolator(DecelerateInterpolator())
                    ?.withEndAction(cleanupOutgoing)?.start()
            }

            AnimationMode.SPRING_SCALE -> {
                incoming.alpha = 0f
                incoming.scaleX = 0.84f
                incoming.scaleY = 0.84f
                incoming.animate().alpha(1f).scaleX(1f).scaleY(1f)
                    .setDuration((dur * 1.15f).toLong())
                    .setInterpolator(springOvershoot).start()

                out?.animate()?.alpha(0f)?.scaleX(0.86f)?.scaleY(0.86f)
                    ?.setDuration((dur * 0.8f).toLong())
                    ?.setInterpolator(AccelerateInterpolator())
                    ?.withEndAction(cleanupOutgoing)?.start()
            }

            AnimationMode.SLIDE_LEFT -> {
                val shift = 18f * density
                incoming.alpha = 0f
                incoming.translationX = shift
                incoming.animate().alpha(1f).translationX(0f).setDuration(dur).setInterpolator(easeOutQuint).start()

                out?.animate()?.alpha(0f)?.translationX(-shift)?.setDuration(dur)?.setInterpolator(easeInOut)
                    ?.withEndAction(cleanupOutgoing)?.start()
            }

            AnimationMode.FLIP_X -> {
                val camDist = 260f * density * resources.displayMetrics.density
                incoming.cameraDistance = camDist
                incoming.alpha = 0f
                incoming.rotationX = -75f
                incoming.translationY = 5f * density
                incoming.animate().alpha(1f).rotationX(0f).translationY(0f)
                    .setDuration((dur * 1.05f).toLong())
                    .setInterpolator(easeOutQuint).start()

                out?.let { o ->
                    o.cameraDistance = camDist
                    o.animate().alpha(0f).rotationX(75f).translationY(-5f * density)
                        .setDuration((dur * 0.9f).toLong())
                        .setInterpolator(AccelerateInterpolator())
                        .withEndAction(cleanupOutgoing).start()
                }
            }

            AnimationMode.WIPE_RIGHT -> {
                incoming.alpha = 0.35f
                incoming.wipeProgress = 0f
                incoming.animate().alpha(1f).setDuration((dur * 1.1f).toLong()).setInterpolator(easeOutQuint).start()
                val wipeAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = (dur * 1.1f).toLong()
                    interpolator = easeOutQuint
                    addUpdateListener { va ->
                        incoming.wipeProgress = va.animatedValue as Float
                    }
                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            incoming.wipeProgress = 1f
                        }
                    })
                }
                activeAnimators.add(wipeAnim)
                wipeAnim.start()

                out?.animate()?.alpha(0f)?.setDuration((dur * 0.75f).toLong())
                    ?.setInterpolator(DecelerateInterpolator())
                    ?.withEndAction(cleanupOutgoing)?.start()
            }

            AnimationMode.CROSS_FADE,
            AnimationMode.MARQUEE_INFINITE -> {
                incoming.alpha = 0f
                incoming.animate().alpha(1f).setDuration(dur).setInterpolator(DecelerateInterpolator()).start()
                out?.animate()?.alpha(0f)?.setDuration(dur)?.setInterpolator(DecelerateInterpolator())
                    ?.withEndAction(cleanupOutgoing)?.start()
            }

            AnimationMode.VERTICAL_INFINITE,
            AnimationMode.NONE -> {
                cleanupOutgoing.run()
            }
        }
    }

    private fun updatePillPaints() {
        val luminance = (0.299 * Color.red(tintColor) + 0.587 * Color.green(tintColor) + 0.114 * Color.blue(tintColor)) / 255.0
        val isDarkTextOnLightBg = luminance < 0.5
        if (isDarkTextOnLightBg) {
            pillFillPaint.color = Color.argb(142, 255, 255, 255)
            pillStrokePaint.color = Color.argb(184, 255, 255, 255)
        } else {
            pillFillPaint.color = Color.argb(36, 255, 255, 255)
            pillStrokePaint.color = Color.argb(44, 255, 255, 255)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val configMaxW = (config.maxWidthDp * density).roundToInt()
        val islandCapW = when {
            !islandActive -> configMaxW
            islandMaxWidthPx < Int.MAX_VALUE -> min(configMaxW, islandMaxWidthPx)
            else -> min(configMaxW, (configMaxW * 0.72f).roundToInt().coerceAtLeast((72 * density).roundToInt()))
        }
        val effectiveMaxW = min(islandCapW, availableSafeWidthPx).coerceAtLeast((44 * density).roundToInt())

        val parentMode = MeasureSpec.getMode(widthMeasureSpec)
        val parentSize = MeasureSpec.getSize(widthMeasureSpec)
        val maxAllowedW = when (parentMode) {
            MeasureSpec.EXACTLY -> min(parentSize, effectiveMaxW)
            MeasureSpec.AT_MOST -> min(parentSize, effectiveMaxW)
            else -> effectiveMaxW
        }

        val desiredW = when {
            config.animationMode == AnimationMode.VERTICAL_INFINITE -> maxAllowedW
            config.animationMode == AnimationMode.MARQUEE_INFINITE -> maxAllowedW
            else -> {
                val contentW = ceil(currentLayer.getDesiredWidthPx().toDouble()).toInt() + paddingLeft + paddingRight + (4 * density).roundToInt()
                contentW.coerceIn((44 * density).roundToInt(), maxAllowedW)
            }
        }

        val finalWidthSpec = MeasureSpec.makeMeasureSpec(desiredW, MeasureSpec.EXACTLY)
        super.onMeasure(finalWidthSpec, heightMeasureSpec)
    }

    override fun onDraw(canvas: Canvas) {
        if (config.glassPillEnabled && width > 0 && height > 0) {
            val insetV = 3f * density
            val strokeHalf = pillStrokePaint.strokeWidth / 2f
            pillRect.set(
                strokeHalf,
                insetV + strokeHalf,
                width.toFloat() - strokeHalf,
                height.toFloat() - insetV - strokeHalf
            )
            val radius = 10f * density
            canvas.drawRoundRect(pillRect, radius, radius, pillFillPaint)
            canvas.drawRoundRect(pillRect, radius, radius, pillStrokePaint)
        }
        super.onDraw(canvas)
    }

    override fun onDetachedFromWindow() {
        clearOutgoingAndAnimations()
        super.onDetachedFromWindow()
    }
}
