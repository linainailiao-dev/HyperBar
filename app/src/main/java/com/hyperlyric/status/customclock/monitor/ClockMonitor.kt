package com.hyperlyric.status.customclock.monitor

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.os.Handler
import android.os.HandlerThread
import android.os.HardwarePropertiesManager
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.Display
import com.hyperlyric.status.customclock.model.ClockMetric
import com.hyperlyric.status.customclock.model.ClockReadings
import kotlin.math.roundToInt

/** Main-thread session owner. One optional worker for the selected metrics and curves. */
internal class ClockMonitor(private val onChange: (ClockReadings) -> Unit) {
    private var active: Session? = null
    var readings = ClockReadings.EMPTY
        private set

    fun sync(
        context: Context,
        metrics: Set<ClockMetric>,
        watchCharging: Boolean = false,
        historyMetrics: Set<ClockMetric> = emptySet()
    ) {
        val requested = if (historyMetrics.isEmpty()) metrics else metrics + historyMetrics
        if (requested.isEmpty() && !watchCharging) return stop()
        val current = active
        if (current != null && current.metrics == requested && current.watchCharging == watchCharging &&
            current.historyMetrics == historyMetrics) return
        stop()
        val session = Session(context.applicationContext ?: context, requested, watchCharging, historyMetrics)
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
        val context: Context, val metrics: Set<ClockMetric>, val watchCharging: Boolean,
        val historyMetrics: Set<ClockMetric>
    ) : BroadcastReceiver(), DisplayManager.DisplayListener {
        private val main = Handler(Looper.getMainLooper())
        private val history = ClockHistory(historyMetrics)
        private var registered = false
        private var worker: HandlerThread? = null
        private var displays: DisplayManager? = null
        private var voltageMv = 0
        private var chargingDirection: Boolean? = null
        private var currentUa: Int? = null

        fun start() {
            if (watchCharging || ClockMetric.BATTERY_TEMP in metrics || ClockMetric.POWER in metrics) {
                val sticky = runCatching {
                    context.registerReceiver(this, IntentFilter(Intent.ACTION_BATTERY_CHANGED)).also { registered = true }
                }.getOrNull()
                // The caller reads this initial value when applying the configuration.
                if (sticky != null) readings = withBattery(sticky)
            }
            if (historyMetrics.isEmpty() && metrics.all { it == ClockMetric.BATTERY_TEMP }) return
            val thread = HandlerThread("HyperBar-clock", Process.THREAD_PRIORITY_BACKGROUND)
            worker = thread
            thread.start()
            val io = Handler(thread.looper)
            if (ClockMetric.REFRESH_RATE in metrics) {
                displays = runCatching { context.getSystemService(DisplayManager::class.java) }.getOrNull()
                runCatching { displays?.registerDisplayListener(this, io) }
                io.post { onDisplayChanged(Display.DEFAULT_DISPLAY) }
            }
            val sampler = ClockSampler(
                metrics, fallbackCpu = ::cpuTimes, fallbackTemp = ::cpuTemperature,
                readMemory = ::memory, readCurrent = ::batteryCurrent
            )
            if (sampler.nextPoll() == null && historyMetrics.isEmpty()) return
            io.post(object : Runnable {
                override fun run() {
                    val time = SystemClock.uptimeMillis()
                    val result = runCatching { sampler.sample(time) }.getOrNull()
                    val microamps = if (result != null) sampler.currentMicroamps else null
                    val poll = if (result != null) sampler.nextPoll() else time + 30_000L
                    main.post {
                        // Only merge the worker fields. Broadcasts/display events can arrive mid-sample.
                        if (active !== this@Session) return@post
                        currentUa = microamps
                        val merged = (result ?: ClockReadings.EMPTY).copy(
                            batteryTemp = readings.batteryTemp, charging = readings.charging,
                            refreshRate = readings.refreshRate, power = power()
                        )
                        publish(history.merge(merged, time))
                        val next = listOfNotNull(poll, history.nextSample).minOrNull() ?: return@post
                        io.postAtTime(this, next.coerceAtLeast(SystemClock.uptimeMillis() + 100L))
                    }
                }
            })
        }

        private fun memory(): ClockMemory? = runCatching {
            val manager = context.getSystemService(ActivityManager::class.java) ?: return null
            val info = ActivityManager.MemoryInfo()
            manager.getMemoryInfo(info)
            memoryReading(info.availMem, info.totalMem)
        }.getOrNull()

        private fun batteryCurrent(): Int? = runCatching {
            context.getSystemService(BatteryManager::class.java)
                ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        }.getOrNull()

        private fun power(): Int? = batteryPower(currentUa, voltageMv, chargingDirection)

        // DisplayListener callbacks run on the same worker as the file and battery reads.
        override fun onDisplayAdded(displayId: Int) = onDisplayChanged(displayId)
        override fun onDisplayRemoved(displayId: Int) = onDisplayChanged(displayId)
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY) return
            val rate = runCatching { refreshHertz(displays?.getDisplay(displayId)?.refreshRate) }.getOrNull()
            main.post {
                if (active === this) publish(readings.copy(refreshRate = rate))
            }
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
            voltageMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
            chargingDirection = when (status) {
                BatteryManager.BATTERY_STATUS_CHARGING -> true
                BatteryManager.BATTERY_STATUS_DISCHARGING, BatteryManager.BATTERY_STATUS_NOT_CHARGING -> false
                else -> null // Full or unknown: keep the measured current direction.
            }
            return readings.copy(batteryTemp = temperature, charging = watchCharging && charging, power = power())
        }

        private fun publish(value: ClockReadings) {
            if (value == readings) return
            readings = value
            onChange(value)
        }

        fun close() {
            if (registered) runCatching { context.unregisterReceiver(this) }
            runCatching { displays?.unregisterDisplayListener(this) }
            worker?.quit()
            main.removeCallbacksAndMessages(null)
        }
    }
}
