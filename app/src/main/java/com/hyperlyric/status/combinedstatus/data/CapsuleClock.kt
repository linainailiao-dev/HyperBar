package com.hyperlyric.status.combinedstatus.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.text.format.DateFormat
import com.hyperlyric.status.combinedstatus.model.CombinedStatusConfig
import java.util.Date

internal data class CapsuleTimes(val minute: String = "", val second: String? = null) {
    fun textFor(config: CombinedStatusConfig): String = when {
        !config.showTime -> ""
        config.showSeconds -> second ?: minute
        else -> minute
    }
}

/** Single shared ticker. Minute mode relies on SystemUI broadcasts, not a polling loop. */
internal class CapsuleClock(
    private val context: Context,
    private val needsSeconds: () -> Boolean,
    private val changed: () -> Unit
) : BroadcastReceiver() {
    private val handler = Handler(Looper.getMainLooper())
    private val tick = Runnable { refresh() }
    private var active = false
    private var interactive = false
    private var minutePattern = "HH:mm"
    var times = CapsuleTimes()
        private set

    fun setActive(enabled: Boolean) {
        if (enabled == active) return syncSeconds()
        if (enabled && !active) {
            context.registerReceiver(this, IntentFilter().apply {
                addAction(Intent.ACTION_TIME_TICK)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            })
            interactive = context.getSystemService(PowerManager::class.java)?.isInteractive != false
        } else if (!enabled && active) {
            context.unregisterReceiver(this)
        }
        active = enabled
        refreshFormat()
    }

    private fun shouldTick() = active && interactive && needsSeconds()

    fun syncSeconds() {
        if (shouldTick() != (times.second != null)) refresh()
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_SCREEN_ON -> interactive = true
            Intent.ACTION_SCREEN_OFF -> interactive = false
        }
        refreshFormat()
    }

    private fun refreshFormat() {
        minutePattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm"
        refresh()
    }

    private fun refresh() {
        handler.removeCallbacks(tick)
        if (!active) {
            times = CapsuleTimes()
            return
        }
        // A hidden window may no longer get pre-draw callbacks. Recheck before scheduling.
        val seconds = shouldTick()
        val now = Date()
        val next = CapsuleTimes(
            minute = DateFormat.format(minutePattern, now).toString(),
            second = if (seconds) DateFormat.format("$minutePattern:ss", now).toString() else null
        )
        if (next != times) {
            times = next
            changed()
        }
        if (seconds) handler.postDelayed(tick, 1000L - System.currentTimeMillis() % 1000L)
    }
}
