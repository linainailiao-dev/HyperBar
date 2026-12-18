package com.hyperlyric.status.statusgrid.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusIconFilterTest {

    @Test
    fun excludesSignalNetworkBatteryClockAndPrivacyIcons() {
        val excludedSlots = listOf(
            "wifi", "wifi_calling", "mobile", "mobile_1", "mobile_2",
            "airplane", "network_speed", "battery", "clock",
            "privacy", "camera", "microphone", "mic_camera", "demo"
        )
        for (slot in excludedSlots) {
            assertFalse(
                "Slot $slot must stay excluded from 2x2 status icon grid",
                StatusIconFilter.shouldGroupStatusIcon(
                    slot = slot,
                    simpleClassName = "StatusBarIconView",
                    isSignalView = false,
                    isIconVisible = true,
                    isIconBlocked = false
                )
            )
        }

        val excludedClasses = listOf(
            "ModernStatusBarWifiView",
            "ModernStatusBarMobileView",
            "StatusBarWifiView",
            "StatusBarMobileView",
            "NetworkSpeedView",
            "MiuiBatteryMeterView",
            "MiuiClock"
        )
        for (cls in excludedClasses) {
            assertFalse(
                "Class $cls must stay excluded even if slot is null",
                StatusIconFilter.shouldGroupStatusIcon(
                    slot = null,
                    simpleClassName = cls,
                    isSignalView = false,
                    isIconVisible = true,
                    isIconBlocked = false
                )
            )
        }
    }

    @Test
    fun excludesHiddenBlockedOrSignalFlaggedViews() {
        assertFalse(
            StatusIconFilter.shouldGroupStatusIcon(
                slot = "bluetooth",
                simpleClassName = "StatusBarIconView",
                isSignalView = true,
                isIconVisible = true,
                isIconBlocked = false
            )
        )
        assertFalse(
            StatusIconFilter.shouldGroupStatusIcon(
                slot = "alarm_clock",
                simpleClassName = "StatusBarIconView",
                isSignalView = false,
                isIconVisible = false,
                isIconBlocked = false
            )
        )
        assertFalse(
            StatusIconFilter.shouldGroupStatusIcon(
                slot = "nfc",
                simpleClassName = "StatusBarIconView",
                isSignalView = false,
                isIconVisible = true,
                isIconBlocked = true
            )
        )
    }

    @Test
    fun includesCommonRightSideSystemStatusIconsAndBindableViews() {
        val allowedSlots = listOf(
            "bluetooth", "alarm_clock", "mute", "volume", "nfc",
            "vpn", "hotspot", "headset", "location", "zen", "volte", "hd"
        )
        for (slot in allowedSlots) {
            assertTrue(
                "Slot $slot should be groupable",
                StatusIconFilter.shouldGroupStatusIcon(
                    slot = slot,
                    simpleClassName = "StatusBarIconView",
                    isSignalView = false,
                    isIconVisible = true,
                    isIconBlocked = false
                )
            )
        }
        // HyperOS 4 ModernStatusBarView single bindable status icons (e.g. satellite/modern indicators)
        assertTrue(
            StatusIconFilter.shouldGroupStatusIcon(
                slot = "satellite",
                simpleClassName = "SingleBindableStatusBarIconView",
                isSignalView = false,
                isIconVisible = true,
                isIconBlocked = false
            )
        )
    }
}
