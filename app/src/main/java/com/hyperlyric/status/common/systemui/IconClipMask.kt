package com.hyperlyric.status.common.systemui

import android.graphics.Rect
import android.view.View

/**
 * Suppresses only a View's drawing via an empty clipBounds while leaving visibility, alpha,
 * and SystemUI icon callbacks untouched (avoids fighting HyperOS Folme animations).
 */
internal class IconClipMask(private val view: View) {
    private var previous: Rect? = null
    private val empty = Rect()
    private val current = Rect()
    private var applied = false

    fun apply() {
        val hasClip = view.getClipBounds(current)
        if (hasClip && current == empty) return
        // An animation may have replaced our clip; restore the latest real one on exit.
        previous = if (hasClip) Rect(current) else null
        view.clipBounds = empty
        applied = true
    }

    fun restore() {
        if (applied && view.getClipBounds(current) && current == empty) view.clipBounds = previous
        applied = false
    }
}
