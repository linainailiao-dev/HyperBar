package com.hyperlyric.status.common.ipc

import org.junit.Assert.*
import org.junit.Test

class CompanionSessionTest {
    private val session = CompanionSession()
    private val online = SystemUiStatus(connected = true, systemUiPid = 42, supportsClockPosition = true)
    @Test fun timeoutAndLateRepliesNeverResurrectOldProcesses() {
        session.begin(1, 1500)
        session.report(online.copy(probeId = 1))
        assertTrue(session.status.isSystemUiConnected)
        session.begin(2, 1700)
        assertFalse(session.status.isSystemUiConnected)
        session.begin(3, 1800)
        session.timeout(2)
        session.report(online.copy(probeId = 2))
        session.report(online)
        assertFalse(session.status.isSystemUiConnected)
        session.timeout(3)
        session.report(online.copy(probeId = 3))
        assertFalse(session.status.isSystemUiConnected)
        session.begin(4, 3000)
        session.report(online.copy(probeId = 4, systemUiPid = 55))
        session.report(online.copy(probeId = 3))
        session.report(online)
        assertTrue(session.status.isSystemUiConnected)
        assertEquals(55, session.status.systemUiPid)
    }

    @Test fun legacyHeartbeatsMustBeFreshAndDoNotClaimSupport() {
        val legacy = SystemUiStatus.fromJson("""{"connected":true,"systemUiPid":6,"timestampMs":500}""")
        session.begin(5, 600)
        session.report(legacy)
        assertFalse(session.status.isSystemUiConnected)
        session.report(legacy.copy(timestampMs = 601))
        assertTrue(session.status.isSystemUiConnected)
        assertFalse(session.status.supportsClockPosition)
    }

    @Test fun confirmationIsBoundToLatestSuccessfulPublicationOnly() {
        session.sent(10, true)
        session.sent(11, true)
        session.report(online.copy(appliedConfigId = 10))
        assertTrue(session.status.deliveryMessage.contains("等待"))
        session.report(online.copy(appliedConfigId = 11))
        assertTrue(session.status.deliveryMessage.contains("已确认"))
        session.sent(12, false, "发送失败")
        session.report(online.copy(appliedConfigId = 11))
        assertEquals("发送失败", session.status.deliveryMessage)
    }

    @Test fun hookAndProtocolFlagsRoundTripIndependently() {
        val fresh = online.copy(probeId = 12, appliedConfigId = 123, customClockAttached = true)
        assertEquals(fresh, SystemUiStatus.fromJson(fresh.toJson()))
        assertFalse(fresh.clockHooked)
        assertFalse(fresh.clockSecondsAttached)
    }
}
