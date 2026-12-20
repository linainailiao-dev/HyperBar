package com.hyperlyric.status.combinedstatus.data

import android.telephony.ServiceState
import android.telephony.SubscriptionManager
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioMonitorClassificationTest {
    @Test
    fun clientWifiFilterRejectsP2pSoftApCarrierMergedAndDisabledWifiWhileKeepingLocalWifi() {
        // Normal router Wi-Fi with internet
        assertTrue(
            isClientWifiNetwork(
                wifiEnabled = true,
                isP2p = false,
                isCarrierMerged = false,
                hasWifiInfo = true,
                rssi = -58,
                hasInternet = true
            )
        )
        // Local-only car Wi-Fi / LAN / provisioning AP without internet still has real WifiInfo & RSSI
        assertTrue(
            isClientWifiNetwork(
                wifiEnabled = true,
                isP2p = false,
                isCarrierMerged = false,
                hasWifiInfo = true,
                rssi = -62,
                hasInternet = false
            )
        )
        // Phone turned Wi-Fi off and enabled its own Personal Hotspot
        assertFalse(
            isClientWifiNetwork(
                wifiEnabled = false,
                isP2p = false,
                isCarrierMerged = false,
                hasWifiInfo = true,
                rssi = -50,
                hasInternet = true
            )
        )
        // Wi-Fi Direct / P2P (Mi Share / P2P) must not masquerade as Wi-Fi
        assertFalse(
            isClientWifiNetwork(
                wifiEnabled = true,
                isP2p = true,
                isCarrierMerged = false,
                hasWifiInfo = true,
                rssi = -50,
                hasInternet = false
            )
        )
        // Carrier-merged Wi-Fi belongs to cellular
        assertFalse(
            isClientWifiNetwork(
                wifiEnabled = true,
                isP2p = false,
                isCarrierMerged = true,
                hasWifiInfo = true,
                rssi = -50,
                hasInternet = true
            )
        )
        // Non-STA SoftAP / dummy interface with INVALID_RSSI (-127) and no internet
        assertFalse(
            isClientWifiNetwork(
                wifiEnabled = true,
                isP2p = false,
                isCarrierMerged = false,
                hasWifiInfo = true,
                rssi = -127,
                hasInternet = false
            )
        )
        // Missing WifiInfo and invalid signalStrength
        assertFalse(
            isClientWifiNetwork(
                wifiEnabled = true,
                isP2p = false,
                isCarrierMerged = false,
                hasWifiInfo = false,
                rssi = Int.MIN_VALUE,
                hasInternet = true
            )
        )
    }

    @Test
    fun hotspotClassificationMatchesHyperOsMeteredAndIosVendorIeRules() {
        // Regular home/office Wi-Fi
        assertFalse(
            isHotspotWifi(
                notMeteredCapability = true,
                meteredHint = false,
                iosHotspotIe = false,
                meteredOverride = 0
            )
        )
        // Android / Xiaomi / HarmonyOS mobile hotspot clears NET_CAPABILITY_NOT_METERED
        assertTrue(
            isHotspotWifi(
                notMeteredCapability = false,
                meteredHint = false,
                iosHotspotIe = false,
                meteredOverride = 0
            )
        )
        // iOS Personal Hotspot detected via Apple vendor IE even if DHCP kept NOT_METERED
        assertTrue(
            isHotspotWifi(
                notMeteredCapability = true,
                meteredHint = false,
                iosHotspotIe = true,
                meteredOverride = 0
            )
        )
        // WifiConfiguration.meteredHint
        assertTrue(
            isHotspotWifi(
                notMeteredCapability = true,
                meteredHint = true,
                iosHotspotIe = false,
                meteredOverride = 0
            )
        )
        // Explicit user override NOT_METERED (2) wins over heuristics
        assertFalse(
            isHotspotWifi(
                notMeteredCapability = false,
                meteredHint = true,
                iosHotspotIe = true,
                meteredOverride = 2
            )
        )
        // Explicit user override METERED (1) forces hotspot icon
        assertTrue(
            isHotspotWifi(
                notMeteredCapability = true,
                meteredHint = false,
                iosHotspotIe = false,
                meteredOverride = 1
            )
        )
    }

    @Test
    fun iosHotspotVendorIeSignatureMatchesApplePersonalHotspotOnly() {
        val appleHotspot = byteArrayOf(0x00, 0x17, 0xF2.toByte(), 0x06, 0x01, 0x01, 0x03, 0x01, 0x00)
        assertTrue(hasIosHotspotVendorIe(221, appleHotspot))
        assertFalse(hasIosHotspotVendorIe(220, appleHotspot))
        assertFalse(hasIosHotspotVendorIe(221, byteArrayOf(0x00, 0x17, 0xF2.toByte(), 0x06)))
        assertFalse(hasIosHotspotVendorIe(221, byteArrayOf(0x00, 0x50, 0xF2.toByte(), 0x04, 0x01, 0x01, 0x03)))
    }

    @Test
    fun primaryWifiSelectionPrefersPrimaryInternetAndValidatedOverSecondaryLocalNetwork() {
        val slaveLocal = WifiReading(level = 4, hotspot = false, primary = false, hasInternet = false, validated = false)
        val mainHotspot = WifiReading(level = 3, hotspot = true, primary = true, hasInternet = true, validated = true)
        assertEquals(mainHotspot, selectPrimaryWifiReading(listOf(slaveLocal, mainHotspot)))

        val localPrimary = WifiReading(level = 4, hotspot = false, primary = true, hasInternet = false, validated = false)
        val internetPrimary = WifiReading(level = 2, hotspot = false, primary = true, hasInternet = true, validated = true)
        assertEquals(internetPrimary, selectPrimaryWifiReading(listOf(localPrimary, internetPrimary)))
    }

    @Test
    fun nativeLabelFallsBackOnlyWhenLastSourceClearsOrDetaches() {
        val phone = NativeNetworkLabelSource()
        val mirror = NativeNetworkLabelSource()
        val sources = mutableListOf(phone, mirror)
        fun displayed(subId: Int = 1): String? {
            val labels = mutableMapOf<Int, String>()
            sources.forEach { it.collectInto(labels) }
            return resolveNetworkLabel(labels[subId], "5G")
        }
        assertTrue(phone.update(1, "5GA"))
        assertTrue(mirror.update(1, "5GA"))
        assertTrue(phone.update(1, ""))
        assertEquals("5GA", displayed())
        sources.remove(phone)
        assertEquals("5GA", displayed())
        val rebuilt = NativeNetworkLabelSource()
        sources.add(rebuilt)
        assertTrue(rebuilt.update(1, " 5GA "))
        assertFalse(rebuilt.update(1, "5GA"))
        sources.remove(mirror)
        assertEquals("5GA", displayed())
        assertTrue(rebuilt.update(2, "5GA"))
        assertEquals("5G", displayed())
        assertEquals("5GA", displayed(2))
        sources.remove(rebuilt)
        assertEquals("5G", displayed(2))
    }

    @Test
    fun nativeNetworkLabelNormalizationAndTransitionGuardsFreshEmptyViews() {
        assertEquals("5GA", normalizeNativeNetworkLabel(" 5GA "))
        assertEquals("5G+", normalizeNativeNetworkLabel("5G+"))
        assertEquals("5G++", normalizeNativeNetworkLabel("5G++"))
        assertEquals("4G+", normalizeNativeNetworkLabel("4G+"))
        assertNull(normalizeNativeNetworkLabel(null))
        assertNull(normalizeNativeNetworkLabel(""))
        assertNull(normalizeNativeNetworkLabel("   "))
        assertNull(normalizeNativeNetworkLabel("China Mobile"))

        // Freshly attached empty Shade/Keyguard TextView must not wipe an active phone-bar label.
        assertFalse(shouldReportNativeNetworkLabelChange(null, null))
        assertFalse(shouldReportNativeNetworkLabelChange("5GA", "5GA"))
        assertTrue(shouldReportNativeNetworkLabelChange(null, "5GA"))
        assertTrue(shouldReportNativeNetworkLabelChange("5GA", "4G"))
        assertTrue(shouldReportNativeNetworkLabelChange("5GA", null))

        // Native HyperOS label always wins over the TelephonyCallback fallback when present.
        assertEquals("5GA", resolveNetworkLabel("5GA", "5G"))
        assertEquals("4G", resolveNetworkLabel("4G", "5G"))
        assertEquals("5G", resolveNetworkLabel(null, "5G"))
        assertNull(resolveNetworkLabel(null, null))
    }

    @Test
    fun dataSubscriptionPrefersActiveThenDefaultBeforeFirstSlot() {
        val invalid = SubscriptionManager.INVALID_SUBSCRIPTION_ID
        // Active data SIM wins when valid and present.
        assertEquals(3, resolveDataSubscriptionId(activeSubId = 3, defaultSubId = 2, availableSubIds = listOf(2, 3)))
        // When active data is invalid (e.g. data off / Wi-Fi / switching), keep default data SIM 2 instead of SIM 1.
        assertEquals(3, resolveDataSubscriptionId(activeSubId = invalid, defaultSubId = 3, availableSubIds = listOf(2, 3)))
        // Stale active ID not in active SIMs falls back to default data SIM.
        assertEquals(3, resolveDataSubscriptionId(activeSubId = 9, defaultSubId = 3, availableSubIds = listOf(2, 3)))
        // Both invalid falls back to slot 1, or INVALID when no SIM is present.
        assertEquals(2, resolveDataSubscriptionId(activeSubId = invalid, defaultSubId = invalid, availableSubIds = listOf(2, 3)))
        assertEquals(invalid, resolveDataSubscriptionId(activeSubId = invalid, defaultSubId = invalid, availableSubIds = emptyList()))
    }

    @Test
    fun serviceStateInServiceMatchesVoiceOrPsWwanExceptPowerOff() {
        assertFalse(isServiceStateInService(ServiceState.STATE_POWER_OFF, psWwanRegistered = true))
        assertTrue(isServiceStateInService(ServiceState.STATE_IN_SERVICE, psWwanRegistered = false))
        assertTrue(isServiceStateInService(ServiceState.STATE_OUT_OF_SERVICE, psWwanRegistered = true))
        assertFalse(isServiceStateInService(ServiceState.STATE_OUT_OF_SERVICE, psWwanRegistered = false))
        assertTrue(isServiceStateInService(ServiceState.STATE_EMERGENCY_ONLY, psWwanRegistered = true))
        assertFalse(isServiceStateInService(ServiceState.STATE_EMERGENCY_ONLY, psWwanRegistered = false))
    }

    @Test
    @Suppress("DEPRECATION")
    fun fallbackNetworkClassificationHandles5ga5gPlusLteCaAndSuppressedNrNsa() {
        // NR SA + CA -> 5G+, plain NR -> 5G
        assertEquals(
            "5G+",
            classifyFallbackNetworkType(
                displayNetworkType = TelephonyManager.NETWORK_TYPE_NR,
                usingCarrierAggregation = true
            )
        )
        assertEquals(
            "5G",
            classifyFallbackNetworkType(displayNetworkType = TelephonyManager.NETWORK_TYPE_NR)
        )
        // NR_ADVANCED / NR_NSA_MMWAVE -> 5GA when allowed
        assertEquals(
            "5GA",
            classifyFallbackNetworkType(
                displayNetworkType = TelephonyManager.NETWORK_TYPE_LTE,
                overrideNetworkType = TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED,
                nrState = NR_STATE_CONNECTED
            )
        )
        assertEquals(
            "5GA",
            classifyFallbackNetworkType(
                displayNetworkType = TelephonyManager.NETWORK_TYPE_LTE,
                overrideNetworkType = TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA_MMWAVE,
                nrState = NR_STATE_CONNECTED
            )
        )
        // LTE with NR_NSA override must NOT display as 5G when 5G switch is off or NR is NONE/RESTRICTED.
        assertEquals(
            "4G",
            classifyFallbackNetworkType(
                displayNetworkType = TelephonyManager.NETWORK_TYPE_LTE,
                overrideNetworkType = TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA,
                nrState = NR_STATE_CONNECTED,
                userFiveGEnabled = false
            )
        )
        assertEquals(
            "4G",
            classifyFallbackNetworkType(
                displayNetworkType = TelephonyManager.NETWORK_TYPE_LTE,
                overrideNetworkType = TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA,
                nrState = NR_STATE_NONE,
                userFiveGEnabled = true
            )
        )
        assertEquals(
            "4G+",
            classifyFallbackNetworkType(
                displayNetworkType = TelephonyManager.NETWORK_TYPE_LTE,
                overrideNetworkType = TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA,
                usingCarrierAggregation = true,
                nrState = NR_STATE_RESTRICTED,
                userFiveGEnabled = true
            )
        )
        // LTE with NR_NSA override still reports 5G when 5G is enabled and NR is connected.
        assertEquals(
            "5G",
            classifyFallbackNetworkType(
                displayNetworkType = TelephonyManager.NETWORK_TYPE_LTE,
                overrideNetworkType = TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA,
                nrState = NR_STATE_CONNECTED,
                userFiveGEnabled = true
            )
        )
        // LTE_CA (19) and LTE CA overrides report 4G+ instead of falling into 3G.
        assertEquals("4G+", classifyFallbackNetworkType(displayNetworkType = NETWORK_TYPE_LTE_CA))
        assertEquals(
            "4G+",
            classifyFallbackNetworkType(
                displayNetworkType = TelephonyManager.NETWORK_TYPE_LTE,
                overrideNetworkType = TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_CA
            )
        )
        // UNKNOWN display network falls back to ServiceState dataNetworkType.
        assertEquals(
            "4G",
            classifyFallbackNetworkType(
                displayNetworkType = TelephonyManager.NETWORK_TYPE_UNKNOWN,
                serviceDataNetworkType = TelephonyManager.NETWORK_TYPE_LTE
            )
        )
        assertEquals(
            "–",
            classifyFallbackNetworkType(displayNetworkType = TelephonyManager.NETWORK_TYPE_IWLAN)
        )
    }
}
