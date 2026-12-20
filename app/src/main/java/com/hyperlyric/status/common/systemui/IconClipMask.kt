package com.hyperlyric.status.common.systemui

import android.graphics.Rect
import android.view.View
import java.lang.ref.WeakReference

internal data class ClipWindow(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    fun intersect(other: ClipWindow): ClipWindow {
        val l = maxOf(left, other.left)
        val t = maxOf(top, other.top)
        val r = minOf(right, other.right)
        val b = minOf(bottom, other.bottom)
        return if (l >= r || t >= b) EMPTY else ClipWindow(l, t, r, b)
    }

    companion object { val EMPTY = ClipWindow(0, 0, 0, 0) }
}

/** Keep one snapshot across width changes and full suppression, including RTL clips. */
internal class RestorableClip(private val yieldOnChange: Boolean = true) {
    private var previous: ClipWindow? = null
    private var applied: ClipWindow? = null
    private var relinquished = false
    val ownsEmpty: Boolean get() = applied == ClipWindow.EMPTY
    var insetLeft: Int = 0
        private set

    fun update(current: ClipWindow?, request: ClipWindow): ClipWindow? {
        if (applied != null && current != applied) {
            // SystemUI took over. Ordering must leave its animation alone until release.
            applied = null
            insetLeft = 0
            relinquished = yieldOnChange
        }
        if (relinquished) return current
        if (applied == null) previous = current
        insetLeft = request.left
        return (previous?.intersect(request) ?: request).also { applied = it }
    }

    fun restore(current: ClipWindow?): ClipWindow? {
        val result = if (applied != null && current == applied) previous else current
        previous = null
        applied = null
        insetLeft = 0
        relinquished = false
        return result
    }
}

/** Suppress only drawing, leaving visibility, alpha and icon callbacks untouched. */
internal class IconClipMask(view: View, yieldOnChange: Boolean = false) {
    private val viewRef = WeakReference(view)
    private val state = RestorableClip(yieldOnChange)
    private val scratch = Rect()
    val ownsEmpty: Boolean get() = state.ownsEmpty
    val insetLeft: Int get() = state.insetLeft

    fun apply() = set(ClipWindow.EMPTY)

    fun limitWidth(width: Int, height: Int, allocated: Int, rtl: Boolean) {
        set(if (rtl) ClipWindow(width - allocated, 0, width, height) else ClipWindow(0, 0, allocated, height))
    }

    fun restore() = set(null)

    private fun set(request: ClipWindow?) {
        val view = viewRef.get() ?: return
        val current = if (!view.getClipBounds(scratch)) null else with(scratch) {
            if (left == 0 && top == 0 && right == 0 && bottom == 0) ClipWindow.EMPTY
            else ClipWindow(left, top, right, bottom)
        }
        val next = if (request == null) state.restore(current) else state.update(current, request)
        if (current != next) {
            view.clipBounds = next?.let {
                scratch.set(it.left, it.top, it.right, it.bottom)
                scratch
            }
        }
    }
}
