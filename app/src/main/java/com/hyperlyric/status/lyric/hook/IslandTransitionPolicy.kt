package com.hyperlyric.status.lyric.hook

import android.view.View

/**
 * Pure timing and transition rules for smoothing status bar lyric visibility and width changes
 * when HyperOS hides/restores the Super Island or notification shade.
 *
 * Kept pure Kotlin so every shade/island race condition is covered by offline JVM tests.
 */
internal object IslandTransitionPolicy {

    /**
     * Grace window before releasing island avoidance on `islandShowing: true -> false`.
     * Prevents the lyric from abruptly flashing wide or popping visible right before the
     * notification shade finishes hiding the status bar clock.
     *
     * Note: `false -> true` is NEVER delayed so the lyric yields immediately to incoming islands.
     */
    const val ISLAND_RELEASE_DEBOUNCE_MS = 140L

    /**
     * Brief hold window when the status bar clock returns (`false -> true`) after a shade close
     * and a Super Island had been showing right before the shade hid it. Avoids expanding to full
     * width and immediately snapping narrow when `DynamicIslandController` restores the island
     * ~40–150 ms after the clock becomes visible.
     */
    const val SHADE_RETURN_ISLAND_HOLD_MS = 200L

    /** Smooth hide/show durations for shade and island transitions (no harsh snap or heavy bounce). */
    const val GENTLE_SHOW_DURATION_MS = 280L
    const val GENTLE_HIDE_DURATION_MS = 200L
    const val GENTLE_START_SCALE = 0.84f
    const val GENTLE_END_SCALE = 0.84f

    /** Smooth width interpolation durations in [BilingualLyricView]. */
    const val WIDTH_EXPAND_DURATION_MS = 280L
    const val WIDTH_SHRINK_DURATION_MS = 220L
    const val WIDTH_ANIM_THRESHOLD_DP = 4f
    const val GLOW_SHADER_QUANTIZE_DP = 8f

    enum class VisibilityTransition {
        NONE,
        SHOW_IMMEDIATE,
        SHOW_ANIMATE,
        HIDE_IMMEDIATE,
        HIDE_ANIMATE
    }

    /**
     * Decides how to transition lyric visibility without cancelling an already-matching in-flight
     * animation (preventing mid-fade snaps on repeated `updateClockVisibility` / `setLyricVisible` calls).
     *
     * @param animatingTargetVisible `true` if a show animation is running, `false` if a hide
     * animation is running, or `null` when idle.
     */
    fun resolveVisibilityTransition(
        shouldShow: Boolean,
        currentlyVisible: Boolean,
        animatingTargetVisible: Boolean?,
        animate: Boolean,
        sceneVisible: Boolean,
        currentAlpha: Float
    ): VisibilityTransition {
        return if (shouldShow) {
            if (animatingTargetVisible == true) {
                if (!sceneVisible) VisibilityTransition.SHOW_IMMEDIATE else VisibilityTransition.NONE
            } else if (currentlyVisible && animatingTargetVisible == null && currentAlpha >= 0.99f) {
                VisibilityTransition.NONE
            } else if (animate && sceneVisible) {
                VisibilityTransition.SHOW_ANIMATE
            } else {
                VisibilityTransition.SHOW_IMMEDIATE
            }
        } else {
            if (!currentlyVisible) {
                VisibilityTransition.NONE
            } else if (animatingTargetVisible == false) {
                if (!sceneVisible) VisibilityTransition.HIDE_IMMEDIATE else VisibilityTransition.NONE
            } else if (animate && sceneVisible) {
                VisibilityTransition.HIDE_ANIMATE
            } else {
                VisibilityTransition.HIDE_IMMEDIATE
            }
        }
    }

    /**
     * When the lyric is still active (only hidden because SystemUI set `MiuiClock` to `INVISIBLE`
     * for the notification shade, Control Center, keyguard, or fullscreen), keep `MiuiClock`
     * strictly `GONE` and keep `notification_icon_area` suppressed until the clock returns `VISIBLE`
     * or the lyric itself stops/yields to a Super Island.
     *
     * On HyperOS 4 this prevents `NotificationHeaderExpandController` from snapping
     * `notificationBigTime` (`alpha = 1f`, `animate = false`) into the top-left corner at
     * `progress = 0` (it instead cross-fades smoothly via Folme `appearance`), and prevents
     * `notification_icon_area` / the 2×2 grid from popping in and jumping sideways during pull-down
     * and collapse tails.
     */
    fun shouldHoldLyricSlotWhileClockInvisible(
        lyricEnabled: Boolean,
        lyricWantsVisible: Boolean,
        hiddenByIsland: Boolean,
        systemDesiredClockVisibility: Int
    ): Boolean = lyricEnabled && lyricWantsVisible && !hiddenByIsland &&
        systemDesiredClockVisibility == View.INVISIBLE

    /**
     * When the lyric hides the status bar clock and is currently playing a fade-out into the shade,
     * keep `MiuiClock` strictly `GONE` instead of switching it to `INVISIBLE` mid-fade; otherwise
     * `LinearLayout` immediately reserves clock width and shoves the fading lyric to the right.
     */
    fun shouldHoldClockGoneWhileHiding(
        hideClockWithLyrics: Boolean,
        hidingAnimated: Boolean,
        systemDesiredVisibility: Int
    ): Boolean = hideClockWithLyrics && hidingAnimated && systemDesiredVisibility == View.INVISIBLE

    /** Defer only `true -> false` releases while the status bar scene is currently visible. */
    fun shouldDeferIslandRelease(
        wasLyricIslandShowing: Boolean,
        nowIslandShowing: Boolean,
        systemClockVisible: Boolean
    ): Boolean = wasLyricIslandShowing && !nowIslandShowing && systemClockVisible

    /** Hold the pre-shade island footprint briefly while waiting for DynamicIslandController restore. */
    fun shouldHoldPreviousIslandOnReturn(
        hadIslandBeforeHide: Boolean,
        nowIslandShowing: Boolean,
        hasSavedRect: Boolean,
        wasHiddenByIsland: Boolean
    ): Boolean = hadIslandBeforeHide && !nowIslandShowing && (hasSavedRect || wasHiddenByIsland)
}
