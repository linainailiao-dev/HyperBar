package com.hyperlyric.status.combinedstatus.hook

import android.view.View
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryHostRecoveryTest {
    @Test
    fun chargingSuperIslandPreservesMasksWhileBatteryIsInvisible() {
        assertTrue(
            shouldPreserveMasksWhileHidden(
                batteryVisibility = View.INVISIBLE,
                isAddBatteryIsland = true,
                islandShowing = true,
                activeFitHidden = false
            )
        )
        assertTrue(
            shouldPreserveMasksWhileHidden(
                batteryVisibility = View.INVISIBLE,
                isAddBatteryIsland = true,
                islandShowing = false,
                activeFitHidden = true
            )
        )
        // Privacy indicator / GONE must release sibling masks
        assertFalse(
            shouldPreserveMasksWhileHidden(
                batteryVisibility = View.GONE,
                isAddBatteryIsland = true,
                islandShowing = true,
                activeFitHidden = true
            )
        )
        // Hidden outside charging island must release sibling masks
        assertFalse(
            shouldPreserveMasksWhileHidden(
                batteryVisibility = View.INVISIBLE,
                isAddBatteryIsland = false,
                islandShowing = true,
                activeFitHidden = true
            )
        )
        // Safety net: if both island flags are false, release sibling masks
        assertFalse(
            shouldPreserveMasksWhileHidden(
                batteryVisibility = View.INVISIBLE,
                isAddBatteryIsland = true,
                islandShowing = false,
                activeFitHidden = false
            )
        )
    }

    @Test
    fun postChargingIslandStaleZeroDimensionsTriggerRecoveryLayout() {
        // Stale width=0 / drawHeight=0 left over from activeFit.hidden after charging island closes
        assertTrue(
            shouldRequestRecoveryLayout(
                enabled = true,
                measuredForMerge = true,
                activeFitHidden = false,
                batteryWidth = 0,
                batteryHeight = 40,
                cachedDrawHeight = 0
            )
        )
        // Stale cached drawHeight=0 even if native battery width is non-zero
        assertTrue(
            shouldRequestRecoveryLayout(
                enabled = true,
                measuredForMerge = true,
                activeFitHidden = false,
                batteryWidth = 80,
                batteryHeight = 40,
                cachedDrawHeight = 0
            )
        )
        // Unmeasured after transient tight widthSpec
        assertTrue(
            shouldRequestRecoveryLayout(
                enabled = true,
                measuredForMerge = false,
                activeFitHidden = false,
                batteryWidth = 80,
                batteryHeight = 40,
                cachedDrawHeight = 36
            )
        )
        // Intentionally hidden by active Super Island avoidance -> no recovery loop
        assertFalse(
            shouldRequestRecoveryLayout(
                enabled = true,
                measuredForMerge = true,
                activeFitHidden = true,
                batteryWidth = 0,
                batteryHeight = 40,
                cachedDrawHeight = 0
            )
        )
        // Healthy measured state
        assertFalse(
            shouldRequestRecoveryLayout(
                enabled = true,
                measuredForMerge = true,
                activeFitHidden = false,
                batteryWidth = 210,
                batteryHeight = 40,
                cachedDrawHeight = 39
            )
        )
        // Scene disabled -> do not force layout
        assertFalse(
            shouldRequestRecoveryLayout(
                enabled = false,
                measuredForMerge = false,
                activeFitHidden = false,
                batteryWidth = 0,
                batteryHeight = 0,
                cachedDrawHeight = 0
            )
        )
    }

    @Test
    fun anchorIsNotPoisonedByChargingIslandFolmeOrHiddenState() {
        assertTrue(
            canRefreshAnchor(
                isShown = true,
                visibility = View.VISIBLE,
                isAddBatteryIsland = false,
                scaleX = 1f,
                width = 210,
                height = 40,
                hasExistingAnchor = true
            )
        )
        assertFalse(
            canRefreshAnchor(
                isShown = true,
                visibility = View.VISIBLE,
                isAddBatteryIsland = true,
                scaleX = 1f,
                width = 210,
                height = 40,
                hasExistingAnchor = true
            )
        )
        assertFalse(
            canRefreshAnchor(
                isShown = true,
                visibility = View.VISIBLE,
                isAddBatteryIsland = false,
                scaleX = 0.2f,
                width = 210,
                height = 40,
                hasExistingAnchor = true
            )
        )
        assertFalse(
            canRefreshAnchor(
                isShown = false,
                visibility = View.INVISIBLE,
                isAddBatteryIsland = false,
                scaleX = 1f,
                width = 210,
                height = 40,
                hasExistingAnchor = true
            )
        )
        // Do not overwrite an existing anchor when temporarily collapsed to 0px width
        assertFalse(
            canRefreshAnchor(
                isShown = true,
                visibility = View.VISIBLE,
                isAddBatteryIsland = false,
                scaleX = 1f,
                width = 0,
                height = 40,
                hasExistingAnchor = true
            )
        )
        // Initial bootstrap when no anchor exists yet
        assertTrue(
            canRefreshAnchor(
                isShown = true,
                visibility = View.VISIBLE,
                isAddBatteryIsland = false,
                scaleX = 1f,
                width = 0,
                height = 40,
                hasExistingAnchor = false
            )
        )
    }
}
