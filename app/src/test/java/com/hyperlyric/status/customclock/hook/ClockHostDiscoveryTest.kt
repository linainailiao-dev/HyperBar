package com.hyperlyric.status.customclock.hook

import org.junit.Assert.*
import org.junit.Test

class ClockHostDiscoveryTest {
    @Test fun aSuccessfulRetryDiscoversOnceUntilTheHostIsInvalidated() {
        val discovery = ClockHostDiscovery()
        var attempts = 0
        var scans = 0
        fun enable() {
            if (discovery.ensureInstalled { ++attempts > 1 }) discovery.discover { scans++ }
        }
        enable()
        assertFalse(discovery.installed)
        assertEquals(0, scans)
        enable()
        assertTrue(discovery.installed)
        assertEquals(1, scans)
        repeat(4) { enable() }
        assertEquals(2, attempts)
        assertEquals(1, scans)
        discovery.invalidateHost()
        discovery.invalidateHost()
        enable()
        assertEquals(2, scans)
        assertEquals(2, attempts)
        discovery.reset()
        assertFalse(discovery.installed)
        assertFalse(discovery.needsScan)
        enable()
        assertEquals(3, scans)
    }
}
