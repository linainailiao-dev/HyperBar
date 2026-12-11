package com.hyperlyric.status.lyric

import com.hyperlyric.status.xposed.LyricWidthBudget
import com.hyperlyric.status.xposed.LyricWidthSource
import com.hyperlyric.status.xposed.resolveLyricWidthBudget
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
}
