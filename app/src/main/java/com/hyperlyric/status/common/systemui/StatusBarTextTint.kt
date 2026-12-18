package com.hyperlyric.status.common.systemui

import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.lang.ref.WeakReference

/** Reads SystemUI's rendered text, never a theme's light/dark field names or a feature's custom color. */
internal class StatusBarTextTint {
    private val clip = Rect()
    private var reference: WeakReference<TextView>? = null
    private var nextSearch = 0L

    fun reset() {
        reference = null
        nextSearch = 0L
    }

    val hasReference: Boolean get() = reference != null

    /** This path is safe in the low-frequency pre-draw fallback: it can never walk the tree. */
    fun cachedColor(): Int? {
        val source = reference?.get()
        val color = source?.let { colorIfShown(it) }
        if (color == null) reference = null
        return color
    }

    fun sample(icons: View?, clock: TextView? = null, header: View? = null): Int? {
        cachedColor()?.let { return it }
        val now = SystemClock.uptimeMillis()
        if (now < nextSearch) {
            // A GONE clock can become visible before the next search. It is already a direct reference.
            if (clock == null) return null
            val color = colorIfShown(clock) ?: return null
            reference = WeakReference(clock)
            return color
        }
        val source = findText(icons, clocksOnly = false)
            ?: clock?.takeIf { colorIfShown(it) != null }
            ?: findText(header, clocksOnly = true)
        reference = source?.let { WeakReference(it) }
        // Only demand-driven calls can retry. Avoid 4s backoff during transient pull-down fade-ins
        // where ancestor alpha is temporarily below 0.5f.
        val fadingIn = isFading(icons) || isFading(header)
        nextSearch = if (source == null && !fadingIn) now + 4_000L else 0L
        return source?.let { opaqueColor(it) }
    }

    private fun isFading(root: View?): Boolean {
        if (root == null || !root.isShown) return false
        var node: View? = root
        while (node != null) {
            if (node.visibility == View.VISIBLE && node.alpha < .5f) return true
            node = node.parent as? View
        }
        return false
    }

    private fun visible(view: View): Boolean = view.visibility == View.VISIBLE && view.alpha >= .5f &&
        !(view.getClipBounds(clip) && clip.isEmpty)

    private fun opaqueColor(view: TextView): Int? {
        if (view.width <= 0 || view.height <= 0 || view.text.isNullOrBlank()) return null
        val color = view.currentTextColor
        return if (Color.alpha(color) >= 0x80) color or Color.BLACK else null
    }

    private fun colorIfShown(view: TextView): Int? {
        if (!view.isAttachedToWindow) return null
        var node: View? = view
        while (node != null) {
            if (!visible(node)) return null
            node = node.parent as? View
        }
        return opaqueColor(view)
    }

    private fun findText(root: View?, clocksOnly: Boolean): TextView? {
        if (root == null || !root.isShown) return null
        var budget = 300
        val queue = ArrayDeque<View>()
        queue.addLast(root)
        while (queue.isNotEmpty() && budget-- > 0) {
            val v = queue.removeFirst()
            if (!visible(v)) continue
            if (v is TextView && (!clocksOnly || v.javaClass.simpleName == "MiuiClock") &&
                colorIfShown(v) != null) return v
            if (v is ViewGroup) for (i in 0 until v.childCount) queue.addLast(v.getChildAt(i))
        }
        return null
    }
}
