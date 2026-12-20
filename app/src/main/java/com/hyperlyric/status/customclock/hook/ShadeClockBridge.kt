package com.hyperlyric.status.customclock.hook

import android.content.res.Configuration
import android.graphics.Canvas
import android.view.View
import android.view.ViewTreeObserver
import android.widget.TextView
import com.hyperlyric.status.customclock.renderer.CustomClockDrawable
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

/** Follow the real transformed header, not a timer. A scale/translation animation can
 * reuse a display list without calling TextView.onDraw; switch that list before draw. */
internal class ShadeClockBridge(
    header: TextView,
    private val findStatus: (TextView) -> TextView?
) : ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener, CustomClockDrawable.Transition {
    private val headerRef = WeakReference(header)
    private var observer: ViewTreeObserver? = null
    private var target: WeakReference<TextView>? = null
    private val headerXY = IntArray(2)
    private val statusXY = IntArray(2)
    private var sx = 1f
    private var sy = 1f
    private var x = 0f
    private var y = 0f
    private var progress = 0f
    private var slotWidth = 0
    private var slotHeight = 0

    init {
        header.addOnAttachStateChangeListener(this)
        if (header.isAttachedToWindow) onViewAttachedToWindow(header)
    }

    override fun onViewAttachedToWindow(v: View) {
        if (observer?.isAlive == true) return
        observer = v.viewTreeObserver.also { it.addOnPreDrawListener(this) }
    }

    override fun onViewDetachedFromWindow(v: View) {
        observer?.takeIf { it.isAlive }?.removeOnPreDrawListener(this)
        observer = null
        target = null
    }

    fun dispose() {
        val header = headerRef.get() ?: return
        header.removeOnAttachStateChangeListener(this)
        if (target != null) header.invalidate()
        onViewDetachedFromWindow(header)
    }

    override fun onPreDraw(): Boolean {
        val header = headerRef.get() ?: return true
        if (!update(header) && target != null) {
            target = null
            header.invalidate()
        }
        return true
    }

    private fun update(header: TextView): Boolean {
        if (!header.isShown || header.windowVisibility != View.VISIBLE || header.alpha <= 0f ||
            header.width <= 0 || header.height <= 0 ||
            header.resources.configuration.orientation != Configuration.ORIENTATION_PORTRAIT
        ) return false
        val status = findStatus(header) ?: return false
        // Different SystemUI windows can expose distinct Display instances for the same screen.
        val displayId = header.display?.displayId ?: return false
        if (!status.isAttachedToWindow || status.visibility == View.GONE ||
            status.width <= 0 || status.height <= 0 || status.display?.displayId != displayId
        ) return false
        var scaleX = 1f
        var scaleY = 1f
        var parent: View? = header
        while (parent != null) {
            if (parent.rotation != 0f || parent.alpha <= 0f) return false
            scaleX *= parent.scaleX
            scaleY *= parent.scaleY
            parent = parent.parent as? View
        }
        if (!scaleX.isFinite() || !scaleY.isFinite() || scaleX <= 0f || scaleY <= 0f) return false
        header.getLocationOnScreen(headerXY)
        status.getLocationOnScreen(statusXY)
        val p = ShadeClockHandoff.progress(
            headerXY[1] + header.height * scaleY / 2f, statusXY[1] + status.height / 2f,
            status.height, header.textSize * scaleY, status.textSize
        )
        if (p <= 0f) return false
        val dx = (statusXY[0] - headerXY[0]).toFloat()
        val dy = (statusXY[1] - headerXY[1]).toFloat()
        if (dx >= header.width * scaleX || dx + status.width <= 0f) return false
        val active = target?.get() === status
        if (!active || sx != scaleX || sy != scaleY || x != dx || y != dy || progress != p ||
            slotWidth != status.width || slotHeight != status.height
        ) {
            if (!active) target = WeakReference(status)
            sx = scaleX
            sy = scaleY
            x = dx
            y = dy
            progress = p
            slotWidth = status.width
            slotHeight = status.height
            header.invalidate()
        }
        return true
    }

    fun transitioningClock(): TextView? = target?.get()

    fun draw(canvas: Canvas, block: (CustomClockDrawable.Transition?) -> Boolean): Boolean {
        val saved = canvas.save()
        try {
            canvas.scale(1f / sx, 1f / sy)
            canvas.translate(x, y)
            return block(if (progress < 1f) this else null)
        } finally {
            canvas.restoreToCount(saved)
        }
    }

    // The canvas is now in status-clock pixels. Put both versions of the digits at the
    // same interpolated anchor, not at two different Y positions during the fade.
    override fun apply(canvas: Canvas, timeX: Float, timeY: Float, timeWidth: Float, textPx: Float): Float {
        val header = headerRef.get() ?: return 1f
        val layout = header.layout ?: return 1f
        if (layout.lineCount != 1 || layout.width <= 0 || layout.height <= 0) return 1f
        val nativeWidth = layout.getLineWidth(0)
        if (nativeWidth <= 0f) return 1f
        val nativeX = (layout.getLineLeft(0) + layout.getLineRight(0)) * .5f
        val baselineOffset = (header.paint.ascent() + header.paint.descent()) * .5f
        val nativeY = layout.getLineBaseline(0) + baselineOffset
        val fromX = (header.totalPaddingLeft + nativeX - header.scrollX) * sx - x
        val fromY = (header.baseline + baselineOffset - header.scrollY) * sy - y
        val cx = ShadeClockHandoff.mix(fromX, timeX, progress)
        val cy = ShadeClockHandoff.mix(fromY, timeY, progress)
        // Bound the width correction for split hours/minutes and custom formats with seconds.
        val fontRatio = if (textPx > 0f) header.textSize * sy / textPx else 1f
        val widthRatio = if (timeWidth > 0f) (nativeWidth * sx / timeWidth)
            .coerceIn(fontRatio * .8f, fontRatio * 1.2f) else 1f
        val scaleX = ShadeClockHandoff.mix(widthRatio, 1f, progress)
        val scaleY = ShadeClockHandoff.mix(fontRatio, 1f, progress)
        val saved = canvas.save()
        try {
            canvas.translate(cx, cy)
            canvas.scale(sx * scaleX / widthRatio, sy * scaleY / fontRatio)
            canvas.translate(-nativeX, -nativeY)
            // Reuse the actual system typeface and spans; never mutate the TextView paint.
            canvas.saveLayerAlpha(0f, 0f, layout.width.toFloat(), layout.height.toFloat(),
                ((1f - progress) * 255f).roundToInt())
            layout.draw(canvas)
        } finally {
            canvas.restoreToCount(saved)
        }
        canvas.translate(cx, cy)
        canvas.scale(scaleX, scaleY)
        canvas.translate(-timeX, -timeY)
        return progress
    }
}
