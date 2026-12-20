package com.hyperlyric.status.common.config

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.SystemClock
import com.hyperlyric.status.common.ipc.ClockPositionFrame
import com.hyperlyric.status.common.ipc.IpcContract
import com.hyperlyric.status.common.ipc.IpcDiagnostics
import com.hyperlyric.status.customclock.model.CustomClockConfig

/** All config and preview broadcasts originate on the main thread. */
internal class ConfigDelivery(private val context: Context, private val main: Handler) {
    private var counter = 0L
    private var base = 0L
    private var reference: CustomClockConfig? = null
    private var lastPreview: AppConfig? = null
    private val settle = Runnable {
        // Recover even if either process missed the baseline or Android merged pending frames.
        lastPreview?.let { publish(it.toSystemUiJson()) }
    }

    fun nextId(): Long = maxOf(SystemClock.elapsedRealtimeNanos(), counter + 1L).also { counter = it }

    fun publish(json: String, configId: Long = 0L): Boolean {
        cancelPreview()
        return snapshot(json, configId, 0L)
    }

    fun cancelPreview() {
        main.removeCallbacks(settle)
        reference = null
        lastPreview = null
        base = 0L
    }

    fun preview(saved: AppConfig, clock: CustomClockConfig, supportsFrames: Boolean) {
        val current = saved.copy(customClock = clock)
        if (!supportsFrames || clock.graph == saved.customClock.graph) {
            publish(current.toSystemUiJson())
            return
        }
        val id = nextId()
        val frame = reference?.let { ClockPositionFrame.between(base, id, it, clock) }
        if (frame == null || !send(Intent(IpcContract.ACTION_CLOCK_POSITION).apply {
                putExtra(IpcContract.KEY_CLOCK_BASE, frame.base)
                putExtra(IpcContract.KEY_CLOCK_FRAME, frame.sequence)
                putExtra(IpcContract.KEY_CLOCK_NODE, frame.nodeId)
                putExtra(IpcContract.KEY_CLOCK_X, frame.x)
                putExtra(IpcContract.KEY_CLOCK_Y, frame.y)
                frame.restX?.let { putExtra(IpcContract.KEY_CLOCK_REST_X, it) }
            })) {
            reference = if (snapshot(current.toSystemUiJson(), 0L, id)) clock else null
            base = id
        }
        lastPreview = current
        main.removeCallbacks(settle)
        main.postDelayed(settle, 160L)
    }

    private fun snapshot(json: String, configId: Long, version: Long): Boolean =
        send(Intent(IpcContract.ACTION_CONFIG_CHANGED).apply {
            putExtra(IpcContract.KEY_CONFIG_JSON, json)
            if (configId != 0L) putExtra(IpcContract.KEY_CONFIG_ID, configId)
            if (version != 0L) putExtra(IpcContract.KEY_CLOCK_BASE, version)
        })

    private fun send(intent: Intent): Boolean = try {
        intent.setPackage(IpcContract.SYSTEMUI_PACKAGE)
        intent.addFlags(Intent.FLAG_RECEIVER_FOREGROUND or Intent.FLAG_RECEIVER_REPLACE_PENDING)
        context.sendBroadcast(intent)
        true
    } catch (t: Throwable) {
        IpcDiagnostics.record("配置广播未发出", t)
        false
    }
}
