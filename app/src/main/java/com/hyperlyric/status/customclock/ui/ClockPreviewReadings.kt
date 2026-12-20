package com.hyperlyric.status.customclock.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.hyperlyric.status.customclock.model.CompiledClockConfig
import com.hyperlyric.status.customclock.model.CustomClockCompiler
import com.hyperlyric.status.customclock.model.CustomClockGraph
import com.hyperlyric.status.customclock.model.ClockReadings
import com.hyperlyric.status.customclock.monitor.ClockMonitor
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** Share a single wall-clock ticker among all previews on a screen. */
@Composable
internal fun rememberClockTime(period: Long): State<Long> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState(System.currentTimeMillis(), lifecycle, period) {
        if (period == 0L) return@produceState
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                val now = System.currentTimeMillis()
                value = now
                delay(period - Math.floorMod(now, period))
            }
        }
    }
}

@Composable
internal fun rememberClockPreview(
    graph: CustomClockGraph, chargingOverride: Boolean? = null
): Pair<CompiledClockConfig, ClockReadings> {
    val context = LocalContext.current
    // Keep the last power state when a condition changes the set of requested metrics.
    // Otherwise each resubscription would briefly switch the graph back to discharging.
    var current by remember(context) { mutableStateOf(ClockReadings.EMPTY) }
    val compiled = CustomClockCompiler.compile(graph, chargingOverride ?: current.charging)
    // The preview battery indicator follows the device even without a wired charge rule.
    val watchCharging = chargingOverride == null
    if (compiled.metrics.isEmpty() && !watchCharging) return compiled to ClockReadings.EMPTY
    LifecycleStartEffect(context, compiled.metrics, compiled.historyMetrics, watchCharging) {
        val monitor = ClockMonitor { current = it }
        monitor.sync(context, compiled.metrics, watchCharging, compiled.historyMetrics)
        current = monitor.readings
        onStopOrDispose { monitor.stop() }
    }
    return compiled to current
}
