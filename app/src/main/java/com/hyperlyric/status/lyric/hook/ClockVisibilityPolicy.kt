package com.hyperlyric.status.lyric.hook

import android.view.View

/**
 * Pure visibility rules for MiuiClock on the phone status bar.
 *
 * HyperOS hides the left status bar clock with View.INVISIBLE (not GONE) while the
 * notification shade is expanded, and calls updateClockVisibility() on every open/close.
 * Evaluating desired vs. target visibility before MiuiClock.updateClockVisibility() runs
 * prevents both the 1-frame VISIBLE flash and the INVISIBLE layout-width jump.
 */
internal object ClockVisibilityPolicy {

    /** Matches MiuiClock.updateClockVisibility() precedence: GONE > INVISIBLE > VISIBLE. */
    fun resolveMiuiClockVisibility(policyVisibility: Int, multiTaskVisibility: Int): Int = when {
        policyVisibility == View.GONE || multiTaskVisibility == View.GONE -> View.GONE
        policyVisibility == View.INVISIBLE || multiTaskVisibility == View.INVISIBLE -> View.INVISIBLE
        else -> View.VISIBLE
    }

    /**
     * Resolves the visibility HyperBar wants on the phone status bar clock.
     *
     * When an external clock (capsule time) replaces the left clock, keep it strictly GONE
     * across VISIBLE/INVISIBLE transitions so shade pull-down/close never flashes or shifts
     * sibling notification icons.
     */
    fun resolveTargetClockVisibility(
        externalClockVisible: Boolean,
        shouldShowLyric: Boolean,
        hideClockWithLyric: Boolean,
        systemDesiredVisibility: Int
    ): Int {
        if (externalClockVisible) return View.GONE
        if (shouldShowLyric && hideClockWithLyric) return View.GONE
        return systemDesiredVisibility
    }

    /**
     * Resolves the status bar tint color without letting a not-yet-updated sibling TextView
     * overwrite a freshly dispatched DarkIconDispatcher color mid-loop.
     *
     * - Mid-dispatch (`preferVisibleSample = false`, inside MiuiClock.onDarkChanged): trust
     *   [resolvedColor] from MiuiClock's freshly updated fields first.
     * - Post-dispatch (`preferVisibleSample = true`, after DarkIconDispatcherImpl.applyIconTint
     *   completes): prefer [visibleSampleColor] so custom themes that override rendered text
     *   color still win immediately without waiting for a later redraw.
     */
    fun resolveStatusBarTint(
        resolvedColor: Int,
        visibleSampleColor: Int?,
        fallbackColor: Int,
        preferVisibleSample: Boolean
    ): Int {
        val resolved = resolvedColor.takeIf { it != 0 }
        val sampled = visibleSampleColor?.takeIf { it != 0 }
        val fallback = fallbackColor.takeIf { it != 0 } ?: 0
        return if (preferVisibleSample) {
            sampled ?: resolved ?: fallback
        } else {
            resolved ?: sampled ?: fallback
        }
    }
}
