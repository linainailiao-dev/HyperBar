package com.hyperlyric.status.lyric.hook

import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Test

class ClockVisibilityPolicyTest {

    @Test fun miuiClockVisibilityMatchesSystemPrecedence() {
        assertEquals(View.VISIBLE, ClockVisibilityPolicy.resolveMiuiClockVisibility(View.VISIBLE, View.VISIBLE))
        assertEquals(View.INVISIBLE, ClockVisibilityPolicy.resolveMiuiClockVisibility(View.INVISIBLE, View.VISIBLE))
        assertEquals(View.INVISIBLE, ClockVisibilityPolicy.resolveMiuiClockVisibility(View.VISIBLE, View.INVISIBLE))
        assertEquals(View.GONE, ClockVisibilityPolicy.resolveMiuiClockVisibility(View.GONE, View.VISIBLE))
        assertEquals(View.GONE, ClockVisibilityPolicy.resolveMiuiClockVisibility(View.INVISIBLE, View.GONE))
    }

    @Test fun capsuleClockKeepsStatusBarClockGoneAcrossShadeOpenAndClose() {
        // Desktop -> pull down notification shade (SystemUI sets INVISIBLE) -> close shade (SystemUI sets VISIBLE)
        for (systemDesired in listOf(View.VISIBLE, View.INVISIBLE, View.GONE)) {
            assertEquals(
                View.GONE,
                ClockVisibilityPolicy.resolveTargetClockVisibility(
                    externalClockVisible = true,
                    shouldShowLyric = false,
                    hideClockWithLyric = false,
                    systemDesiredVisibility = systemDesired
                )
            )
            assertEquals(
                View.GONE,
                ClockVisibilityPolicy.resolveTargetClockVisibility(
                    externalClockVisible = true,
                    shouldShowLyric = true,
                    hideClockWithLyric = true,
                    systemDesiredVisibility = systemDesired
                )
            )
        }
    }

    @Test fun turningOffCapsuleClockRestoresExactSystemDesiredVisibility() {
        assertEquals(
            View.VISIBLE,
            ClockVisibilityPolicy.resolveTargetClockVisibility(
                externalClockVisible = false,
                shouldShowLyric = false,
                hideClockWithLyric = true,
                systemDesiredVisibility = View.VISIBLE
            )
        )
        assertEquals(
            View.INVISIBLE,
            ClockVisibilityPolicy.resolveTargetClockVisibility(
                externalClockVisible = false,
                shouldShowLyric = false,
                hideClockWithLyric = true,
                systemDesiredVisibility = View.INVISIBLE
            )
        )
        assertEquals(
            View.GONE,
            ClockVisibilityPolicy.resolveTargetClockVisibility(
                externalClockVisible = false,
                shouldShowLyric = false,
                hideClockWithLyric = true,
                systemDesiredVisibility = View.GONE
            )
        )
    }

    @Test fun lyricHidingClockStillOverridesVisibleWithoutCapsuleClock() {
        assertEquals(
            View.GONE,
            ClockVisibilityPolicy.resolveTargetClockVisibility(
                externalClockVisible = false,
                shouldShowLyric = true,
                hideClockWithLyric = true,
                systemDesiredVisibility = View.VISIBLE
            )
        )
        assertEquals(
            View.VISIBLE,
            ClockVisibilityPolicy.resolveTargetClockVisibility(
                externalClockVisible = false,
                shouldShowLyric = true,
                hideClockWithLyric = false,
                systemDesiredVisibility = View.VISIBLE
            )
        )
    }

    @Test fun midDispatchTintIgnoresStaleSiblingSample() {
        val freshBlack = 0xFF000000.toInt()
        val staleWhite = 0xFFFFFFFF.toInt()
        assertEquals(
            freshBlack,
            ClockVisibilityPolicy.resolveStatusBarTint(
                resolvedColor = freshBlack,
                visibleSampleColor = staleWhite,
                fallbackColor = staleWhite,
                preferVisibleSample = false
            )
        )
    }

    @Test fun postDispatchTintPrefersVisibleSampleForCustomThemesWithFallback() {
        val customThemeGold = 0xFFFFD54F.toInt()
        val standardBlack = 0xFF000000.toInt()
        assertEquals(
            customThemeGold,
            ClockVisibilityPolicy.resolveStatusBarTint(
                resolvedColor = standardBlack,
                visibleSampleColor = customThemeGold,
                fallbackColor = standardBlack,
                preferVisibleSample = true
            )
        )
        assertEquals(
            standardBlack,
            ClockVisibilityPolicy.resolveStatusBarTint(
                resolvedColor = standardBlack,
                visibleSampleColor = null,
                fallbackColor = 0,
                preferVisibleSample = true
            )
        )
    }
}
