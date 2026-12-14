package com.hyperlyric.status.combinedstatus.hook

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
