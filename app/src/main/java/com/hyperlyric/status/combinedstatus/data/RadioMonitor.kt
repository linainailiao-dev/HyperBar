package com.hyperlyric.status.combinedstatus.data

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.telephony.*
import com.hyperlyric.status.combinedstatus.model.RadioState
import com.hyperlyric.status.common.hook.HookBridge

/** One listener set shared by the phone bar, lock screen and control center in SystemUI. */
@SuppressLint("MissingPermission")
internal class RadioMonitor(private val context: Context, private val publish: (RadioState) -> Unit) {
    private val handler = Handler(Looper.getMainLooper())
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val wifiManager = context.getSystemService(WifiManager::class.java)
    private val subscriptions = context.getSystemService(SubscriptionManager::class.java)
    private val telephony = context.getSystemService(TelephonyManager::class.java)
    // HyperOS uses this vendor API instead of the standard Android level, especially on 5G.
    private val miuiLevelMethod = HookBridge.findMethodOrNull(SignalStrength::class.java, "getMiuiLevel")
    private val dataNetworkTypeMethod = HookBridge.findMethodOrNull(ServiceState::class.java, "getDataNetworkType")
    private val usingCaMethod = HookBridge.findMethodOrNull(ServiceState::class.java, "isUsingCarrierAggregation")
    private val nrStateMethod = HookBridge.findMethodOrNull(ServiceState::class.java, "getNrState")
    private val isCarrierMergedMethod = HookBridge.findMethodOrNull(WifiInfo::class.java, "isCarrierMerged")
    private val isPrimaryWifiMethod = HookBridge.findMethodOrNull(WifiInfo::class.java, "isPrimary")
    private val isMeteredHintMethod = HookBridge.findMethodOrNull(WifiInfo::class.java, "isMeteredHint")
    @Suppress("DEPRECATION")
    private val meteredHintField = HookBridge.findFieldOrNull(
        android.net.wifi.WifiConfiguration::class.java,
        "meteredHint"
    )
    @Suppress("DEPRECATION")
    private val meteredOverrideField = HookBridge.findFieldOrNull(
        android.net.wifi.WifiConfiguration::class.java,
        "meteredOverride"
    )
    private val radios = mutableListOf<Cell>()
    private val wifiNetworks = LinkedHashMap<Network, WifiReading>()
    // Authoritative per-subId showName observed from HyperOS ModernStatusBarMobileView (covers
    // Qualcomm ExtTelephonyManager 5GA, MTK/XRING PhysicalChannelConfig 5GA, SA_CA 5G+, carrier
    // overrides, and HyperOS's 5G/4G gating). Falls back to TelephonyCallback when absent.
    private val nativeLabels = HashMap<Int, String>()
    private var running = false
    private var dataId = SubscriptionManager.INVALID_SUBSCRIPTION_ID
    private var defaultDataId = SubscriptionManager.INVALID_SUBSCRIPTION_ID
    private var defaultDataReceiverRegistered = false
    private var level: Int? = null
    private var hotspot = false
    private var inspectedBssid: String? = null
    private var inspectedNetworkId = -1
    private var cachedIosHotspotIe = false
    private var cachedConfigMeteredHint = false
    private var cachedConfigMeteredOverride = 0

    private var lastPublished: RadioState? = null
    // Registration delivers Wi-Fi, each SIM and the network label independently. Keep the
    // displayed snapshot until its previously populated channels have reported, not just the
    // first callback. A disconnected Wi-Fi network may never call back after a new registration.
    private var restoring = false
    private val finishRestore = Runnable {
        restoring = false
        emit()
    }
    private var networkListener: ConnectivityManager.NetworkCallback? = null

    // Use only the Wi-Fi transport callback. A fresh instance fences callbacks queued before stop().
    private fun wifiCallback() = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, info: NetworkCapabilities) {
            if (!running || networkListener !== this) return
            val wifiInfo = info.transportInfo as? WifiInfo
            val rssi = wifiInfo?.rssi ?: info.signalStrength
            val hasInternet = info.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            val isP2p = info.hasCapability(NetworkCapabilities.NET_CAPABILITY_WIFI_P2P)
            val isCarrierMerged = wifiInfo?.let { invokeBool(isCarrierMergedMethod, it, false) } ?: false
            val wifiEnabled = runCatching { wifiManager?.isWifiEnabled != false }.getOrDefault(true)
            if (!isClientWifiNetwork(
                    wifiEnabled = wifiEnabled,
                    isP2p = isP2p,
                    isCarrierMerged = isCarrierMerged,
                    hasWifiInfo = wifiInfo != null,
                    rssi = rssi,
                    hasInternet = hasInternet
                )
            ) {
                if (wifiNetworks.remove(network) != null) updateWifiFromMap()
                return
            }
            val notMetered = info.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            val infoMeteredHint = wifiInfo?.let { invokeBool(isMeteredHintMethod, it, false) } ?: false
            refreshBssidHotspotHints(wifiInfo)
            val isHotspot = isHotspotWifi(
                notMeteredCapability = notMetered,
                meteredHint = infoMeteredHint || cachedConfigMeteredHint,
                iosHotspotIe = cachedIosHotspotIe,
                meteredOverride = cachedConfigMeteredOverride
            )
            val primary = wifiInfo?.let { invokeBool(isPrimaryWifiMethod, it, true) } ?: true
            val validated = info.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            val reading = WifiReading(
                level = wifiLevel(rssi),
                hotspot = isHotspot,
                primary = primary,
                hasInternet = hasInternet,
                validated = validated
            )
            if (wifiNetworks[network] == reading) return
            wifiNetworks[network] = reading
            updateWifiFromMap()
        }

        override fun onLost(network: Network) {
            if (!running || networkListener !== this) return
            if (wifiNetworks.remove(network) == null) return
            updateWifiFromMap()
        }
    }

    private fun invokeBool(method: java.lang.reflect.Method?, target: Any, default: Boolean): Boolean {
        val m = method ?: return default
        return runCatching { (m.invoke(target) as? Boolean) ?: default }.getOrDefault(default)
    }

    @Suppress("DEPRECATION")
    private fun refreshBssidHotspotHints(wifiInfo: WifiInfo?) {
        val bssid = wifiInfo?.bssid?.takeIf { it.isNotBlank() && it != "02:00:00:00:00:00" }
        val netId = wifiInfo?.networkId ?: -1
        if (bssid == inspectedBssid && netId == inspectedNetworkId) return
        inspectedBssid = bssid
        inspectedNetworkId = netId
        cachedIosHotspotIe = false
        cachedConfigMeteredHint = false
        cachedConfigMeteredOverride = 0
        val wm = wifiManager ?: return
        if (bssid != null) {
            cachedIosHotspotIe = runCatching {
                val scans = wm.scanResults.orEmpty()
                scans.any { scan ->
                    scan.BSSID.equals(bssid, ignoreCase = true) &&
                        scan.informationElements.orEmpty().any { ie ->
                            val buf = ie.bytes
                            val bytes = ByteArray(buf.remaining())
                            buf.duplicate().get(bytes)
                            hasIosHotspotVendorIe(ie.id, bytes)
                        }
                }
            }.getOrDefault(false)
        }
        if (netId >= 0) {
            runCatching {
                val cfg = wm.configuredNetworks.orEmpty().firstOrNull { it.networkId == netId } ?: return@runCatching
                cachedConfigMeteredHint = (meteredHintField?.get(cfg) as? Boolean) == true
                cachedConfigMeteredOverride = (meteredOverrideField?.get(cfg) as? Number)?.toInt() ?: 0
            }
        }
    }

    private fun updateWifiFromMap() {
        val best = selectPrimaryWifiReading(wifiNetworks.values)
        val nextLevel = best?.level
        val nextHotspot = best?.hotspot == true
        if (nextLevel == level && nextHotspot == hotspot) return
        level = nextLevel
        hotspot = nextHotspot
        emit()
    }

    @Suppress("DEPRECATION")
    private fun wifiLevel(rssi: Int): Int = if (rssi < -126 || rssi >= 0) 0
        else WifiManager.calculateSignalLevel(rssi, 5).coerceIn(1, 4)

    private fun readDefaultDataSubId(): Int = runCatching {
        SubscriptionManager.getDefaultDataSubscriptionId()
    }.getOrDefault(SubscriptionManager.INVALID_SUBSCRIPTION_ID)

    private fun isUserFiveGEnabled(): Boolean = runCatching {
        Settings.Global.getInt(context.contentResolver, "fiveg_user_enable", 1) == 1
    }.getOrDefault(true)

    fun replaceNativeLabels(labels: Map<Int, String>) {
        if (!running || nativeLabels == labels) return
        nativeLabels.clear()
        nativeLabels.putAll(labels)
        emit()
    }

    private val simListener = object : SubscriptionManager.OnSubscriptionsChangedListener() {
        override fun onSubscriptionsChanged() { if (running) refreshSubscriptions() }
    }
    private val defaultDataReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) {
            if (!running) return
            val next = readDefaultDataSubId()
            if (defaultDataId == next) return
            defaultDataId = next
            emit()
        }
    }
    private val activeListener = object : TelephonyCallback(), TelephonyCallback.ActiveDataSubscriptionIdListener {
        override fun onActiveDataSubscriptionIdChanged(subId: Int) {
            if (!running) return
            val nextDefault = readDefaultDataSubId()
            if (dataId == subId && defaultDataId == nextDefault) return
            dataId = subId
            defaultDataId = nextDefault
            emit()
        }
    }

    private inner class Cell(val id: Int, val manager: TelephonyManager) : TelephonyCallback(),
        TelephonyCallback.SignalStrengthsListener, TelephonyCallback.DisplayInfoListener,
        TelephonyCallback.ServiceStateListener {
        var strength: Int? = null
        var label: String? = null // null = not reported yet; "–" is an actual result
        var service = true
        private var dataNetworkType = TelephonyManager.NETWORK_TYPE_UNKNOWN
        private var usingCarrierAggregation = false
        private var nrState = NR_STATE_UNKNOWN
        private var lastDisplayNetworkType: Int? = null
        private var lastOverrideNetworkType = TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NONE
        val dots get() = if (service) strength else 0

        @Suppress("DEPRECATION")
        private fun recomputeFallbackLabel() {
            val displayType = lastDisplayNetworkType ?: return
            val needsFiveGSetting = lastOverrideNetworkType == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA ||
                lastOverrideNetworkType == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA_MMWAVE ||
                lastOverrideNetworkType == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED
            label = classifyFallbackNetworkType(
                displayNetworkType = displayType,
                serviceDataNetworkType = dataNetworkType,
                overrideNetworkType = lastOverrideNetworkType,
                usingCarrierAggregation = usingCarrierAggregation,
                nrState = nrState,
                userFiveGEnabled = if (needsFiveGSetting) isUserFiveGEnabled() else true
            )
        }

        override fun onSignalStrengthsChanged(signal: SignalStrength) {
            if (!running || this !in radios) return
            val miuiLevel = runCatching { miuiLevelMethod?.invoke(signal) as? Int }.getOrNull()
            // Zero means no signal. Cap five-bar ROMs at our four dots.
            val next = (miuiLevel?.takeIf { it in 0..5 } ?: signal.level).coerceIn(0, 4)
            if (next == strength) return
            strength = next
            emit()
        }
        override fun onServiceStateChanged(state: ServiceState) {
            if (!running || this !in radios) return
            val psWwan = runCatching {
                state.networkRegistrationInfoList.firstOrNull {
                    (it.domain and NetworkRegistrationInfo.DOMAIN_PS) != 0 &&
                        it.transportType == AccessNetworkConstants.TRANSPORT_TYPE_WWAN
                }
            }.getOrNull()
            val prevService = service
            val prevLabel = label
            service = isServiceStateInService(
                voiceState = state.state,
                psWwanRegistered = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    psWwan?.isNetworkRegistered == true
                } else {
                    @Suppress("DEPRECATION")
                    psWwan?.isRegistered == true
                }
            )
            dataNetworkType = runCatching { dataNetworkTypeMethod?.invoke(state) as? Int }.getOrNull()
                ?: psWwan?.accessNetworkTechnology
                ?: TelephonyManager.NETWORK_TYPE_UNKNOWN
            usingCarrierAggregation = invokeBool(usingCaMethod, state, false)
            nrState = runCatching { nrStateMethod?.invoke(state) as? Int }.getOrNull() ?: NR_STATE_UNKNOWN
            recomputeFallbackLabel()
            if (service == prevService && label == prevLabel) return
            emit()
        }
        override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) {
            if (!running || this !in radios) return
            val prevLabel = label
            lastDisplayNetworkType = info.networkType
            lastOverrideNetworkType = info.overrideNetworkType
            recomputeFallbackLabel()
            if (label == prevLabel) return
            emit()
        }
    }

    private fun emit() {
        if (!running) return
        val first = radios.getOrNull(0)
        val second = radios.getOrNull(1)
        val resolvedDataId = resolveDataSubscriptionId(dataId, defaultDataId, radios.map { it.id })
        val data = radios.find { it.id == resolvedDataId }
        val effectiveLabel = if (data != null) resolveNetworkLabel(nativeLabels[data.id], data.label) else null
        if (restoring) {
            val previous = lastPublished
            // A removed SIM, out-of-service (zero dots) and a reported "–" are not pending.
            if (previous != null && (
                    (previous.wifi != null && level == null) ||
                    (previous.first != null && first != null && first.dots == null) ||
                    (previous.second != null && second != null && second.dots == null) ||
                    (previous.network != "–" && data?.service == true && effectiveLabel == null)
                )) return
            restoring = false
            handler.removeCallbacks(finishRestore)
        }
        val next = RadioState(
            wifi = level,
            first = first?.dots,
            second = second?.dots,
            dataOnSecond = data != null && data === second,
            network = if (data?.service == true) effectiveLabel ?: "–" else "–",
            wifiHotspot = level != null && hotspot
        )
        if (next == lastPublished) return
        lastPublished = next
        publish(next)
    }

    private fun refreshSubscriptions() {
        val tm = telephony ?: return
        val ids = runCatching {
            subscriptions?.activeSubscriptionInfoList.orEmpty().sortedBy { it.simSlotIndex }
                .map { it.subscriptionId }.distinct().take(2)
        }.getOrElse { HookBridge.logError("CombinedStatus subscriptions", it); return }
        dataId = runCatching { SubscriptionManager.getActiveDataSubscriptionId() }
            .getOrDefault(SubscriptionManager.INVALID_SUBSCRIPTION_ID)
        defaultDataId = readDefaultDataSubId()
        val iter = nativeLabels.keys.iterator()
        while (iter.hasNext()) {
            if (iter.next() !in ids) iter.remove()
        }
        if (radios.map { it.id } != ids) {
            clearCells()
            for (id in ids) runCatching {
                val cell = Cell(id, tm.createForSubscriptionId(id))
                cell.manager.registerTelephonyCallback(context.mainExecutor, cell)
                radios.add(cell)
            }.onFailure { HookBridge.logError("CombinedStatus cellular", it) }
        }
        emit()
    }

    private fun clearCells() {
        radios.forEach { runCatching { it.manager.unregisterTelephonyCallback(it) } }
        radios.clear()
    }

    fun start(displayed: RadioState): Boolean {
        if (running) return false
        running = true
        lastPublished = displayed
        restoring = displayed != RadioState()
        if (restoring) handler.postDelayed(finishRestore, 600L)
        runCatching {
            // Local-only Wi-Fi (car, provisioning, LAN) still has a signal to display.
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
            val callback = wifiCallback()
            networkListener = callback
            connectivity?.registerNetworkCallback(request, callback, handler)
        }.onFailure { HookBridge.logError("CombinedStatus Wi-Fi", it) }
        runCatching {
            val filter = IntentFilter(ACTION_DEFAULT_DATA_SUBSCRIPTION_CHANGED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(defaultDataReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                context.registerReceiver(defaultDataReceiver, filter)
            }
            defaultDataReceiverRegistered = true
        }
        runCatching { subscriptions?.addOnSubscriptionsChangedListener(context.mainExecutor, simListener) }
        runCatching { telephony?.registerTelephonyCallback(context.mainExecutor, activeListener) }
        refreshSubscriptions()
        return true
    }

    fun stop() {
        if (!running) return
        running = false
        if (restoring) handler.removeCallbacks(finishRestore)
        restoring = false
        networkListener?.let { runCatching { connectivity?.unregisterNetworkCallback(it) } }
        networkListener = null
        lastPublished = null
        if (defaultDataReceiverRegistered) {
            defaultDataReceiverRegistered = false
            runCatching { context.unregisterReceiver(defaultDataReceiver) }
        }
        runCatching { subscriptions?.removeOnSubscriptionsChangedListener(simListener) }
        runCatching { telephony?.unregisterTelephonyCallback(activeListener) }
        clearCells()
        nativeLabels.clear()
        dataId = SubscriptionManager.INVALID_SUBSCRIPTION_ID
        defaultDataId = SubscriptionManager.INVALID_SUBSCRIPTION_ID
        wifiNetworks.clear()
        level = null
        hotspot = false
        inspectedBssid = null
        inspectedNetworkId = -1
        cachedIosHotspotIe = false
        cachedConfigMeteredHint = false
        cachedConfigMeteredOverride = 0
    }
}

internal data class WifiReading(
    val level: Int,
    val hotspot: Boolean,
    val primary: Boolean,
    val hasInternet: Boolean,
    val validated: Boolean
)

/**
 * Rejects non-STA TRANSPORT_WIFI networks (Wi-Fi Direct / P2P, SoftAP/local hotspot interfaces
 * without a valid client RSSI, carrier-merged cellular Wi-Fi, or callbacks while Wi-Fi client
 * radio is disabled) while preserving real local-only STA Wi-Fi (car Wi-Fi, LAN, setup APs).
 */
internal fun isClientWifiNetwork(
    wifiEnabled: Boolean,
    isP2p: Boolean,
    isCarrierMerged: Boolean,
    hasWifiInfo: Boolean,
    rssi: Int,
    hasInternet: Boolean
): Boolean {
    if (!wifiEnabled || isP2p || isCarrierMerged) return false
    val validRssi = rssi in -126..-1
    if (!hasWifiInfo && !validRssi) return false
    if (!validRssi && !hasInternet) return false
    return true
}

/**
 * Matches HyperOS 4 SystemUI (`StandardWifiEntry.isMetered()` + `WifiIcon.fromModel()`):
 * treats metered Wi-Fi (Android DHCP `ANDROID_METERED`, iOS Personal Hotspot IE, meteredHint,
 * or explicit metered override) as a mobile hotspot unless explicitly overridden non-metered.
 */
internal fun isHotspotWifi(
    notMeteredCapability: Boolean,
    meteredHint: Boolean,
    iosHotspotIe: Boolean,
    meteredOverride: Int
): Boolean {
    if (meteredOverride == 2) return false
    if (meteredOverride == 1) return true
    return !notMeteredCapability || meteredHint || iosHotspotIe
}

/** Apple iOS Personal Hotspot Vendor-Specific IE (0xDD): 00:17:F2:06:01:01:03 (WifiTrackerLib). */
internal fun hasIosHotspotVendorIe(ieId: Int, bytes: ByteArray): Boolean {
    if (ieId != 221 || bytes.size < IOS_HOTSPOT_IE_PREFIX.size) return false
    for (i in IOS_HOTSPOT_IE_PREFIX.indices) {
        if (bytes[i] != IOS_HOTSPOT_IE_PREFIX[i]) return false
    }
    return true
}

private val IOS_HOTSPOT_IE_PREFIX = byteArrayOf(
    0x00, 0x17, 0xF2.toByte(), 0x06, 0x01, 0x01, 0x03
)

internal fun selectPrimaryWifiReading(readings: Collection<WifiReading>): WifiReading? =
    readings.maxWithOrNull(
        compareBy<WifiReading>(
            { it.primary },
            { it.hasInternet },
            { it.validated },
            { it.level }
        )
    )

private const val ACTION_DEFAULT_DATA_SUBSCRIPTION_CHANGED =
    "android.intent.action.ACTION_DEFAULT_DATA_SUBSCRIPTION_CHANGED"
internal const val NETWORK_TYPE_LTE_CA = 19
internal const val NR_STATE_UNKNOWN = -1
internal const val NR_STATE_NONE = 0
internal const val NR_STATE_RESTRICTED = 1
internal const val NR_STATE_NOT_RESTRICTED = 2
internal const val NR_STATE_CONNECTED = 3

/** Normalizes a HyperOS status bar `mobile_type_single` string (blank or oversized -> null). */
internal fun normalizeNativeNetworkLabel(raw: CharSequence?): String? =
    raw?.toString()?.trim()?.takeIf { it.isNotEmpty() && it.length <= 10 }

/**
 * Ignores `null -> null` so a freshly attached Shade/Keyguard view emitting an initial empty
 * `StateFlow` string cannot clear an active native label already observed on the phone bar,
 * while still reporting genuine `non-blank -> null` drops (e.g. out of service / unknown).
 */
internal fun shouldReportNativeNetworkLabelChange(previous: String?, next: String?): Boolean =
    previous != next

/** One source per attached mobile icon. Only a full snapshot can remove a subscription. */
internal class NativeNetworkLabelSource {
    private var subId = -1
    private var label: String? = null

    fun update(id: Int, raw: CharSequence?): Boolean {
        val next = if (id >= 0) normalizeNativeNetworkLabel(raw) else null
        val changed = shouldReportNativeNetworkLabelChange(label, next) || (next != null && subId != id)
        subId = id
        label = next
        return changed
    }

    fun collectInto(labels: MutableMap<Int, String>) {
        label?.let { labels[subId] = it }
    }
}

/** Prefers SystemUI's own resolved `showName` over the `TelephonyCallback` fallback. */
internal fun resolveNetworkLabel(nativeLabel: String?, fallbackLabel: String?): String? =
    nativeLabel ?: fallbackLabel

/**
 * Picks the subscription whose network label should be shown.
 * When `getActiveDataSubscriptionId()` returns `INVALID_SUBSCRIPTION_ID` (e.g. mobile data off,
 * Wi-Fi default, or mid-switch), fall back to `getDefaultDataSubscriptionId()` before SIM 1 so a
 * 4G data card in slot 2 is not replaced by a 5G voice card in slot 1.
 */
internal fun resolveDataSubscriptionId(
    activeSubId: Int,
    defaultSubId: Int,
    availableSubIds: List<Int>
): Int = when {
    activeSubId >= 0 && activeSubId in availableSubIds -> activeSubId
    defaultSubId >= 0 && defaultSubId in availableSubIds -> defaultSubId
    else -> availableSubIds.firstOrNull() ?: SubscriptionManager.INVALID_SUBSCRIPTION_ID
}

/** Matches HyperOS `MobileUtils.isInService`: airplane mode is false; voice or PS WWAN registered is true. */
internal fun isServiceStateInService(voiceState: Int, psWwanRegistered: Boolean): Boolean = when (voiceState) {
    ServiceState.STATE_POWER_OFF -> false
    ServiceState.STATE_IN_SERVICE -> true
    else -> psWwanRegistered
}

/**
 * Fallback cellular label classifier used only when no native HyperOS `mobile_type_single` label
 * is available for the active data subscription.
 */
@Suppress("DEPRECATION")
internal fun classifyFallbackNetworkType(
    displayNetworkType: Int,
    serviceDataNetworkType: Int = TelephonyManager.NETWORK_TYPE_UNKNOWN,
    overrideNetworkType: Int = TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NONE,
    usingCarrierAggregation: Boolean = false,
    nrState: Int = NR_STATE_UNKNOWN,
    userFiveGEnabled: Boolean = true
): String {
    val effectiveType = if (displayNetworkType != TelephonyManager.NETWORK_TYPE_UNKNOWN) {
        displayNetworkType
    } else {
        serviceDataNetworkType
    }
    val allowNrOverride = effectiveType == TelephonyManager.NETWORK_TYPE_NR ||
        (userFiveGEnabled && nrState != NR_STATE_NONE && nrState != NR_STATE_RESTRICTED)
    when (overrideNetworkType) {
        TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED,
        TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA_MMWAVE -> if (allowNrOverride) return "5GA"
        TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA -> if (allowNrOverride) return "5G"
        TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_CA,
        TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_ADVANCED_PRO -> {
            if (effectiveType != TelephonyManager.NETWORK_TYPE_NR) return "4G+"
        }
    }
    return when (effectiveType) {
        TelephonyManager.NETWORK_TYPE_NR -> if (usingCarrierAggregation) "5G+" else "5G"
        NETWORK_TYPE_LTE_CA -> "4G+"
        TelephonyManager.NETWORK_TYPE_LTE -> if (usingCarrierAggregation) "4G+" else "4G"
        TelephonyManager.NETWORK_TYPE_GSM, TelephonyManager.NETWORK_TYPE_EDGE,
        TelephonyManager.NETWORK_TYPE_GPRS, TelephonyManager.NETWORK_TYPE_CDMA,
        TelephonyManager.NETWORK_TYPE_1xRTT -> "2G"
        TelephonyManager.NETWORK_TYPE_UNKNOWN, TelephonyManager.NETWORK_TYPE_IWLAN -> "–"
        else -> "3G"
    }
}
