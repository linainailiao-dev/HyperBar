package com.hyperlyric.status.combinedstatus.data

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.telephony.*
import com.hyperlyric.status.combinedstatus.model.RadioState
import com.hyperlyric.status.common.hook.HookBridge

/** One listener set shared by the phone bar, lock screen and control center in SystemUI. */
@SuppressLint("MissingPermission")
internal class RadioMonitor(private val context: Context, private val publish: (RadioState) -> Unit) {
    private val handler = Handler(Looper.getMainLooper())
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val subscriptions = context.getSystemService(SubscriptionManager::class.java)
    private val telephony = context.getSystemService(TelephonyManager::class.java)
    // HyperOS uses this vendor API instead of the standard Android level, especially on 5G.
    private val miuiLevelMethod = HookBridge.findMethodOrNull(SignalStrength::class.java, "getMiuiLevel")
    private val radios = mutableListOf<Cell>()
    private var running = false
    private var dataId = SubscriptionManager.INVALID_SUBSCRIPTION_ID
    private var wifi: Network? = null
    private var level: Int? = null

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
            wifi = network
            val rssi = (info.transportInfo as? WifiInfo)?.rssi ?: info.signalStrength
            val next = wifiLevel(rssi)
            if (next == level) return
            level = next
            emit()
        }

        override fun onLost(network: Network) {
            if (!running || networkListener !== this || network != wifi) return
            wifi = null
            level = null
            emit()
        }
    }

    @Suppress("DEPRECATION")
    private fun wifiLevel(rssi: Int): Int = if (rssi < -126 || rssi >= 0) 0
        else WifiManager.calculateSignalLevel(rssi, 5).coerceIn(1, 4)

    private val simListener = object : SubscriptionManager.OnSubscriptionsChangedListener() {
        override fun onSubscriptionsChanged() { if (running) refreshSubscriptions() }
    }
    private val activeListener = object : TelephonyCallback(), TelephonyCallback.ActiveDataSubscriptionIdListener {
        override fun onActiveDataSubscriptionIdChanged(subId: Int) {
            if (!running || dataId == subId) return
            dataId = subId
            emit()
        }
    }

    private inner class Cell(val id: Int, val manager: TelephonyManager) : TelephonyCallback(),
        TelephonyCallback.SignalStrengthsListener, TelephonyCallback.DisplayInfoListener,
        TelephonyCallback.ServiceStateListener {
        var strength: Int? = null
        var label: String? = null // null = not reported yet; "–" is an actual result
        var service = true
        val dots get() = if (service) strength else 0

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
            val next = state.state == ServiceState.STATE_IN_SERVICE
            if (service == next) return
            service = next
            emit()
        }
        override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) {
            if (!running || this !in radios) return
            val next = when (info.overrideNetworkType) {
                TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED -> "5GA"
                TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA -> "5G"
                else -> when (info.networkType) {
                    TelephonyManager.NETWORK_TYPE_NR -> "5G"
                    TelephonyManager.NETWORK_TYPE_LTE -> "4G"
                    TelephonyManager.NETWORK_TYPE_GSM, TelephonyManager.NETWORK_TYPE_EDGE,
                    TelephonyManager.NETWORK_TYPE_GPRS, TelephonyManager.NETWORK_TYPE_CDMA,
                    TelephonyManager.NETWORK_TYPE_1xRTT -> "2G"
                    TelephonyManager.NETWORK_TYPE_UNKNOWN, TelephonyManager.NETWORK_TYPE_IWLAN -> "–"
                    else -> "3G"
                }
            }
            if (next == label) return
            label = next
            emit()
        }
    }

    private fun emit() {
        if (!running) return
        val first = radios.getOrNull(0)
        val second = radios.getOrNull(1)
        val data = radios.find { it.id == dataId } ?: first
        if (restoring) {
            val previous = lastPublished
            // A removed SIM, out-of-service (zero dots) and a reported "–" are not pending.
            if (previous != null && (
                    (previous.wifi != null && level == null) ||
                    (previous.first != null && first != null && first.dots == null) ||
                    (previous.second != null && second != null && second.dots == null) ||
                    (previous.network != "–" && data?.service == true && data.label == null)
                )) return
            restoring = false
            handler.removeCallbacks(finishRestore)
        }
        val next = RadioState(level, first?.dots, second?.dots, data != null && data === second,
            data?.takeIf { it.service }?.label ?: "–")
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
        dataId = runCatching { SubscriptionManager.getActiveDataSubscriptionId() }.getOrDefault(-1)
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

    fun start(displayed: RadioState) {
        if (running) return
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
        runCatching { subscriptions?.addOnSubscriptionsChangedListener(context.mainExecutor, simListener) }
        runCatching { telephony?.registerTelephonyCallback(context.mainExecutor, activeListener) }
        refreshSubscriptions()
    }

    fun stop() {
        if (!running) return
        running = false
        if (restoring) handler.removeCallbacks(finishRestore)
        restoring = false
        networkListener?.let { runCatching { connectivity?.unregisterNetworkCallback(it) } }
        networkListener = null
        lastPublished = null
        runCatching { subscriptions?.removeOnSubscriptionsChangedListener(simListener) }
        runCatching { telephony?.unregisterTelephonyCallback(activeListener) }
        clearCells()
        wifi = null
        level = null
    }
}
