package com.hyperlyric.status.combinedstatus.model

import org.junit.Assert.*
import org.junit.Test

class CombinedStatusConfigTest {
    @Test fun secondsAndBatteryPlacementFollowCapsuleTime() {
        val capsule = CombinedStyle.CAPSULE
        val clock = CombinedStatusConfig(style = capsule).edit(capsule) { it.copy(seconds = true) }
        assertTrue(clock.showSeconds)
        assertFalse(clock.batteryInside)
        val off = clock.edit(capsule) { it.copy(clock = false) }
        assertFalse(off.showSeconds)
        assertTrue(off.batteryInside)
        assertFalse(off.edit(capsule) { it.copy(numbers = false) }.batteryInside)
        assertTrue(off.edit(capsule) { it.copy(clock = true) }.showSeconds)
        assertFalse(clock.copy(style = CombinedStyle.RING).showSeconds)
        assertFalse(off.copy(style = CombinedStyle.CRESCENT).batteryInside)
    }

    @Test fun editingAndResetOnlyAffectTheAddressedStyle() {
        val ring = CombinedStyle.RING
        val capsule = CombinedStyle.CAPSULE
        val moon = CombinedStyle.CRESCENT
        val config = CombinedStatusConfig(enabled = true, style = capsule)
            .edit(capsule) { it.copy(clock = false, heightDp = 21) }
            .edit(ring) { it.copy(numbers = false, heightDp = 14, onLock = false) }
        assertTrue(config.active.numbers)
        assertFalse(config.showTime)
        assertEquals(21, config.active.heightDp)
        val other = config.copy(style = ring)
        assertFalse(other.active.numbers)
        assertFalse(other.active.onLock)
        assertEquals(StyleSettings(), other.copy(style = moon).active)
        val reset = other.reset(ring)
        assertTrue(reset.enabled)
        assertEquals(ring, reset.style)
        assertEquals(StyleSettings(), reset.active)
        assertEquals(config.active, reset.copy(style = capsule).active)
    }

    @Test fun ios26StyleUsesDedicatedDefaultsAspectAndIndependentReset() {
        val ios = CombinedStyle.IOS26
        val config = CombinedStatusConfig(enabled = true, style = ios)
        assertFalse(config.showTime)
        assertFalse(config.showSeconds)
        assertFalse(config.batteryInside)
        assertEquals(13, config.active.heightDp)
        assertEquals(20, config.active.lowThreshold)
        assertEquals(0xFF34C759.toInt(), config.active.chargingColor)
        assertEquals(0xFFFF3B30.toInt(), config.active.lowColor)
        assertEquals(0xFFFFCC00.toInt(), config.active.saverColor)
        assertEquals(100, config.active.iconGap)
        assertEquals(5.829f, config.aspect, 0.01f)

        val noSim = config.edit(ios) { it.copy(sim = SimMode.NONE, heightDp = 11) }
        assertEquals(4.062f, noSim.aspect, 0.01f)
        assertEquals(11, noSim.active.heightDp)
        assertEquals(19, noSim.copy(style = CombinedStyle.CAPSULE).active.heightDp)

        val tighter = config.edit(ios) { it.copy(iconGap = 75) }
        assertTrue(tighter.aspect < config.aspect)

        val reset = noSim.reset(ios)
        assertEquals(StyleSettings.defaultsFor(ios), reset.active)
        assertEquals(5.829f, reset.aspect, 0.01f)
    }
}
