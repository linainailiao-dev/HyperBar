package com.hyperlyric.status.common.systemui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemUiRestartTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val signals = mutableListOf<String>()
    private var now = 0L
    private var rootCalls = 0
    private val restart = SystemUiRestart(
        sendRequest = { signals.add(it) },
        clock = { now },
        scope = scope,
        rootRestart = { rootCalls++; RestartState.ROOT_FAILED }
    )

    @After fun shutdown() = scope.cancel()

    @Test fun acceptsOnlyOneMatchingResponseAndWaitsForANewProcess() {
        assertFalse(restart.onSystemUiReport(42, null))
        restart.start()
        restart.start()
        val id = signals.single()
        assertFalse(restart.onSystemUiReport(42, null))
        assertFalse(restart.onSystemUiReport(42, "unrelated"))
        assertFalse(restart.onSystemUiReport(-1, id))
        assertTrue(restart.onSystemUiReport(42, id))
        assertFalse(restart.onSystemUiReport(42, id))
        restart.dismiss()
        restart.confirmRoot()
        assertEquals(0, rootCalls)
        assertEquals(RestartState.RECONNECTING, restart.state.value)
        assertFalse(restart.onSystemUiReport(77, null))
        assertEquals(RestartState.SUCCESS, restart.state.value)
        restart.dismiss()
        assertEquals(RestartState.IDLE, restart.state.value)
        restart.start()
        assertFalse(restart.onSystemUiReport(77, id))
        assertEquals(RestartState.REQUESTING, restart.state.value)
    }

    @Test fun expiredApprovalCannotRestartSystemUi() {
        restart.start()
        now = 4001L
        assertFalse(restart.onSystemUiReport(42, signals.single()))
        assertEquals(0, rootCalls)
    }

    @Test fun failedBroadcastOnlyOffersRootAndRequiresSeparateConfirmation() {
        val blocked = SystemUiRestart(
            sendRequest = { throw SecurityException("blocked") },
            clock = { now }, scope = scope,
            rootRestart = { rootCalls++; RestartState.ROOT_FAILED }
        )
        blocked.confirmRoot()
        blocked.start()
        assertEquals(RestartState.OFFER_ROOT, blocked.state.value)
        assertEquals(0, rootCalls)
        blocked.dismiss()
        blocked.confirmRoot()
        assertEquals(0, rootCalls)
        blocked.start()
        blocked.confirmRoot()
        blocked.confirmRoot()
        assertEquals(1, rootCalls)
        assertEquals(RestartState.ROOT_FAILED, blocked.state.value)
    }

    @Test fun callbackBeforeSendReturnsDoesNotLoseReconnect() {
        lateinit var immediate: SystemUiRestart
        immediate = SystemUiRestart(
            sendRequest = {
                assertTrue(immediate.onSystemUiReport(123, it))
                assertFalse(immediate.onSystemUiReport(124, null))
            },
            clock = { now }, scope = scope
        )
        immediate.start()
        assertEquals(RestartState.SUCCESS, immediate.state.value)
    }
}
