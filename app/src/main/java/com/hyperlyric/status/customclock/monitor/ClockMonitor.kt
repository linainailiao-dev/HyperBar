package com.hyperlyric.status.customclock.monitor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Handler
import android.os.HandlerThread
import android.os.HardwarePropertiesManager
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import com.hyperlyric.status.customclock.model.ClockMetric
import com.hyperlyric.status.customclock.model.ClockReadings
import kotlin.math.roundToInt

/** Owned on the main thread. One optional worker for all connected, non-battery layers. */
internal class ClockMonitor(private val onChange: (ClockReadings) -> Unit) {
    private var active: Session? = null
    var readings = ClockReadings.EMPTY
        private set

    fun sync(context: Context, metrics: Set<ClockMetric>, watchCharging: Boolean = false) {
        if (metrics.isEmpty() && !watchCharging) return stop()
        if (active?.metrics == metrics && active?.watchCharging == watchCharging) return
        stop()
        val session = Session(context.applicationContext ?: context, metrics, watchCharging)
        active = session
        session.start()
    }

    fun stop() {
        val previous = active ?: return
        active = null
        previous.close()
        readings = ClockReadings.EMPTY
    }

    private inner class Session(
        val context: Context, val metrics: Set<ClockMetric>, val watchCharging: Boolean
    ) : BroadcastReceiver() {
        private var registered = false
        private var worker: HandlerThread? = null

        fun start() {
            if (watchCharging || ClockMetric.BATTERY_TEMP in metrics) {
                val sticky = runCatching {
                    context.registerReceiver(this, IntentFilter(Intent.ACTION_BATTERY_CHANGED)).also { registered = true }
                }.getOrNull()
                // The caller reads this initial value when applying the configuration.
                if (sticky != null) readings = withBattery(sticky)
            }
            if (metrics.none { it != ClockMetric.BATTERY_TEMP }) return
            val main = Handler(Looper.getMainLooper())
            val thread = HandlerThread("HyperBar-clock", Process.THREAD_PRIORITY_BACKGROUND)
            worker = thread
            thread.start()
            val io = Handler(thread.looper)
            val sampler = ClockSampler(metrics, fallbackCpu = ::cpuTimes, fallbackTemp = ::cpuTemperature)
            io.post(object : Runnable {
                override fun run() {
                    val result = runCatching { sampler.sample(SystemClock.uptimeMillis()) }.getOrNull()
                    main.post {
                        // A delayed sample must never overwrite a new graph or a newer battery event.
                        if (active !== this@Session) return@post
                        val snapshot = result ?: ClockReadings.EMPTY
                        publish(snapshot.copy(batteryTemp = readings.batteryTemp, charging = readings.charging))
                        val now = SystemClock.uptimeMillis()
                        val next = if (result != null) sampler.nextPoll() else null
                        io.postAtTime(this, (next ?: (now + 30_000L)).coerceAtLeast(now + 100L))
                    }
                }
            })
        }

        private fun cpuTimes(): CpuTimes? = runCatching {
            val hardware = context.getSystemService(HardwarePropertiesManager::class.java) ?: return null
            val cores = hardware.cpuUsages.filterNotNull()
            if (cores.isEmpty()) return null
            CpuTimes(cores.sumOf { it.active }, cores.sumOf { it.total })
        }.getOrNull()

        private fun cpuTemperature(): Int? = runCatching {
            val hardware = context.getSystemService(HardwarePropertiesManager::class.java) ?: return null
            hardware.getDeviceTemperatures(
                HardwarePropertiesManager.DEVICE_TEMPERATURE_CPU, HardwarePropertiesManager.TEMPERATURE_CURRENT
            ).filter { it in 1f..150f }.maxOrNull()?.roundToInt()
        }.getOrNull()

        override fun onReceive(context: Context?, intent: Intent?) {
            if (active === this && intent?.action == Intent.ACTION_BATTERY_CHANGED) publish(withBattery(intent))
        }

        private fun withBattery(intent: Intent): ClockReadings {
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
            val temperature = if (ClockMetric.BATTERY_TEMP in metrics) {
                batteryCelsius(intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE))
            } else null
            return readings.copy(batteryTemp = temperature, charging = watchCharging && charging)
        }

        private fun publish(value: ClockReadings) {
            if (value == readings) return
            readings = value
            onChange(value)
        }

        fun close() {
            if (registered) runCatching { context.unregisterReceiver(this) }
            worker?.quit()
        }
    }
}
