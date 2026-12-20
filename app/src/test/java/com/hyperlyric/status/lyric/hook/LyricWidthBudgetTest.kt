package com.hyperlyric.status.lyric.hook

import com.hyperlyric.status.common.systemui.minimumLyricSlotPx
import org.junit.Assert.assertEquals
import org.junit.Test

class LyricWidthBudgetTest {
    private fun budget(
        width: Int = -2,
        weight: Float = 0f,
        measured: Int? = null,
        cutout: Int? = null,
        icons: Int? = null,
        reserved: Int = 12,
    ) = resolveLyricWidthBudget(
        layoutWidth = width, weight = weight, allocatedWidth = measured,
        containerStart = 12, parentEnd = 360, estimatedWidth = 158,
        cutoutStart = cutout, iconStart = icons, reservedWidth = reserved,
    )

    @Test fun wrapContentIgnoresItsOwnPreviousWidth() {
        val expected = LyricWidthBudget(246, LyricWidthSource.ICONS)
        assertEquals(expected, budget(measured = 52, icons = 270))
        assertEquals(expected, budget(measured = 230, icons = 270))
    }

    @Test fun centerCutoutStillLimitsTheWidth() {
        assertEquals(LyricWidthBudget(140, LyricWidthSource.CUTOUT), budget(cutout = 164, icons = 270))
    }

    @Test fun fixedAndWeightedContainersKeepTheirAllocatedBoundary() {
        assertEquals(LyricWidthBudget(112, LyricWidthSource.FIXED), budget(width = 124, icons = 270))
        assertEquals(LyricWidthBudget(138, LyricWidthSource.WEIGHTED), budget(width = 0, weight = 1f, measured = 150, icons = 270))
    }

    @Test fun beforeWeightAllocationUsesAnIndependentEstimate() {
        assertEquals(LyricWidthBudget(146, LyricWidthSource.ESTIMATE), budget(width = 0, weight = 1f))
    }

    @Test fun smallRealGapIsNotExpandedByAMinimumWidth() {
        assertEquals(LyricWidthBudget(11, LyricWidthSource.ICONS), budget(icons = 100, reserved = 77))
        assertEquals(LyricWidthBudget(0, LyricWidthSource.CUTOUT), budget(cutout = 65, icons = 100, reserved = 77))
    }

    @Test fun reservedClockAndGridSpaceIsSubtractedOnce() {
        assertEquals(LyricWidthBudget(176, LyricWidthSource.ICONS), budget(icons = 270, reserved = 82))
    }

    @Test fun stableBudgetRecoversAtThresholdAndNeverClaimsEmptyContent() {
        val min = minimumLyricSlotPx(2.5f)
        assertEquals(70, min)
        assertEquals(LyricSlot.HIDDEN, resolveLyricSlot(false, min, 400))
        assertEquals(LyricSlot.HIDDEN, resolveLyricSlot(true, min, 68))
        assertEquals(LyricSlot.AVAILABLE, resolveLyricSlot(true, min, 70))
        assertEquals(LyricSlot.AVAILABLE, resolveLyricSlot(true, min, 400))
        assertEquals(LyricSlot.HIDDEN, resolveLyricSlot(true, min, 0, parentLimitPx = 400))
    }

    @Test fun probeUntilParentGrantsTheSlotWithoutMaskingNativeViews() {
        val min = minimumLyricSlotPx(1f)
        assertEquals(LyricSlot.AVAILABLE, resolveLyricSlot(true, min, 150))
        assertEquals(LyricSlot.PROBE_PARENT, resolveLyricSlot(true, min, 150, 0))
        assertEquals(LyricSlot.PROBE_PARENT, resolveLyricSlot(true, min, 150, 27))
        assertEquals(LyricSlot.AVAILABLE, resolveLyricSlot(true, min, 150, 28))
        assertEquals(LyricSlot.HIDDEN, resolveLyricSlot(false, min, 150, 0))
        assertEquals(0, budget(width = 0, weight = 1f, measured = 0).pixels)
    }

    @Test fun orderedTargetCanRecoverFromAnEmptyNativeParentOnlyWithRealBudget() {
        val min = minimumLyricSlotPx(1f)
        val limit = lyricParentLimitPx(ordered = true, parentPx = 0, minimumPx = min)
        assertEquals(LyricSlot.AVAILABLE, resolveLyricSlot(true, min, 28, limit))
        assertEquals(LyricSlot.HIDDEN, resolveLyricSlot(true, min, 27, limit))
        assertEquals(0, lyricParentLimitPx(false, 0, min))
        assertEquals(36, lyricParentLimitPx(true, 36, min))
    }

    @Test fun leftCoverNeedsSpaceForTextAndCoexistingIconsAreReservedOnce() {
        val min = minimumLyricSlotPx(1f, decorationPx = 21 + 5 + 5 + 7)
        assertEquals(66, min)
        val available = budget(width = 110, reserved = 44).pixels
        assertEquals(LyricSlot.AVAILABLE, resolveLyricSlot(true, min, available))
        assertEquals(LyricSlot.HIDDEN, resolveLyricSlot(true, min, available - 1))
    }
}
