package com.hyperlyric.status.lyric.renderer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Typeface
import android.view.Gravity
import android.widget.LinearLayout
import com.hyperlyric.status.lyric.model.AnimationMode
import com.hyperlyric.status.lyric.model.LyricConfig
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Holds a single bilingual pair (main lyric + optional translation line).
 * Supports horizontal wipe clipping for WIPE_RIGHT and individual row access for STAGGER_BILINGUAL.
 */
class LyricLayerView(context: Context) : LinearLayout(context) {

    private val density = resources.displayMetrics.density

    val mainLine = KaraokeMarqueeLineView(context)
    val subLine = KaraokeMarqueeLineView(context)

    var wipeProgress: Float = 1f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        clipChildren = false
        clipToPadding = false
        addView(
            mainLine,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )
        addView(
            subLine,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )
        subLine.visibility = GONE
    }

    fun applyConfig(config: LyricConfig, baseTypeface: Typeface?) {
        val forceLoop = config.animationMode == AnimationMode.MARQUEE_INFINITE
        mainLine.setCustomColors(config.lyricColors.main, config.lyricColors.unsung)
        subLine.setCustomColors(config.lyricColors.translation)
        mainLine.setMotionMode(config.animationMode)
        subLine.setMotionMode(if (config.animationMode == AnimationMode.WAVE_3D) AnimationMode.WAVE_3D else AnimationMode.NONE)
        mainLine.setStyle(
            textSizeSp = config.mainTextSizeSp,
            fontWeight = config.mainFontWeight,
            opacity = 1f,
            typeface = baseTypeface
        )
        mainLine.setKaraokeConfig(config.karaokeEnabled)
        mainLine.setMarqueeConfig(
            infinite = config.infiniteMarquee,
            syncToLyric = config.syncScrollToLyric,
            forceLoop = forceLoop,
            speedDpPerSec = config.scrollSpeedDpPerSec
        )

        subLine.setStyle(
            textSizeSp = config.subTextSizeSp,
            fontWeight = config.subFontWeight,
            opacity = config.subOpacity,
            typeface = baseTypeface
        )
        subLine.setKaraokeConfig(false)
        subLine.setMarqueeConfig(
            infinite = config.infiniteMarquee,
            syncToLyric = config.syncScrollToLyric,
            forceLoop = forceLoop,
            speedDpPerSec = config.scrollSpeedDpPerSec
        )

        val gapPx = (config.lineGapDp * density).roundToInt()
        val lp = subLine.layoutParams as LayoutParams
        if (lp.topMargin != gapPx) {
            lp.topMargin = gapPx
            subLine.layoutParams = lp
        }
    }

    fun setTintColor(color: Int) {
        mainLine.setTintColor(color)
        subLine.setTintColor(color)
    }

    fun setContent(
        main: String,
        sub: String,
        showTranslation: Boolean,
        durationMs: Long,
        resetScroll: Boolean = true
    ) {
        mainLine.setLineContent(main, durationMs, resetScroll)
        val hasSub = showTranslation && sub.isNotBlank()
        if (hasSub) {
            subLine.visibility = VISIBLE
            subLine.setLineContent(sub, durationMs, resetScroll)
        } else {
            subLine.visibility = GONE
            subLine.setLineContent("", durationMs, resetScroll = true)
        }
    }

    fun setLineProgress(progress: Float, isTimed: Boolean, charProgress: Float = -1f) {
        mainLine.setLineProgress(progress, isTimed, charProgress)
        if (subLine.visibility == VISIBLE) {
            subLine.setLineProgress(progress, isTimed, charProgress = -1f)
        }
    }

    fun getDesiredWidthPx(): Float {
        val mw = mainLine.getMeasuredTextWidthPx()
        val sw = if (subLine.visibility == VISIBLE) subLine.getMeasuredTextWidthPx() else 0f
        return max(mw, sw)
    }

    fun copyFrom(other: LyricLayerView) {
        mainLine.copyStateFrom(other.mainLine)
        if (other.subLine.visibility == VISIBLE && other.subLine.getText().isNotEmpty()) {
            subLine.visibility = VISIBLE
            subLine.copyStateFrom(other.subLine)
            val srcLp = other.subLine.layoutParams as LayoutParams
            val dstLp = subLine.layoutParams as LayoutParams
            dstLp.topMargin = srcLp.topMargin
            subLine.layoutParams = dstLp
        } else {
            subLine.visibility = GONE
        }
    }

    fun setScreenInteractive(interactive: Boolean) {
        mainLine.setScreenInteractive(interactive)
        subLine.setScreenInteractive(interactive)
    }

    fun setWaveProgress(progress: Float) {
        mainLine.setWaveProgress(progress)
        subLine.setWaveProgress(progress)
    }

    fun resetVisualState() {
        animate().cancel()
        mainLine.animate().cancel()
        subLine.animate().cancel()
        alpha = 1f
        translationX = 0f
        translationY = 0f
        scaleX = 1f
        scaleY = 1f
        rotationX = 0f
        rotationY = 0f
        resetPivot()
        setWaveProgress(1f)
        wipeProgress = 1f
        setRenderEffect(null)
        mainLine.alpha = 1f
        mainLine.translationY = 0f
        subLine.alpha = 1f
        subLine.translationY = 0f
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (wipeProgress < 0.999f) {
            val save = canvas.save()
            canvas.clipRect(0f, 0f, width * wipeProgress, height.toFloat())
            super.dispatchDraw(canvas)
            canvas.restoreToCount(save)
        } else {
            super.dispatchDraw(canvas)
        }
    }
}
