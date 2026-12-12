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

    /** Re-read the color every draw. Only the search for a new reference is throttled. */
    fun sample(icons: View?, clock: TextView? = null, header: View? = null): Int? {
        val now = SystemClock.uptimeMillis()
        val previous = reference?.get()
        if (now < nextSearch) {
            if (previous == null) return clock?.let { colorIfShown(it) }
            colorIfShown(previous)?.let { return it }
        }
        nextSearch = now + 250L
        val source = findText(icons, clocksOnly = false)
            ?: clock?.takeIf { colorIfShown(it) != null }
            ?: findText(header, clocksOnly = true)
        reference = source?.let { WeakReference(it) }
        return source?.let { opaqueColor(it) }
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
