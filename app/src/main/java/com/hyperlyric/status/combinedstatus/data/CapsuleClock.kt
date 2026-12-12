package com.hyperlyric.status.combinedstatus.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.text.format.DateFormat
import java.util.Date

/** Single shared ticker. Minute mode relies on SystemUI broadcasts, not a polling loop. */
internal class CapsuleClock(private val context: Context, private val changed: () -> Unit) : BroadcastReceiver() {
    private val handler = Handler(Looper.getMainLooper())
    private val tick = Runnable { refresh() }
    private var active = false
    private var seconds = false
    private var interactive = false
    private var pattern = "HH:mm"
    var text = ""
        private set

    fun setActive(enabled: Boolean, showSeconds: Boolean) {
        if (enabled == active && seconds == showSeconds) return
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
        seconds = showSeconds
        refreshFormat()
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_SCREEN_ON -> interactive = true
            Intent.ACTION_SCREEN_OFF -> interactive = false
        }
        refreshFormat()
    }

    private fun refreshFormat() {
        val hour = if (DateFormat.is24HourFormat(context)) "HH" else "h"
        pattern = hour + if (seconds && interactive) ":mm:ss" else ":mm"
        refresh()
    }

    private fun refresh() {
        handler.removeCallbacks(tick)
        if (!active) {
            text = ""
            return
        }
        val now = System.currentTimeMillis()
        val next = DateFormat.format(pattern, Date(now)).toString()
        if (next != text) {
            text = next
            changed()
        }
        if (seconds && interactive) handler.postDelayed(tick, 1000L - System.currentTimeMillis() % 1000L)
    }
}
