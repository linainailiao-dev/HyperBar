package com.hyperlyric.status.combinedstatus.hook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneClockPolicyTest {

    private fun suppress(
        isPhone: Boolean = true,
        sceneEnabled: Boolean = true,
        showTime: Boolean = true,
        hasClockText: Boolean = true,
        measuredForMerge: Boolean = true,
        hasValidLevel: Boolean = true,
        hasLayout: Boolean = true,
        orderVisible: Boolean = true,
        batterySelfVisible: Boolean = true,
        batteryAlpha: Float = 1f,
        hiddenByIsland: Boolean = false
    ) = shouldSuppressPhoneClock(
        isPhoneLocation = isPhone,
        sceneEnabled = sceneEnabled,
        showTime = showTime,
        hasClockText = hasClockText,
        measuredForMerge = measuredForMerge,
        hasValidLevel = hasValidLevel,
        hasLayout = hasLayout,
        orderVisible = orderVisible,
        batterySelfVisible = batterySelfVisible,
        batteryAlpha = batteryAlpha,
        hiddenByIsland = hiddenByIsland
    )

    @Test fun phoneCapsuleWithTimeSuppressesLeftClockEvenWhenParentHidesBar() {
        // Note: ancestor visibility (View.isShown) is intentionally not an input,
        // so shade/control-center pull-down keeps the phone clock suppressed.
        assertTrue(suppress())
    }

    @Test fun nonPhoneScenesNeverControlPhoneClock() {
        assertFalse(suppress(isPhone = false))
    }

    @Test fun orderClipReleasesClockOnlyWhenNoOtherPhoneCapsuleDrawsTime() {
        val changes = mutableListOf<Boolean>()
        val hosts = PhoneClockHosts<String> { changes.add(it) }
        hosts.update("phone", suppress())
        // An empty order clip leaves the actual View VISIBLE with alpha = 1.
        hosts.update("phone", suppress(orderVisible = false))
        assertEquals(listOf(true, false), changes)
        hosts.update("phone", suppress())
        hosts.update("second", suppress())
        hosts.update("phone", suppress(orderVisible = false))
        assertEquals(listOf(true, false, true), changes)
        hosts.update("second", suppress(hasClockText = false))
        hosts.update("second", suppress(orderVisible = false))
        assertEquals(listOf(true, false, true, false), changes)
        hosts.update("phone", suppress())
        hosts.clear()
        hosts.clear()
        assertEquals(listOf(true, false, true, false, true, false), changes)
    }

    @Test fun turningOffCapsuleOrTimeReleasesLeftClock() {
        assertFalse(suppress(sceneEnabled = false))
        assertFalse(suppress(showTime = false))
        assertFalse(suppress(hasClockText = false))
    }

    @Test fun unmeasuredOrSelfHiddenBatteryReleasesLeftClock() {
        assertFalse(suppress(measuredForMerge = false))
        assertFalse(suppress(hasValidLevel = false))
        assertFalse(suppress(hasLayout = false))
        assertFalse(suppress(batterySelfVisible = false))
        assertFalse(suppress(batteryAlpha = 0f))
        assertFalse(suppress(hiddenByIsland = true))
    }
}
