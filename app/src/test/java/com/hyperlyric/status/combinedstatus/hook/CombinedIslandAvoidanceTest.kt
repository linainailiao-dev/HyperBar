package com.hyperlyric.status.combinedstatus.hook

import com.hyperlyric.status.combinedstatus.data.CapsuleTimes
import com.hyperlyric.status.combinedstatus.model.CombinedStatusConfig
import com.hyperlyric.status.combinedstatus.model.CombinedStyle
import com.hyperlyric.status.combinedstatus.model.SimMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CombinedIslandAvoidanceTest {

    private val density = 3f // 1dp = 3px

    @Test fun parentHeightLimitRemainsStableThroughPreDrawAndIslandUpdates() {
        val ring = CombinedStatusConfig(enabled = true, style = CombinedStyle.RING)
            .edit(CombinedStyle.RING) { it.copy(heightDp = 26) }
        val layout = CombinedIslandLayout(ring)
        val desired = (ring.active.heightDp * density).toInt()
        layout.measure(desired, resolvedHeightPx = 60, paddingPx = 0)
        layout.update(ring, 70, density)
        assertEquals(60, layout.heightLimitPx)
        assertEquals(Int.MAX_VALUE, layout.fit.maxWidthPx)
        var requests = 0
        repeat(120) { if (layout.update(ring, 70, density)) requests++ }
        assertEquals(0, requests)

        layout.measure(desired, resolvedHeightPx = 90, paddingPx = 0)
        assertTrue(layout.update(ring, 70, density))
        assertEquals(78, layout.heightLimitPx)
        assertEquals(70, layout.fit.maxWidthPx)
        assertFalse(layout.update(ring, 70, density))
        assertTrue(layout.update(ring, Int.MAX_VALUE, density))
        assertEquals(Int.MAX_VALUE, layout.fit.maxWidthPx)
        layout.measure(desired, resolvedHeightPx = 60, paddingPx = 12)
        assertTrue(layout.update(ring, 70, density))
        assertEquals(70, layout.fit.maxWidthPx)
        assertFalse(layout.update(ring, 70, density))
    }

    @Test fun hiddenOrEmptyIslandLeavesRightWidthUnconstrained() {
        assertEquals(
            Int.MAX_VALUE,
            computeRightAvailableWidthPx(
                islandShowing = false,
                islandLeft = 240, islandTop = 18, islandRight = 840, islandBottom = 96,
                anchorEndX = 1044, anchorTopY = 30, anchorBottomY = 80,
                isRtl = false, density = density
            )
        )
        assertEquals(
            Int.MAX_VALUE,
            computeRightAvailableWidthPx(
                islandShowing = true,
                islandLeft = 500, islandTop = 18, islandRight = 500, islandBottom = 96,
                anchorEndX = 1044, anchorTopY = 30, anchorBottomY = 80,
                isRtl = false, density = density
            )
        )
    }

    @Test fun nonOverlappingVerticalBandDoesNotConstrainRightIcons() {
        // Control center header sitting lower than the top Super Island band.
        assertEquals(
            Int.MAX_VALUE,
            computeRightAvailableWidthPx(
                islandShowing = true,
                islandLeft = 220, islandTop = 18, islandRight = 860, islandBottom = 96,
                anchorEndX = 1044, anchorTopY = 180, anchorBottomY = 230,
                isRtl = false, density = density
            )
        )
    }

    @Test fun ltrAndRtlComputeExactGapWithSafetyMargin() {
        // LTR: 1044 - 860 - 12 (4dp) = 172px
        assertEquals(
            172,
            computeRightAvailableWidthPx(
                islandShowing = true,
                islandLeft = 220, islandTop = 18, islandRight = 860, islandBottom = 96,
                anchorEndX = 1044, anchorTopY = 30, anchorBottomY = 80,
                isRtl = false, density = density
            )
        )
        // RTL: 220 - 36 - 12 (4dp) = 172px
        assertEquals(
            172,
            computeRightAvailableWidthPx(
                islandShowing = true,
                islandLeft = 220, islandTop = 18, islandRight = 860, islandBottom = 96,
                anchorEndX = 36, anchorTopY = 30, anchorBottomY = 80,
                isRtl = true, density = density
            )
        )
        // Overlapping island clamps at 0px
        assertEquals(
            0,
            computeRightAvailableWidthPx(
                islandShowing = true,
                islandLeft = 100, islandTop = 18, islandRight = 1050, islandBottom = 96,
                anchorEndX = 1044, anchorTopY = 30, anchorBottomY = 80,
                isRtl = false, density = density
            )
        )
    }

    @Test fun ios26ProgressivelyDropsSignalThenNetworkThenScalesThenHides() {
        val base = CombinedStatusConfig(enabled = true, style = CombinedStyle.IOS26)
        val hPx = (13 * density).toInt() // 39px -> full ~227px, noSignal ~158px, batteryOnly ~94px

        val full = resolveCombinedIslandFit(base, availableWidthPx = 270, heightLimitPx = hPx, paddingPx = 0, density = density)
        assertEquals(base, full.effectiveConfig)
        assertFalse(full.hideNetwork)
        assertFalse(full.hidden)
        assertFalse(full.isTrimmedFrom(base))

        val noSignal = resolveCombinedIslandFit(base, availableWidthPx = 180, heightLimitPx = hPx, paddingPx = 0, density = density)
        assertEquals(SimMode.NONE, noSignal.effectiveConfig.active.sim)
        assertFalse(noSignal.hideNetwork)
        assertFalse(noSignal.hidden)
        assertEquals(Int.MAX_VALUE, noSignal.maxWidthPx)
        assertTrue(noSignal.isTrimmedFrom(base))

        val batteryOnly = resolveCombinedIslandFit(base, availableWidthPx = 115, heightLimitPx = hPx, paddingPx = 0, density = density)
        assertEquals(SimMode.NONE, batteryOnly.effectiveConfig.active.sim)
        assertTrue(batteryOnly.hideNetwork)
        assertFalse(batteryOnly.hidden)
        assertEquals(Int.MAX_VALUE, batteryOnly.maxWidthPx)

        val scaledBattery = resolveCombinedIslandFit(base, availableWidthPx = 66, heightLimitPx = hPx, paddingPx = 0, density = density)
        assertEquals(SimMode.NONE, scaledBattery.effectiveConfig.active.sim)
        assertTrue(scaledBattery.hideNetwork)
        assertFalse(scaledBattery.hidden)
        assertEquals(66, scaledBattery.maxWidthPx)

        val hidden = resolveCombinedIslandFit(base, availableWidthPx = 30, heightLimitPx = hPx, paddingPx = 0, density = density)
        assertTrue(hidden.hidden)
        assertEquals(0, hidden.maxWidthPx)
    }

    @Test fun sharedClockUsesEffectiveTextAndOnlyTicksForVisibleSecondsHosts() {
        val base = CombinedStatusConfig(enabled = true, style = CombinedStyle.CAPSULE)
            .edit(CombinedStyle.CAPSULE) { it.copy(clock = true, seconds = true, heightDp = 20) }
        val times = CapsuleTimes("09:08", "09:08:07")
        fun fit(width: Int) = resolveCombinedIslandFit(base, width, 60, 0, density)
        val sequence = listOf(140, 118, 90, 140).map(::fit)
        assertEquals(listOf("09:08:07", "09:08", "", "09:08:07"), sequence.map { times.textFor(it.effectiveConfig) })
        assertEquals(listOf(true, false, false, true), sequence.map { it.needsSeconds(orderVisible = true) })
        val mirror = fit(140)
        val phone = fit(118)
        assertEquals("09:08", times.textFor(phone.effectiveConfig))
        assertEquals("09:08:07", times.textFor(mirror.effectiveConfig))
        assertTrue(phone.needsSeconds(true) || mirror.needsSeconds(true))
        assertFalse(phone.needsSeconds(true) || mirror.needsSeconds(false))
        assertFalse(mirror.copy(hidden = true).needsSeconds(true))
        assertEquals("9:08", CapsuleTimes("9:08").textFor(mirror.effectiveConfig))
    }

    @Test fun capsuleProgressivelyDropsSecondsThenTextThenScalesThenHides() {
        val base = CombinedStatusConfig(enabled = true, style = CombinedStyle.CAPSULE)
            .edit(CombinedStyle.CAPSULE) { it.copy(clock = true, seconds = true, heightDp = 20) }
        val hPx = (20 * density).toInt() // 60px -> seconds 127px, clock 113px, compact 77px

        val full = resolveCombinedIslandFit(base, availableWidthPx = 140, heightLimitPx = hPx, paddingPx = 0, density = density)
        assertTrue(full.effectiveConfig.showSeconds)
        assertFalse(full.hidden)

        val noSeconds = resolveCombinedIslandFit(base, availableWidthPx = 118, heightLimitPx = hPx, paddingPx = 0, density = density)
        assertTrue(noSeconds.effectiveConfig.showTime)
        assertFalse(noSeconds.effectiveConfig.showSeconds)
        assertFalse(noSeconds.hidden)

        val compact = resolveCombinedIslandFit(base, availableWidthPx = 90, heightLimitPx = hPx, paddingPx = 0, density = density)
        assertFalse(compact.effectiveConfig.showTime)
        assertFalse(compact.effectiveConfig.batteryInside)
        assertEquals(Int.MAX_VALUE, compact.maxWidthPx)
        assertFalse(compact.hidden)

        val scaled = resolveCombinedIslandFit(base, availableWidthPx = 60, heightLimitPx = hPx, paddingPx = 0, density = density)
        assertEquals(60, scaled.maxWidthPx)
        assertFalse(scaled.hidden)

        val hidden = resolveCombinedIslandFit(base, availableWidthPx = 30, heightLimitPx = hPx, paddingPx = 0, density = density)
        assertTrue(hidden.hidden)
    }

    @Test fun ringAndCrescentScaleDownAndHideWhenSpaceRunsOut() {
        val ring = CombinedStatusConfig(enabled = true, style = CombinedStyle.RING)
            .edit(CombinedStyle.RING) { it.copy(heightDp = 20) }
        val hPx = (20 * density).toInt() // 60px

        val full = resolveCombinedIslandFit(ring, availableWidthPx = 70, heightLimitPx = hPx, paddingPx = 0, density = density)
        assertEquals(Int.MAX_VALUE, full.maxWidthPx)
        assertFalse(full.hidden)

        val scaled = resolveCombinedIslandFit(ring, availableWidthPx = 48, heightLimitPx = hPx, paddingPx = 0, density = density)
        assertEquals(48, scaled.maxWidthPx)
        assertFalse(scaled.hidden)

        val hidden = resolveCombinedIslandFit(ring, availableWidthPx = 30, heightLimitPx = hPx, paddingPx = 0, density = density)
        assertTrue(hidden.hidden)
    }

    @Test fun disabledAvoidIslandKeepsOriginalLayoutRegardlessOfIslandRect() {
        val base = CombinedStatusConfig(enabled = true, style = CombinedStyle.IOS26, avoidIsland = false)
        val fit = resolveCombinedIslandFit(base, availableWidthPx = 10, heightLimitPx = 39, paddingPx = 0, density = density)
        assertEquals(base, fit.effectiveConfig)
        assertFalse(fit.hideNetwork)
        assertFalse(fit.hidden)
        assertEquals(Int.MAX_VALUE, fit.maxWidthPx)
    }

    @Test fun ios26WithoutBaseNetworkSlotKeepsSignalInTighterWidth() {
        val base = CombinedStatusConfig(enabled = true, style = CombinedStyle.IOS26)
            .edit(CombinedStyle.IOS26) { it.copy(showNetworkLabel = false) }
        val hPx = (13 * density).toInt() // 39px -> [Signal][Battery] ~162px, [Battery] ~94px

        val fitsWithSignal = resolveCombinedIslandFit(
            base, availableWidthPx = 180, heightLimitPx = hPx, paddingPx = 0, density = density, baseShowNetwork = false
        )
        assertEquals(base, fitsWithSignal.effectiveConfig)
        assertEquals(SimMode.BOTH, fitsWithSignal.effectiveConfig.active.sim)
        assertFalse(fitsWithSignal.hideNetwork)
        assertFalse(fitsWithSignal.hidden)
        assertFalse(fitsWithSignal.isTrimmedFrom(base))

        val batteryOnly = resolveCombinedIslandFit(
            base, availableWidthPx = 115, heightLimitPx = hPx, paddingPx = 0, density = density, baseShowNetwork = false
        )
        assertEquals(SimMode.NONE, batteryOnly.effectiveConfig.active.sim)
        assertFalse(batteryOnly.hideNetwork)
        assertFalse(batteryOnly.hidden)
        assertEquals(Int.MAX_VALUE, batteryOnly.maxWidthPx)
        assertTrue(batteryOnly.isTrimmedFrom(base))

        val scaledBattery = resolveCombinedIslandFit(
            base, availableWidthPx = 66, heightLimitPx = hPx, paddingPx = 0, density = density, baseShowNetwork = false
        )
        assertEquals(SimMode.NONE, scaledBattery.effectiveConfig.active.sim)
        assertFalse(scaledBattery.hideNetwork)
        assertFalse(scaledBattery.hidden)
        assertEquals(66, scaledBattery.maxWidthPx)
    }
}
