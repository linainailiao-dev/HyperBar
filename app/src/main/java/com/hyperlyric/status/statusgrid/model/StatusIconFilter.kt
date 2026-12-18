package com.hyperlyric.status.statusgrid.model

/**
 * Pure classification rules deciding which children inside HyperOS's MiuiStatusIconContainer
 * should be folded into the 2x2 system status icon grid vs kept native / left to CombinedStatusHook.
 */
internal object StatusIconFilter {

    private val excludedClasses = setOf(
        "ModernStatusBarWifiView",
        "ModernStatusBarMobileView",
        "StatusBarWifiView",
        "StatusBarMobileView",
        "NetworkSpeedView",
        "MiuiBatteryMeterView",
        "MiuiClock"
    )

    private val excludedSlots = setOf(
        "wifi",
        "mobile",
        "airplane",
        "network_speed",
        "battery",
        "clock",
        "privacy",
        "camera",
        "microphone",
        "mic_camera",
        "demo"
    )

    fun isExcludedSlot(slot: String?): Boolean {
        val normalized = slot?.trim()?.lowercase().orEmpty()
        if (normalized.isEmpty()) return false
        if (normalized in excludedSlots) return true
        return normalized.startsWith("wifi") || normalized.startsWith("mobile")
    }

    fun isExcludedClass(simpleClassName: String): Boolean = simpleClassName in excludedClasses

    /**
     * Returns true iff a child view inside MiuiStatusIconContainer is a groupable system status icon
     * (e.g. Bluetooth, Alarm, Silent/Vibrate, NFC, VPN, DND, Hotspot, Headset, Location, VoLTE).
     *
     * Guarantees strict disjointness from CombinedStatusHook's NetworkSlots (wifi/mobile).
     */
    fun shouldGroupStatusIcon(
        slot: String?,
        simpleClassName: String,
        isSignalView: Boolean,
        isIconVisible: Boolean,
        isIconBlocked: Boolean
    ): Boolean {
        if (!isIconVisible || isIconBlocked || isSignalView) return false
        if (isExcludedClass(simpleClassName)) return false
        if (isExcludedSlot(slot)) return false
        return true
    }
}
