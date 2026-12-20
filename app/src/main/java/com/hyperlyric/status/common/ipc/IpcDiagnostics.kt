package com.hyperlyric.status.common.ipc

import android.os.SystemClock
import android.util.Log

/** Never log exception messages or payloads, which may contain a project or lyrics. */
internal object IpcDiagnostics {
    private class Failure(var count: Int = 0, var lastLog: Long = -60_000L)
    private val failures = mutableMapOf<String, Failure>()
    @Volatile var latest: String = ""
        private set

    @Synchronized
    fun record(stage: String, error: Throwable? = null): String {
        val failure = failures.getOrPut(stage) { Failure() }
        val reason = error?.javaClass?.simpleName ?: "无响应"
        latest = "$stage · $reason（${++failure.count} 次）"
        val now = SystemClock.elapsedRealtime()
        if (now - failure.lastLog >= 60_000L) {
            failure.lastLog = now
            Log.w("HyperBar", latest)
        }
        return latest
    }
}
