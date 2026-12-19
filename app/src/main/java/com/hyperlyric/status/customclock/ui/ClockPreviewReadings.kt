package com.hyperlyric.status.customclock.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import com.hyperlyric.status.customclock.model.ClockMetric
import com.hyperlyric.status.customclock.model.ClockReadings
import com.hyperlyric.status.customclock.monitor.ClockMonitor

@Composable
internal fun rememberClockReadings(metrics: Set<ClockMetric>): ClockReadings {
    if (metrics.isEmpty()) return ClockReadings.EMPTY
    val context = LocalContext.current
    var current by remember(metrics) { mutableStateOf(ClockReadings.EMPTY) }
    LifecycleStartEffect(context, metrics) {
        val monitor = ClockMonitor { current = it }
        monitor.sync(context, metrics)
        current = monitor.readings
        onStopOrDispose { monitor.stop() }
    }
    return current
}
