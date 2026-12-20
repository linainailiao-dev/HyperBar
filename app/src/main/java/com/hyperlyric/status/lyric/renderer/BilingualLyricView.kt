package com.hyperlyric.status.lyric.renderer

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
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
import android.widget.LinearLayout
import com.hyperlyric.status.lyric.animation.Lyric3dMotion
import com.hyperlyric.status.lyric.hook.IslandTransitionPolicy
import com.hyperlyric.status.lyric.hook.LyricSlot
import com.hyperlyric.status.lyric.hook.lyricParentLimitPx
import com.hyperlyric.status.common.systemui.LyricSlotInfo
import com.hyperlyric.status.common.systemui.minimumLyricSlotPx
import com.hyperlyric.status.lyric.hook.resolveLyricSlot
import com.hyperlyric.status.lyric.island.AlbumCoverThumbView
import com.hyperlyric.status.lyric.island.AudioWaveView
import com.hyperlyric.status.lyric.island.LeftIslandStyle
import com.hyperlyric.status.lyric.model.AnimationMode
import com.hyperlyric.status.lyric.model.LyricConfig
import com.hyperlyric.status.lyric.model.LyricLine
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Root status bar bilingual lyric container.
 * Uses zero XML/app resources so it runs natively inside com.android.systemui
 * as well as inside the companion app's live Compose preview.
 */
class BilingualLyricView(context: Context) : FrameLayout(context), LyricSlotInfo {

    private val density = resources.displayMetrics.density

    private var config: LyricConfig = LyricConfig()
    private var tintColor: Int = Color.WHITE
    private var albumAccentColor: Int = 0xFFFFB240.toInt()
    private var playbackActive: Boolean = false
    private var baseTypeface: Typeface? = null
    private var availableSafeWidthPx: Int = Int.MAX_VALUE
    private var orderedWidth = false
    private var islandActive: Boolean = false
    private var islandMaxWidthPx: Int = Int.MAX_VALUE
    private var screenInteractive: Boolean = true
    // The child views initially accept animation frames. Propagate the first hidden state too.
    private var displayActive = true
    private var continuousProgress = false
    var onDisplayChanged: (() -> Unit)? = null
    private var lastGlowShaderW: Int = 0
    private var lastGlowShaderColor: Int = 0
    private var lastGlowShaderStyle: LeftIslandStyle? = null

    private var widthAnimator: ValueAnimator? = null
    private var animatedWidthPx: Int = -1
    private var pendingWidthAnimStart: Int = -1
    private var pendingWidthAnimTarget: Int = -1
    private var lastWidthAnimTargetPx: Int = -1
    private var animateNextWidthChange: Boolean = false
    private var widthAnimGen: Int = 0
    private val startWidthAnimRunnable = Runnable {
        val start = pendingWidthAnimStart
        val target = pendingWidthAnimTarget
        pendingWidthAnimStart = -1
        pendingWidthAnimTarget = -1
        if (start <= 0 || target <= 0 || start == target || !screenInteractive || !isAttachedToWindow || visibility != VISIBLE) {
            val wasPinned = animatedWidthPx >= 0
            cancelWidthAnimation()
            if (wasPinned) {
                requestLayout()
                invalidate()
            }
            return@Runnable
        }
        val gen = ++widthAnimGen
        widthAnimator?.let { old ->
            old.removeAllUpdateListeners()
            old.removeAllListeners()
            old.cancel()
        }
        animatedWidthPx = start
        lastWidthAnimTargetPx = target
        val duration = if (target < start) {
            IslandTransitionPolicy.WIDTH_SHRINK_DURATION_MS
        } else {
            IslandTransitionPolicy.WIDTH_EXPAND_DURATION_MS
        }
        val anim = ValueAnimator.ofInt(start, target).apply {
            this.duration = duration
            interpolator = easeOutQuint
            addUpdateListener { va ->
                if (widthAnimGen != gen) return@addUpdateListener
                val next = va.animatedValue as Int
                if (next != animatedWidthPx) {
                    animatedWidthPx = next
                    requestLayout()
                    invalidate()
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                private fun finish() {
                    removeAllUpdateListeners()
                    removeAllListeners()
                    if (widthAnimGen != gen) return
                    widthAnimator = null
                    animatedWidthPx = -1
                    lastWidthAnimTargetPx = -1
                    requestLayout()
                    invalidate()
                }

                override fun onAnimationEnd(animation: Animator) = finish()
                override fun onAnimationCancel(animation: Animator) = finish()
            })
        }
        widthAnimator = anim
        anim.start()
    }

    private var currentMain: String = ""
    private var currentSub: String = ""
    private var currentLineDurationMs: Long = 4000L
    private val displayInput = LyricDisplayInput()
    private val currentTrackLines get() = displayInput.track
    private var currentLineIndex: Int = 0
    // Preserve a mid-line seed through pre-layout width changes, font updates and mode changes.
    private var lineProgress = 0f
    private var lineCharProgress = -1f
    private var lineIsTimed = false

    // Horizontal content row: [AlbumCoverThumbView] | [lyricSlot] | [AudioWaveView]
    private val contentRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    private val coverThumbView = AlbumCoverThumbView(context).apply {
        visibility = GONE
    }
    private val lyricSlot = FrameLayout(context).apply {
        clipChildren = true
        clipToPadding = false
    }
    private val audioWaveView = AudioWaveView(context).apply {
        visibility = GONE
    }

    // Stage for standard / marquee-infinite dual-layer animations
    private val motion = Lyric3dMotion()
    private var drumProgress = 1f
    private val stageContainer = object : FrameLayout(context) {
        override fun dispatchDraw(canvas: Canvas) {
            if (config.animationMode == AnimationMode.DRUM_3D) drawDrumRows(canvas)
            super.dispatchDraw(canvas)
        }
    }.apply {
        clipChildren = false
        clipToPadding = false
    }
    private val currentLayer = LyricLayerView(context)
    private val outgoing = OutgoingSlot {
        LyricLayerView(context).also { layer ->
            layer.visibility = GONE
            stageContainer.addView(layer, 0,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL))
        }
    }
    private val outgoingLayer: LyricLayerView? get() = outgoing.current
    private val blurSteps = arrayOfNulls<RenderEffect>(13)

    private fun blur(radius: Float): RenderEffect? {
        val step = (radius * 2f / density).roundToInt().coerceIn(0, blurSteps.lastIndex)
        if (step == 0) return null
        val r = step * density * 0.5f
        return blurSteps[step] ?: RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP)
            .also { blurSteps[step] = it }
    }

    private val activeAnimators = mutableListOf<Animator>()

    // Stage for vertical-infinite continuous ticker
    private val verticalTicker = VerticalInfiniteTickerView(context).apply {
        visibility = GONE
    }

    // Optional frosted glass micro-pill / Left Super Island capsule paint
    private val pillFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val pillStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.9f * density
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
        lyricSlot.addView(
            stageContainer,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )
        lyricSlot.addView(
            verticalTicker,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )

        val initCoverSize = (20f * density).roundToInt()
        contentRow.addView(
            coverThumbView,
            LinearLayout.LayoutParams(initCoverSize, initCoverSize).apply {
                marginEnd = (5f * density).roundToInt()
            }
        )
        contentRow.addView(
            lyricSlot,
            LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
        )
        contentRow.addView(
            audioWaveView,
            LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginStart = (4f * density).roundToInt()
            }
        )
        addView(
            contentRow,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )

        updatePillPaints()
        applyConfig(config)
        syncDisplayState()
    }

    fun setBaseTypeface(typeface: Typeface?) {
        if (this.baseTypeface == typeface) return
        this.baseTypeface = typeface
        currentLayer.applyConfig(config, typeface)
        verticalTicker.applyConfig(config, typeface)
        applyLineProgress()
        requestLayout()
    }

    override val replacesClock: Boolean get() = config.hideClock
    override val replacesNotifications: Boolean get() = config.hideNotificationIcons
    override val hasLyricContent: Boolean get() = currentMain.isNotEmpty() ||
        (config.animationMode != AnimationMode.VERTICAL_INFINITE && config.showTranslation && currentSub.isNotEmpty())
    override val minimumSlotPx: Int
        get() {
            val li = config.leftIsland
            if (!li.enabled) return minimumLyricSlotPx(density)
            val cover = coverThumbView.layoutParams as LinearLayout.LayoutParams
            val extra = if (li.showAlbumCover) cover.width + cover.marginEnd else 0
            return minimumLyricSlotPx(density, paddingLeft + paddingRight + extra)
        }

    private val widthBudgetPx: Int
        get() {
            val configMaxW = (config.maxWidthDp * density).roundToInt()
            val islandCapW = when {
                !islandActive -> configMaxW
                islandMaxWidthPx < Int.MAX_VALUE -> min(configMaxW, islandMaxWidthPx)
                else -> min(configMaxW, (configMaxW * 0.72f).roundToInt().coerceAtLeast((72 * density).roundToInt()))
            }
            return min(islandCapW, availableSafeWidthPx).coerceAtLeast(0)
        }

    private val parentLimitPx: Int
        get() = lyricParentLimitPx(orderedWidth, debugParentWidthPx, minimumSlotPx)

    internal val lyricSlotState: LyricSlot
        get() = resolveLyricSlot(hasLyricContent, minimumSlotPx, widthBudgetPx,
            if (visibility == GONE) null else parentLimitPx)

    val debugSafeWidthPx: Int get() = availableSafeWidthPx
    val debugIslandMaxPx: Int get() = islandMaxWidthPx
    val debugIslandActive: Boolean get() = islandActive
    var debugParentWidthPx: Int = Int.MAX_VALUE
        private set

    fun setAvailableSafeWidthPx(widthPx: Int) = setAvailableSafeWidthPx(widthPx, ordered = false)

    internal fun setAvailableSafeWidthPx(widthPx: Int, ordered: Boolean) {
        val safe = widthPx.coerceAtLeast(0)
        if (availableSafeWidthPx != safe || orderedWidth != ordered) {
            availableSafeWidthPx = safe
            orderedWidth = ordered
            requestLayout()
        }
    }

    fun isAnimatingWidth(): Boolean =
        widthAnimator?.isRunning == true || pendingWidthAnimTarget > 0 || animatedWidthPx >= 0

    fun cancelWidthAnimation() {
        val hadState = widthAnimator != null || animatedWidthPx >= 0 ||
            pendingWidthAnimStart >= 0 || pendingWidthAnimTarget >= 0 ||
            lastWidthAnimTargetPx >= 0 || animateNextWidthChange
        if (!hadState) return
        widthAnimGen++
        removeCallbacks(startWidthAnimRunnable)
        widthAnimator?.let { old ->
            old.removeAllUpdateListeners()
            old.removeAllListeners()
            old.cancel()
        }
        widthAnimator = null
        animatedWidthPx = -1
        lastWidthAnimTargetPx = -1
        pendingWidthAnimStart = -1
        pendingWidthAnimTarget = -1
        animateNextWidthChange = false
    }

    fun setIslandConstraint(active: Boolean, maxWidthPx: Int = Int.MAX_VALUE, animate: Boolean = false) {
        if (islandActive != active || islandMaxWidthPx != maxWidthPx) {
            islandActive = active
            islandMaxWidthPx = maxWidthPx
            if (animate && screenInteractive && isAttachedToWindow && visibility == VISIBLE && (animatedWidthPx > 0 || width > 0)) {
                animateNextWidthChange = true
            } else {
                cancelWidthAnimation()
            }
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
        val effectiveTextTint = effectiveTextTintColor()
        currentLayer.setTintColor(effectiveTextTint)
        outgoingLayer?.setTintColor(effectiveTextTint)
        verticalTicker.setTintColor(effectiveTextTint)
        updatePillPaints()
        invalidate()
    }

    fun setMediaVisuals(artwork: Bitmap?, accentColor: Int) {
        albumAccentColor = accentColor
        coverThumbView.setMediaArtwork(artwork, accentColor)
        audioWaveView.setAccentColor(accentColor)
        lastGlowShaderW = 0
        updatePillPaints()
        invalidate()
    }

    fun setPlaybackActive(playing: Boolean) {
        if (playbackActive == playing) return
        playbackActive = playing
        coverThumbView.setPlaying(playing)
        audioWaveView.setPlaying(playing)
    }

    fun setScreenInteractive(interactive: Boolean) {
        screenInteractive = interactive
        syncDisplayState()
    }

    fun isDisplaying(): Boolean = screenInteractive && isAttachedToWindow && isShown && windowVisibility == VISIBLE &&
        hasLyricContent && height > 0 && width >= minimumSlotPx && widthBudgetPx >= minimumSlotPx

    fun needsContinuousProgress(): Boolean = isDisplaying() && config.animationMode != AnimationMode.VERTICAL_INFINITE &&
        (currentLayer.mainLine.needsContinuousProgress() || currentLayer.subLine.needsContinuousProgress())

    private fun syncDisplayState(attached: Boolean = isAttachedToWindow) {
        val active = attached && isDisplaying()
        if (displayActive == active) return
        displayActive = active
        currentLayer.setScreenInteractive(active)
        verticalTicker.setScreenInteractive(active)
        coverThumbView.setScreenInteractive(active)
        audioWaveView.setScreenInteractive(active)
        if (!active) {
            if (outgoingLayer != null || activeAnimators.isNotEmpty()) clearOutgoingAndAnimations()
            val wasPinned = animatedWidthPx >= 0
            cancelWidthAnimation()
            if (wasPinned) requestLayout()
        }
        onDisplayChanged?.invoke()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (changedView === this && visibility == GONE) debugParentWidthPx = Int.MAX_VALUE
        syncDisplayState()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        syncDisplayState()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncDisplayState()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        syncDisplayState()
        // Actual text overflow can change after a line swap, translation toggle or island resize.
        val continuous = needsContinuousProgress()
        if (continuous != continuousProgress) {
            continuousProgress = continuous
            if (displayActive) onDisplayChanged?.invoke()
        }
    }

    private fun effectiveTextTintColor(): Int =
        if (config.leftIsland.enabled) Color.WHITE else tintColor

    private var configAppliedOnce: Boolean = false

    fun applyConfig(newConfig: LyricConfig) {
        if (configAppliedOnce && newConfig == config) return
        configAppliedOnce = true
        val prevMode = config.animationMode
        val prevConfig = config
        if (prevMode != newConfig.animationMode) clearOutgoingAndAnimations()
        if (!newConfig.enabled || prevMode != newConfig.animationMode ||
            prevConfig.maxWidthDp != newConfig.maxWidthDp || prevConfig.leftIsland != newConfig.leftIsland
        ) {
            cancelWidthAnimation()
        }
        config = newConfig

        val li = config.leftIsland
        if (li.enabled) {
            val coverSizePx = ((li.heightDp - 7.5f).coerceIn(16f, 24f) * density).roundToInt()
            val coverLp = (coverThumbView.layoutParams as LinearLayout.LayoutParams)
            if (coverLp.width != coverSizePx || coverLp.height != coverSizePx) {
                coverLp.width = coverSizePx
                coverLp.height = coverSizePx
                coverThumbView.layoutParams = coverLp
            }
            coverThumbView.setSquareStyle(li.squareAlbumCover)
            coverThumbView.visibility = if (li.showAlbumCover) VISIBLE else GONE
            audioWaveView.visibility = if (li.showAudioWave) VISIBLE else GONE

            val padStart = if (li.showAlbumCover) (4.5f * density).roundToInt() else (9f * density).roundToInt()
            val padEnd = if (li.showAudioWave) (7f * density).roundToInt() else (9f * density).roundToInt()
            setPadding(padStart, (2f * density).roundToInt(), padEnd, (2f * density).roundToInt())
        } else {
            coverThumbView.visibility = GONE
            audioWaveView.visibility = GONE
            val padX = if (config.glassPillEnabled) (7f * density).roundToInt() else 0
            setPadding(padX, (2f * density).roundToInt(), padX, (2f * density).roundToInt())
        }

        val textTint = effectiveTextTintColor()
        currentLayer.applyConfig(config, baseTypeface)
        currentLayer.setTintColor(textTint)
        outgoingLayer?.setTintColor(textTint)
        verticalTicker.applyConfig(config, baseTypeface)
        verticalTicker.setTintColor(textTint)

        val isVertical = config.animationMode == AnimationMode.VERTICAL_INFINITE
        stageContainer.visibility = if (isVertical) GONE else VISIBLE
        verticalTicker.visibility = if (isVertical) VISIBLE else GONE

        if (isVertical) {
            clearOutgoingAndAnimations()
            refreshVerticalTickerLines(resetScroll = prevMode != AnimationMode.VERTICAL_INFINITE)
        } else {
            if (prevMode == AnimationMode.VERTICAL_INFINITE) verticalTicker.setLines(emptyList(), 0, true)
            // Re-apply the active line after mode, translation or marquee changes.
            if (currentMain.isNotEmpty() || currentSub.isNotEmpty()) {
                currentLayer.setContent(
                    main = currentMain,
                    sub = currentSub,
                    showTranslation = config.showTranslation,
                    durationMs = currentLineDurationMs,
                    resetScroll = (prevMode != config.animationMode)
                )
                applyLineProgress()
            }
        }

        lastGlowShaderW = 0
        updatePillPaints()
        requestLayout()
        invalidate()
    }

    fun setTrackLinesForVerticalMode(lines: List<LyricLine>, startIndex: Int = 0) {
        val changed = lines !== currentTrackLines
        if (!changed && startIndex == currentLineIndex) return
        displayInput.useTrack(lines)
        currentLineIndex = startIndex
        if (config.animationMode == AnimationMode.DRUM_3D) stageContainer.invalidate()
        if (config.animationMode == AnimationMode.VERTICAL_INFINITE) {
            if (changed) refreshVerticalTickerLines(resetScroll = true)
            else verticalTicker.moveToLine(startIndex, resetScroll = !isDisplaying())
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
        val changedOwner = lineIsTimed != isTimed
        val sameLine = cleanMain == currentMain && cleanSub == currentSub &&
            lineIndex == currentLineIndex && !changedOwner && (isTimed || currentTrackLines.isEmpty())
        if (!sameLine) {
            lineIsTimed = isTimed
            lineProgress = if (isTimed) 0f else 1f
            lineCharProgress = -1f
        }

        if (config.animationMode == AnimationMode.DRUM_3D) stageContainer.invalidate()
        currentLineIndex = lineIndex
        currentLineDurationMs = durationMs.coerceAtLeast(800L)

        if (!isTimed || currentTrackLines.isEmpty()) {
            displayInput.useSingle(cleanMain, cleanSub, currentLineDurationMs)
        }
        if (config.animationMode == AnimationMode.VERTICAL_INFINITE) {
            currentMain = cleanMain
            currentSub = cleanSub
            if (!sameLine) {
                syncDisplayState()
                if (!hasLyricContent || width == 0) requestLayout()
            }
            if (currentTrackLines.isNotEmpty()) {
                if (!sameLine || !animate) {
                    // A hidden view cannot advance between adjacent playback events.
                    verticalTicker.moveToLine(lineIndex, resetScroll = !animate || !isDisplaying())
                }
            } else if (!sameLine) {
                refreshVerticalTickerLines(resetScroll = true)
            }
            return
        }

        if (sameLine) return

        val hadPrev = currentMain.isNotEmpty() || currentSub.isNotEmpty()
        val shouldAnimate = animate && !changedOwner && hadPrev &&
            config.animationMode != AnimationMode.NONE && isDisplaying()

        clearOutgoingAndAnimations()

        if (shouldAnimate) {
            spawnOutgoingSnapshot()
        }

        currentMain = cleanMain
        currentSub = cleanSub
        syncDisplayState()
        currentLayer.resetVisualState()
        currentLayer.setContent(
            main = cleanMain,
            sub = cleanSub,
            showTranslation = config.showTranslation,
            durationMs = currentLineDurationMs,
            resetScroll = true
        )
        applyLineProgress()

        if (shouldAnimate) {
            runEnterAndExitAnimations()
        }

        requestLayout()
        invalidate()
    }

    fun updateLineProgress(progress: Float, isTimed: Boolean, charProgress: Float = -1f) {
        lineProgress = progress
        lineIsTimed = isTimed
        lineCharProgress = if (isTimed) charProgress else -1f
        applyLineProgress()
    }

    private fun applyLineProgress() {
        if (config.animationMode == AnimationMode.VERTICAL_INFINITE) return
        val effective = if (config.karaokeEnabled || lineIsTimed) lineProgress else 1f
        currentLayer.setLineProgress(effective, lineIsTimed, lineCharProgress)
    }

    fun clearContent() {
        if (currentMain.isEmpty() && currentSub.isEmpty() && currentTrackLines.isEmpty() &&
            outgoingLayer == null && activeAnimators.isEmpty() &&
            widthAnimator == null && animatedWidthPx < 0 && !animateNextWidthChange
        ) return
        clearOutgoingAndAnimations()
        cancelWidthAnimation()
        currentMain = ""
        currentSub = ""
        syncDisplayState()
        displayInput.useTrack(emptyList())
        currentLineIndex = 0
        lineProgress = 0f
        lineCharProgress = -1f
        lineIsTimed = false
        currentLayer.setContent("", "", showTranslation = false, durationMs = 4000L, resetScroll = true)
        verticalTicker.setLines(emptyList(), 0, resetScroll = true)
        requestLayout()
    }

    private fun refreshVerticalTickerLines(resetScroll: Boolean) {
        verticalTicker.setLines(displayInput.lines, currentLineIndex, resetScroll)
    }

    private fun spawnOutgoingSnapshot() {
        val out = outgoing.acquire()
        out.copyFrom(currentLayer)
        out.visibility = VISIBLE
    }

    private fun retireOutgoing(generation: Long = outgoing.generation) {
        val out = outgoing.release(generation) ?: return
        out.resetVisualState()
        out.visibility = GONE
    }

    private fun startTracked(animator: ValueAnimator, blurTarget: View? = null) {
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                blurTarget?.setRenderEffect(null)
                activeAnimators.remove(animation)
                animator.removeAllUpdateListeners()
                animator.removeAllListeners()
            }

            override fun onAnimationCancel(animation: Animator) {
                blurTarget?.setRenderEffect(null)
            }
        })
        activeAnimators.add(animator)
        animator.start()
    }

    private fun clearOutgoingAndAnimations() {
        while (activeAnimators.isNotEmpty()) {
            val anim = activeAnimators.removeAt(activeAnimators.lastIndex)
            anim.cancel()
        }
        drumProgress = 1f
        currentLayer.resetVisualState()
        retireOutgoing()
    }

    private fun drumUnit(): Float {
        // Fit the cylinder to the actual status bar, including compact HyperOS layouts.
        return min(density, stageContainer.height / 38f).coerceAtLeast(currentLayer.height / 24f)
    }

    private fun drawDrumRows(canvas: Canvas) {
        if (currentLayer.subLine.visibility == VISIBLE || currentMain.isEmpty() ||
            currentTrackLines.getOrNull(currentLineIndex)?.main?.trim() != currentMain ||
            stageContainer.height < currentLayer.height * 1.6f) return

        fun neighbor(index: Int, distance: Float) {
            val line = currentTrackLines.getOrNull(index)?.main ?: return
            motion.sample(AnimationMode.DRUM_3D, distance)
            if (motion.alpha <= 0f) return
            canvas.save()
            canvas.translate(stageContainer.width / 2f, stageContainer.height / 2f + motion.y * drumUnit())
            canvas.scale(motion.scale, motion.scale * kotlin.math.cos(Math.toRadians(motion.degreesX.toDouble())).toFloat())
            canvas.translate(-stageContainer.width / 2f, 0f)
            currentLayer.mainLine.drawDrumNeighbor(canvas, line, motion.alpha)
            canvas.restore()
        }
        if (outgoingLayer == null) neighbor(currentLineIndex - 1, -1f)
        else neighbor(currentLineIndex - 2, -1f - drumProgress)
        neighbor(currentLineIndex + 1, 2f - drumProgress)
    }

    private fun placeRow(layer: LyricLayerView, mode: AnimationMode, distance: Float) {
        motion.sample(mode, distance)
        if (mode == AnimationMode.PAGE_3D) {
            layer.pivotX = 0f
            layer.pivotY = layer.height * 0.5f
        }
        layer.alpha = motion.alpha
        layer.translationX = motion.x * density
        layer.translationY = motion.y * if (mode == AnimationMode.DRUM_3D) drumUnit() else density
        layer.scaleX = motion.scale
        layer.scaleY = motion.scale
        layer.rotationX = motion.degreesX
        layer.rotationY = motion.degreesY
    }

    private fun animate3d(mode: AnimationMode, out: LyricLayerView, durationMs: Long, cleanup: Runnable) {
        val camera = 360f * density * density
        currentLayer.cameraDistance = camera
        out.cameraDistance = camera
        fun frame(t: Float) {
            if (mode == AnimationMode.WAVE_3D) {
                currentLayer.setWaveProgress(t)
                out.setWaveProgress(t)
            } else {
                val eased = Lyric3dMotion.ease(t)
                if (mode == AnimationMode.DRUM_3D) {
                    drumProgress = eased
                    stageContainer.invalidate()
                }
                placeRow(currentLayer, mode, 1f - eased)
                placeRow(out, mode, -eased)
            }
        }
        frame(0f)
        val swap = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = null
            addUpdateListener { frame(it.animatedFraction) }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    currentLayer.resetVisualState()
                    cleanup.run()
                    if (mode == AnimationMode.DRUM_3D) stageContainer.invalidate()
                }
            })
        }
        startTracked(swap)
    }

    private fun runEnterAndExitAnimations() {
        val dur = config.swapDurationMs.toLong()
        val out = outgoingLayer
        val incoming = currentLayer

        val generation = outgoing.generation
        val cleanupOutgoing = Runnable { retireOutgoing(generation) }

        when (config.animationMode) {
            AnimationMode.DRUM_3D, AnimationMode.FLOAT_3D, AnimationMode.DEPTH_3D,
            AnimationMode.PAGE_3D, AnimationMode.WAVE_3D -> {
                if (out != null) animate3d(config.animationMode, out, dur, cleanupOutgoing)
            }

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
                            incoming.setRenderEffect(blur(r))
                        }
                    }
                    startTracked(blurIn, incoming)
                }

                out?.let { o ->
                    o.animate().alpha(0f).scaleX(0.95f).scaleY(0.95f).setDuration(dur)
                        .setInterpolator(DecelerateInterpolator()).withEndAction(cleanupOutgoing).start()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        val blurOut = ValueAnimator.ofFloat(0f, 5f * density).apply {
                            duration = dur
                            addUpdateListener { va ->
                                val r = va.animatedValue as Float
                                o.setRenderEffect(if (outgoingLayer === o) blur(r) else null)
                            }
                        }
                        startTracked(blurOut, o)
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
                startTracked(wipeAnim)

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
        val li = config.leftIsland
        if (li.enabled) {
            when (li.style) {
                LeftIslandStyle.PURE_BLACK -> {
                    pillFillPaint.shader = null
                    pillFillPaint.color = Color.BLACK
                    pillStrokePaint.color = Color.argb(44, 255, 255, 255)
                }
                LeftIslandStyle.ALBUM_GLOW -> {
                    pillFillPaint.color = Color.BLACK
                    val r = ((Color.red(albumAccentColor) * 0.65f + 255 * 0.35f)).roundToInt().coerceIn(0, 255)
                    val g = ((Color.green(albumAccentColor) * 0.65f + 255 * 0.35f)).roundToInt().coerceIn(0, 255)
                    val b = ((Color.blue(albumAccentColor) * 0.65f + 255 * 0.35f)).roundToInt().coerceIn(0, 255)
                    pillStrokePaint.color = Color.argb(128, r, g, b)
                }
                LeftIslandStyle.FROSTED_DARK -> {
                    pillFillPaint.shader = null
                    pillFillPaint.color = Color.argb(204, 12, 15, 22)
                    pillStrokePaint.color = Color.argb(58, 255, 255, 255)
                }
            }
            return
        }

        pillFillPaint.shader = null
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
        val effectiveMaxW = widthBudgetPx

        val parentMode = MeasureSpec.getMode(widthMeasureSpec)
        val parentSize = MeasureSpec.getSize(widthMeasureSpec)
        debugParentWidthPx = if (parentMode == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE else parentSize
        val parentCap = parentLimitPx
        val maxAllowedW = min(parentCap, effectiveMaxW)

        val li = config.leftIsland
        var leftIslandExtrasW = 0
        if (li.enabled) {
            // Smart squeeze: hide equalizer wave first when another app's Super Island narrows space!
            val squeezed = maxAllowedW < (114f * density).roundToInt()
            val wantWave = li.showAudioWave && !squeezed
            val targetWaveVis = if (wantWave) VISIBLE else GONE
            if (audioWaveView.visibility != targetWaveVis) {
                audioWaveView.visibility = targetWaveVis
            }
            val coverLp = coverThumbView.layoutParams as LinearLayout.LayoutParams
            val waveLp = audioWaveView.layoutParams as LinearLayout.LayoutParams
            if (coverThumbView.visibility == VISIBLE) {
                leftIslandExtrasW += coverLp.width + coverLp.marginEnd
            }
            if (audioWaveView.visibility == VISIBLE) {
                leftIslandExtrasW += (14f * density).roundToInt() + waveLp.marginStart
            }
        }

        val minDesiredW = if (li.enabled) {
            (leftIslandExtrasW + paddingLeft + paddingRight + (36f * density).roundToInt()).coerceAtMost(maxAllowedW)
        } else {
            minimumSlotPx
        }

        val desiredW = when {
            config.animationMode == AnimationMode.VERTICAL_INFINITE -> maxAllowedW
            config.animationMode == AnimationMode.MARQUEE_INFINITE -> maxAllowedW
            else -> {
                val contentW = ceil(currentLayer.getDesiredWidthPx().toDouble()).toInt() +
                    leftIslandExtrasW + paddingLeft + paddingRight + (4 * density).roundToInt()
                contentW.coerceIn(minDesiredW.coerceAtMost(maxAllowedW), maxAllowedW)
            }
        }

        // When SystemUI has not left a readable gap, do not let the capsule draw over icons.
        val displayWidth = desiredW.takeIf { hasLyricContent && it >= minimumSlotPx } ?: 0
        val physicalCapW = min(parentCap, availableSafeWidthPx).coerceAtLeast(0)
        val threshold = (IslandTransitionPolicy.WIDTH_ANIM_THRESHOLD_DP * density).roundToInt().coerceAtLeast(1)
        val canAnimateWidth = screenInteractive && isAttachedToWindow && visibility == VISIBLE
        if (animateNextWidthChange) {
            animateNextWidthChange = false
            val startW = if (animatedWidthPx > 0) animatedWidthPx else width
            val alreadyHeadingThere = animatedWidthPx >= 0 && lastWidthAnimTargetPx >= 0 &&
                (widthAnimator?.isRunning == true || pendingWidthAnimTarget == lastWidthAnimTargetPx) &&
                abs(displayWidth - lastWidthAnimTargetPx) < threshold
            if (alreadyHeadingThere) {
                // Keep the in-flight animation running without resetting its velocity on 1px jitter.
            } else if (canAnimateWidth && startW > 0 && displayWidth > 0 && abs(displayWidth - startW) >= threshold) {
                pendingWidthAnimStart = startW
                pendingWidthAnimTarget = displayWidth
                lastWidthAnimTargetPx = displayWidth
                animatedWidthPx = startW
                removeCallbacks(startWidthAnimRunnable)
                post(startWidthAnimRunnable)
            } else {
                cancelWidthAnimation()
            }
        } else if (animatedWidthPx >= 0) {
            if (!canAnimateWidth || displayWidth == 0) {
                cancelWidthAnimation()
            } else if (lastWidthAnimTargetPx >= 0 && abs(displayWidth - lastWidthAnimTargetPx) >= threshold) {
                val startW = animatedWidthPx
                if (abs(displayWidth - startW) >= threshold) {
                    pendingWidthAnimStart = startW
                    pendingWidthAnimTarget = displayWidth
                    lastWidthAnimTargetPx = displayWidth
                    removeCallbacks(startWidthAnimRunnable)
                    post(startWidthAnimRunnable)
                } else {
                    cancelWidthAnimation()
                }
            }
        }
        val measuredW = if (animatedWidthPx >= 0) animatedWidthPx.coerceIn(0, physicalCapW) else displayWidth
        val finalWidthSpec = MeasureSpec.makeMeasureSpec(measuredW, MeasureSpec.EXACTLY)
        super.onMeasure(finalWidthSpec, heightMeasureSpec)
    }

    override fun onDraw(canvas: Canvas) {
        val li = config.leftIsland
        if (li.enabled && width > 0 && height > 0) {
            val desiredPillH = (li.heightDp * density).coerceAtMost(height.toFloat() - 2f * density).coerceAtLeast(20f * density)
            val insetV = ((height.toFloat() - desiredPillH) * 0.5f).coerceAtLeast(1f * density)
            val strokeHalf = pillStrokePaint.strokeWidth * 0.5f
            pillRect.set(
                strokeHalf,
                insetV + strokeHalf,
                width.toFloat() - strokeHalf,
                height.toFloat() - insetV - strokeHalf
            )
            val radius = (pillRect.height() * 0.5f).coerceAtLeast(10f * density)

            if (li.style == LeftIslandStyle.ALBUM_GLOW) {
                val shaderW = if (widthAnimator?.isRunning == true) {
                    val step = (IslandTransitionPolicy.GLOW_SHADER_QUANTIZE_DP * density).roundToInt().coerceAtLeast(1)
                    ((width + step / 2) / step * step).coerceAtLeast(1)
                } else {
                    width
                }
                if (lastGlowShaderW != shaderW || lastGlowShaderColor != albumAccentColor || lastGlowShaderStyle != li.style) {
                    lastGlowShaderW = shaderW
                    lastGlowShaderColor = albumAccentColor
                    lastGlowShaderStyle = li.style
                    val glowTint = Color.rgb(
                        (Color.red(albumAccentColor) * 0.30f).roundToInt(),
                        (Color.green(albumAccentColor) * 0.30f).roundToInt(),
                        (Color.blue(albumAccentColor) * 0.30f).roundToInt()
                    )
                    pillFillPaint.shader = RadialGradient(
                        pillRect.left + desiredPillH * 0.65f,
                        pillRect.centerY(),
                        (shaderW.toFloat() * 0.72f).coerceAtLeast(desiredPillH),
                        glowTint,
                        Color.BLACK,
                        Shader.TileMode.CLAMP
                    )
                }
            } else {
                pillFillPaint.shader = null
            }

            canvas.drawRoundRect(pillRect, radius, radius, pillFillPaint)
            canvas.drawRoundRect(pillRect, radius, radius, pillStrokePaint)
        } else if (config.glassPillEnabled && width > 0 && height > 0) {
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
        syncDisplayState(attached = false)
        clearOutgoingAndAnimations()
        cancelWidthAnimation()
        super.onDetachedFromWindow()
    }
}
