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
    private val radios = mutableListOf<Cell>()
    private var running = false
    private var dataId = SubscriptionManager.INVALID_SUBSCRIPTION_ID
    private var wifi: Network? = null
    private var level: Int? = null

    private val networkListener = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, info: NetworkCapabilities) {
            if (!running) return
            wifi = network
            val rssi = (info.transportInfo as? WifiInfo)?.rssi ?: info.signalStrength
            level = wifiLevel(rssi)
            emit()
        }
        override fun onLost(network: Network) {
            if (network != wifi) return
            wifi = null
            level = null
            emit()
        }
    }
    private val rssiListener = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) {
            if (wifi == null || intent?.action != WifiManager.RSSI_CHANGED_ACTION) return
            level = wifiLevel(intent.getIntExtra(WifiManager.EXTRA_NEW_RSSI, Int.MIN_VALUE))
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
            if (!running) return
            dataId = subId
            emit()
        }
    }

    private inner class Cell(val id: Int, val manager: TelephonyManager) : TelephonyCallback(),
        TelephonyCallback.SignalStrengthsListener, TelephonyCallback.DisplayInfoListener,
        TelephonyCallback.ServiceStateListener {
        var strength: Int? = null
        var label = "–"
        var service = true
        val dots get() = if (service) strength else 0

        override fun onSignalStrengthsChanged(signal: SignalStrength) {
            strength = signal.level.coerceIn(0, 4)
            emit()
        }
        override fun onServiceStateChanged(state: ServiceState) {
            service = state.state == ServiceState.STATE_IN_SERVICE
            emit()
        }
        override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) {
            label = when (info.overrideNetworkType) {
                TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA,
                TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED -> "5G"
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
            emit()
        }
    }

    private fun emit() {
        if (!running) return
        val first = radios.getOrNull(0)
        val second = radios.getOrNull(1)
        val data = radios.find { it.id == dataId } ?: first
        publish(RadioState(level, first?.dots, second?.dots, data != null && data === second,
            data?.takeIf { it.service }?.label ?: "–"))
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

    fun start() {
        if (running) return
        running = true
        runCatching {
            val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
            connectivity?.registerNetworkCallback(request, networkListener, handler)
            val filter = IntentFilter(WifiManager.RSSI_CHANGED_ACTION)
            if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(rssiListener, filter, Context.RECEIVER_NOT_EXPORTED)
            else @Suppress("DEPRECATION") context.registerReceiver(rssiListener, filter)
        }.onFailure { HookBridge.logError("CombinedStatus Wi-Fi", it) }
        runCatching { subscriptions?.addOnSubscriptionsChangedListener(context.mainExecutor, simListener) }
        runCatching { telephony?.registerTelephonyCallback(context.mainExecutor, activeListener) }
        refreshSubscriptions()
    }

    fun stop() {
        if (!running) return
        running = false
        runCatching { connectivity?.unregisterNetworkCallback(networkListener) }
        runCatching { context.unregisterReceiver(rssiListener) }
        runCatching { subscriptions?.removeOnSubscriptionsChangedListener(simListener) }
        runCatching { telephony?.unregisterTelephonyCallback(activeListener) }
        clearCells()
        wifi = null
        level = null
    }
}
