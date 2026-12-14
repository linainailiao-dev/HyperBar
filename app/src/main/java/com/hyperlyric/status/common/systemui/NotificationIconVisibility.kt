package com.hyperlyric.status.common.systemui

import android.view.View

/** Only undo a GONE that the lyrics actually applied to this phone notification area. */
internal class NotificationAreaVisibility {
    var hiddenByLyrics = false
        private set

    fun resolve(current: Int, lyricTargetVisible: Boolean, hideWithLyrics: Boolean): Int {
        if (lyricTargetVisible && hideWithLyrics) {
            if (current == View.VISIBLE) {
                hiddenByLyrics = true
                return View.GONE
            }
            return current
        }
        val restore = hiddenByLyrics && current == View.GONE
        hiddenByLyrics = false
        return if (restore) View.VISIBLE else current
    }
}

/** Mask only the native icons, never their parent or SystemUI's animated View.alpha. */
internal class NativeNotificationMask {
    // Zero means we did not suppress an otherwise visible native layer.
    private var previous = 0f

    fun resolveTransitionAlpha(current: Float, showingGrid: Boolean): Float {
        if (showingGrid) {
            // SystemUI can reset this channel as well when finishing a keyguard transition.
            if (current != 0f) previous = current
            return 0f
        }
        val restore = previous
        previous = 0f
        return if (current == 0f) restore else current
    }
}
