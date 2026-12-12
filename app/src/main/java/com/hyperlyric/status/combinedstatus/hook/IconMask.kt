package com.hyperlyric.status.combinedstatus.hook

import android.graphics.Rect
import android.view.View

/** Leave visibility, alpha and icon callbacks to SystemUI; suppress only the original drawing. */
internal class IconMask(private val view: View) {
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
