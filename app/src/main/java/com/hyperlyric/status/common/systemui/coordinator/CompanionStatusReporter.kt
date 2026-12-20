package com.hyperlyric.status.common.systemui.coordinator

import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import com.hyperlyric.status.common.config.AppConfig
import com.hyperlyric.status.common.hook.HookBridge
import com.hyperlyric.status.common.ipc.IpcContract
import com.hyperlyric.status.common.ipc.IpcDiagnostics
import com.hyperlyric.status.common.ipc.SystemUiStatus
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Owns the bounded companion IPC window, debounced status reporting, one-use SystemUI restart
 * approval handling, and generation-fenced asynchronous configuration loads.
 */
internal class CompanionStatusReporter(
    private val nowMs: () -> Long = SystemClock::elapsedRealtime,
    private val executorOverride: Executor? = null
) {
    private val defaultExecutor by lazy {
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "HyperBar-Status").apply { isDaemon = true }
        }
    }
    private val executor: Executor
        get() = executorOverride ?: defaultExecutor

    @Volatile private var watchUntilMs = 0L
    private var pending = false
    private var pendingContext: Context? = null
    private var pendingBuilder: (() -> SystemUiStatus)? = null
    private var lastReported: SystemUiStatus? = null // executor thread only, without timestamp
    private var configGeneration = 0L
    var appliedConfigId = 0L

    private val flushRunnable = Runnable {
        pending = false
        val ctx = pendingContext
        val builder = pendingBuilder
        pendingContext = null
        pendingBuilder = null
        if (ctx != null && builder != null) send(ctx, null, immediate = false, builder)
    }

    fun openWatchWindow() {
        watchUntilMs = nowMs() + COMPANION_WATCH_MS
    }

    fun isWatchWindowOpen(): Boolean = nowMs() < watchUntilMs

    fun advanceConfigGeneration(): Long = ++configGeneration

    fun loadConfigAsync(
        context: Context,
        handler: Handler?,
        attempt: Int = 0,
        onLoaded: (AppConfig) -> Unit
    ) {
        val generation = ++configGeneration
        executor.execute {
            val loaded = try {
                val res = context.contentResolver.call(
                    IpcContract.PROVIDER_URI,
                    IpcContract.METHOD_GET_CONFIG,
                    null,
                    null
                )
                val json = res?.getString(IpcContract.KEY_CONFIG_JSON)
                if (json.isNullOrBlank()) null else AppConfig.fromJson(json)
            } catch (t: Throwable) {
                IpcDiagnostics.record("读取配置失败", t)
                null
            }
            handler?.post {
                if (generation != configGeneration) return@post
                if (loaded != null) {
                    onLoaded(loaded)
                } else if (attempt < 2) {
                    handler.postDelayed({
                        if (generation == configGeneration) loadConfigAsync(context, handler, attempt + 1, onLoaded)
                    }, CONFIG_RETRY_DELAY_MS)
                }
            }
        }
    }

    fun scheduleReport(
        handler: Handler?,
        context: Context?,
        restartRequest: String? = null,
        immediate: Boolean = false,
        buildStatus: () -> SystemUiStatus
    ) {
        if (handler == null || context == null) return
        if (restartRequest != null) openWatchWindow()
        if (!isWatchWindowOpen()) return
        if (Looper.myLooper() !== handler.looper) {
            handler.post { scheduleReport(handler, context, restartRequest, immediate, buildStatus) }
            return
        }
        if (immediate || restartRequest != null) {
            if (pending) handler.removeCallbacks(flushRunnable)
            pending = false
            pendingContext = null
            pendingBuilder = null
            send(context, restartRequest, immediate = true, buildStatus)
        } else {
            pendingContext = context
            pendingBuilder = buildStatus
            if (!pending) {
                // Sample the latest UI state, not the first event in a burst.
                pending = handler.postDelayed(flushRunnable, STATUS_INTERVAL_MS)
            }
        }
    }

    internal fun shouldDeliver(status: SystemUiStatus, immediate: Boolean): Boolean =
        immediate || status != lastReported

    internal fun recordDelivered(status: SystemUiStatus) {
        lastReported = if (status.probeId == 0L) status else status.copy(probeId = 0L)
    }

    private fun send(
        ctx: Context,
        restartRequest: String?,
        immediate: Boolean,
        buildStatus: () -> SystemUiStatus
    ) {
        if (restartRequest == null && !isWatchWindowOpen()) return
        val status = buildStatus()
        executor.execute {
            try {
                if (!shouldDeliver(status, immediate)) return@execute
                val bundle = Bundle().apply {
                    putString(
                        IpcContract.KEY_STATUS_JSON,
                        status.copy(timestampMs = System.currentTimeMillis()).toJson()
                    )
                    if (restartRequest != null) putString(IpcContract.KEY_RESTART_REQUEST, restartRequest)
                }
                // A busy executor or a sleep/wake cycle can outlive the observation window.
                if (restartRequest == null && !isWatchWindowOpen()) return@execute
                val result = ctx.contentResolver.call(
                    IpcContract.PROVIDER_URI,
                    IpcContract.METHOD_REPORT_STATUS,
                    null,
                    bundle
                )
                if (result?.getBoolean("ok") == true) recordDelivered(status)
                else IpcDiagnostics.record("状态回报未确认")
                // A broadcast alone must never restart SystemUI. Require a one-use app approval.
                if (restartRequest != null && result?.getBoolean(IpcContract.KEY_RESTART_APPROVED) == true &&
                    Application.getProcessName() == IpcContract.SYSTEMUI_PACKAGE
                ) {
                    Process.killProcess(Process.myPid())
                }
            } catch (t: Throwable) {
                IpcDiagnostics.record("状态回报失败", t)
            }
        }
    }

    fun reset(handler: Handler?) {
        handler?.removeCallbacks(flushRunnable)
        watchUntilMs = 0L
        pending = false
        pendingContext = null
        pendingBuilder = null
        lastReported = null
        configGeneration = 0L
        appliedConfigId = 0L
    }

    companion object {
        const val COMPANION_WATCH_MS = 60_000L
        const val STATUS_INTERVAL_MS = 450L
        const val CONFIG_RETRY_DELAY_MS = 2_000L
    }
}
