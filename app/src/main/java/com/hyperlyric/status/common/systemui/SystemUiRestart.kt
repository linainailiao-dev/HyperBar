package com.hyperlyric.status.common.systemui

import android.os.SystemClock
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal enum class RestartState {
    IDLE, REQUESTING, RECONNECTING, OFFER_ROOT, ROOT_RUNNING, SUCCESS, UNCONFIRMED, ROOT_FAILED
}

/** In memory only: a fresh user request may approve one reply from the live SystemUI. */
internal class SystemUiRestart(
    private val sendRequest: (String) -> Unit,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val rootRestart: () -> RestartState = { RootSystemUiRestart.run() }
) {
    private class Request(val expiresAt: Long) {
        val id = UUID.randomUUID().toString()
        var oldPid = 0
        val accepted = CompletableDeferred<Unit>()
        val reconnected = CompletableDeferred<Unit>()
    }

    private val mutableState = MutableStateFlow(RestartState.IDLE)
    val state = mutableState.asStateFlow()
    private var pending: Request? = null

    @Synchronized
    fun start() {
        if (mutableState.value != RestartState.IDLE) return
        val request = Request(clock() + 4000L)
        pending = request
        mutableState.value = RestartState.REQUESTING
        scope.launch {
            try {
                sendRequest(request.id)
                withTimeoutOrNull(4000L) { request.accepted.await() }
            } catch (_: RuntimeException) {
                // The provider may be unreachable while an old module is still loaded.
            }
            synchronized(this@SystemUiRestart) {
                if (request.oldPid == 0) {
                    pending = null
                    mutableState.value = RestartState.OFFER_ROOT
                    return@launch
                }
            }
            val connected = withTimeoutOrNull(20000L) { request.reconnected.await() } != null
            synchronized(this@SystemUiRestart) {
                pending = null
                mutableState.value = if (connected) RestartState.SUCCESS else RestartState.UNCONFIRMED
            }
        }
    }

    @Synchronized
    fun onSystemUiReport(pid: Int, id: String?): Boolean {
        val request = pending ?: return false
        if (pid <= 1) return false
        if (request.oldPid != 0) {
            if (pid != request.oldPid) request.reconnected.complete(Unit)
            return false
        }
        if (id != request.id || clock() >= request.expiresAt) return false
        request.oldPid = pid
        mutableState.value = RestartState.RECONNECTING
        request.accepted.complete(Unit)
        return true
    }

    fun confirmRoot() {
        if (!mutableState.compareAndSet(RestartState.OFFER_ROOT, RestartState.ROOT_RUNNING)) return
        scope.launch { mutableState.value = rootRestart() }
    }

    @Synchronized
    fun dismiss() {
        when (mutableState.value) {
            RestartState.REQUESTING, RestartState.RECONNECTING, RestartState.ROOT_RUNNING -> return
            else -> mutableState.value = RestartState.IDLE
        }
    }
}
