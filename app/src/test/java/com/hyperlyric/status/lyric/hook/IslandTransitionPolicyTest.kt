package com.hyperlyric.status.lyric.hook

import android.view.View
import com.hyperlyric.status.lyric.hook.IslandTransitionPolicy.VisibilityTransition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandTransitionPolicyTest {

    @Test fun keepsInFlightShowAnimationRunningWhileSceneVisible() {
        assertEquals(
            VisibilityTransition.NONE,
            IslandTransitionPolicy.resolveVisibilityTransition(
                shouldShow = true,
                currentlyVisible = true,
                animatingTargetVisible = true,
                animate = false,
                sceneVisible = true,
                currentAlpha = 0.4f
            )
        )
        assertEquals(
            VisibilityTransition.SHOW_IMMEDIATE,
            IslandTransitionPolicy.resolveVisibilityTransition(
                shouldShow = true,
                currentlyVisible = true,
                animatingTargetVisible = true,
                animate = true,
                sceneVisible = false,
                currentAlpha = 0.4f
            )
        )
    }

    @Test fun keepsInFlightHideAnimationUntilSceneTurnsInvisible() {
        assertEquals(
            VisibilityTransition.NONE,
            IslandTransitionPolicy.resolveVisibilityTransition(
                shouldShow = false,
                currentlyVisible = true,
                animatingTargetVisible = false,
                animate = false,
                sceneVisible = true,
                currentAlpha = 0.5f
            )
        )
        assertEquals(
            VisibilityTransition.HIDE_IMMEDIATE,
            IslandTransitionPolicy.resolveVisibilityTransition(
                shouldShow = false,
                currentlyVisible = true,
                animatingTargetVisible = false,
                animate = true,
                sceneVisible = false,
                currentAlpha = 0.5f
            )
        )
    }

    @Test fun reversesMidFadeHideIntoAnimatedShowOnShadeCancel() {
        assertEquals(
            VisibilityTransition.SHOW_ANIMATE,
            IslandTransitionPolicy.resolveVisibilityTransition(
                shouldShow = true,
                currentlyVisible = true,
                animatingTargetVisible = false,
                animate = true,
                sceneVisible = true,
                currentAlpha = 0.45f
            )
        )
        assertEquals(
            VisibilityTransition.SHOW_IMMEDIATE,
            IslandTransitionPolicy.resolveVisibilityTransition(
                shouldShow = true,
                currentlyVisible = true,
                animatingTargetVisible = false,
                animate = false,
                sceneVisible = true,
                currentAlpha = 0.45f
            )
        )
    }

    @Test fun animatesShowAndHideOnlyWhenEnabledAndSceneVisible() {
        assertEquals(
            VisibilityTransition.SHOW_ANIMATE,
            IslandTransitionPolicy.resolveVisibilityTransition(
                shouldShow = true,
                currentlyVisible = false,
                animatingTargetVisible = null,
                animate = true,
                sceneVisible = true,
                currentAlpha = 1f
            )
        )
        assertEquals(
            VisibilityTransition.SHOW_IMMEDIATE,
            IslandTransitionPolicy.resolveVisibilityTransition(
                shouldShow = true,
                currentlyVisible = false,
                animatingTargetVisible = null,
                animate = true,
                sceneVisible = false,
                currentAlpha = 1f
            )
        )
        assertEquals(
            VisibilityTransition.HIDE_ANIMATE,
            IslandTransitionPolicy.resolveVisibilityTransition(
                shouldShow = false,
                currentlyVisible = true,
                animatingTargetVisible = null,
                animate = true,
                sceneVisible = true,
                currentAlpha = 1f
            )
        )
        assertEquals(
            VisibilityTransition.HIDE_IMMEDIATE,
            IslandTransitionPolicy.resolveVisibilityTransition(
                shouldShow = false,
                currentlyVisible = true,
                animatingTargetVisible = null,
                animate = false,
                sceneVisible = true,
                currentAlpha = 1f
            )
        )
        assertEquals(
            VisibilityTransition.NONE,
            IslandTransitionPolicy.resolveVisibilityTransition(
                shouldShow = true,
                currentlyVisible = true,
                animatingTargetVisible = null,
                animate = true,
                sceneVisible = true,
                currentAlpha = 1f
            )
        )
        assertEquals(
            VisibilityTransition.NONE,
            IslandTransitionPolicy.resolveVisibilityTransition(
                shouldShow = false,
                currentlyVisible = false,
                animatingTargetVisible = null,
                animate = true,
                sceneVisible = true,
                currentAlpha = 1f
            )
        )
    }

    @Test fun holdsLyricSlotWhileClockInvisibleOnlyForActiveLyric() {
        assertTrue(
            IslandTransitionPolicy.shouldHoldLyricSlotWhileClockInvisible(
                lyricEnabled = true,
                lyricWantsVisible = true,
                hiddenByIsland = false,
                systemDesiredClockVisibility = View.INVISIBLE
            )
        )
        assertFalse(
            IslandTransitionPolicy.shouldHoldLyricSlotWhileClockInvisible(
                lyricEnabled = false,
                lyricWantsVisible = true,
                hiddenByIsland = false,
                systemDesiredClockVisibility = View.INVISIBLE
            )
        )
        assertFalse(
            IslandTransitionPolicy.shouldHoldLyricSlotWhileClockInvisible(
                lyricEnabled = true,
                lyricWantsVisible = false,
                hiddenByIsland = false,
                systemDesiredClockVisibility = View.INVISIBLE
            )
        )
        assertFalse(
            IslandTransitionPolicy.shouldHoldLyricSlotWhileClockInvisible(
                lyricEnabled = true,
                lyricWantsVisible = true,
                hiddenByIsland = true,
                systemDesiredClockVisibility = View.INVISIBLE
            )
        )
        assertFalse(
            IslandTransitionPolicy.shouldHoldLyricSlotWhileClockInvisible(
                lyricEnabled = true,
                lyricWantsVisible = true,
                hiddenByIsland = false,
                systemDesiredClockVisibility = View.VISIBLE
            )
        )
        assertFalse(
            IslandTransitionPolicy.shouldHoldLyricSlotWhileClockInvisible(
                lyricEnabled = true,
                lyricWantsVisible = true,
                hiddenByIsland = false,
                systemDesiredClockVisibility = View.GONE
            )
        )
    }

    @Test fun holdsClockGoneOnlyWhenInvisibleDuringAnimatedHide() {
        assertTrue(
            IslandTransitionPolicy.shouldHoldClockGoneWhileHiding(
                hideClockWithLyrics = true,
                hidingAnimated = true,
                systemDesiredVisibility = View.INVISIBLE
            )
        )
        assertFalse(
            IslandTransitionPolicy.shouldHoldClockGoneWhileHiding(
                hideClockWithLyrics = true,
                hidingAnimated = true,
                systemDesiredVisibility = View.VISIBLE
            )
        )
        assertFalse(
            IslandTransitionPolicy.shouldHoldClockGoneWhileHiding(
                hideClockWithLyrics = true,
                hidingAnimated = true,
                systemDesiredVisibility = View.GONE
            )
        )
        assertFalse(
            IslandTransitionPolicy.shouldHoldClockGoneWhileHiding(
                hideClockWithLyrics = true,
                hidingAnimated = false,
                systemDesiredVisibility = View.INVISIBLE
            )
        )
        assertFalse(
            IslandTransitionPolicy.shouldHoldClockGoneWhileHiding(
                hideClockWithLyrics = false,
                hidingAnimated = true,
                systemDesiredVisibility = View.INVISIBLE
            )
        )
    }

    @Test fun defersOnlyVisibleTrueToFalseIslandRelease() {
        assertTrue(
            IslandTransitionPolicy.shouldDeferIslandRelease(
                wasLyricIslandShowing = true,
                nowIslandShowing = false,
                systemClockVisible = true
            )
        )
        assertFalse(
            IslandTransitionPolicy.shouldDeferIslandRelease(
                wasLyricIslandShowing = false,
                nowIslandShowing = true,
                systemClockVisible = true
            )
        )
        assertFalse(
            IslandTransitionPolicy.shouldDeferIslandRelease(
                wasLyricIslandShowing = true,
                nowIslandShowing = false,
                systemClockVisible = false
            )
        )
        assertFalse(
            IslandTransitionPolicy.shouldDeferIslandRelease(
                wasLyricIslandShowing = false,
                nowIslandShowing = false,
                systemClockVisible = true
            )
        )
    }

    @Test fun holdsPreviousIslandOnReturnOnlyWhenPreShadeFootprintExists() {
        assertTrue(
            IslandTransitionPolicy.shouldHoldPreviousIslandOnReturn(
                hadIslandBeforeHide = true,
                nowIslandShowing = false,
                hasSavedRect = true,
                wasHiddenByIsland = false
            )
        )
        assertTrue(
            IslandTransitionPolicy.shouldHoldPreviousIslandOnReturn(
                hadIslandBeforeHide = true,
                nowIslandShowing = false,
                hasSavedRect = false,
                wasHiddenByIsland = true
            )
        )
        assertFalse(
            IslandTransitionPolicy.shouldHoldPreviousIslandOnReturn(
                hadIslandBeforeHide = true,
                nowIslandShowing = false,
                hasSavedRect = false,
                wasHiddenByIsland = false
            )
        )
        assertFalse(
            IslandTransitionPolicy.shouldHoldPreviousIslandOnReturn(
                hadIslandBeforeHide = true,
                nowIslandShowing = true,
                hasSavedRect = true,
                wasHiddenByIsland = true
            )
        )
        assertFalse(
            IslandTransitionPolicy.shouldHoldPreviousIslandOnReturn(
                hadIslandBeforeHide = false,
                nowIslandShowing = false,
                hasSavedRect = true,
                wasHiddenByIsland = true
            )
        )
    }
}
