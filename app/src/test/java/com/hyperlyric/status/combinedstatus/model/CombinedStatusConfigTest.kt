package com.hyperlyric.status.combinedstatus.model

import org.junit.Assert.*
import org.junit.Test

class CombinedStatusConfigTest {
    @Test fun colorAndProfileResetUseTheSameDefaultsForEachRingStyle() {
        fun check(style: CombinedStyle, ring: RingStyle, charging: Int, low: Int) {
            val config = CombinedStatusConfig(style = style, ringStyle = ring)
                .edit(style, ring) { it.copy(chargingColor = 0, lowColor = 0, saverColor = 0) }
            val defaults = StyleSettings.defaultsFor(style, ring)
            assertEquals(charging, defaults.chargingColor)
            assertEquals(low, defaults.lowColor)
            assertEquals(defaults, config.reset(style, ring).active)
        }
        check(CombinedStyle.RING, RingStyle.APPLE_DUO, 0xFF56DF83.toInt(), 0xFFFF4541.toInt())
        check(CombinedStyle.RING, RingStyle.CLASSIC, 0xFF18C981.toInt(), 0xFFFF4B55.toInt())
        check(CombinedStyle.IOS26, RingStyle.APPLE_DUO, 0xFF34C759.toInt(), 0xFFFF3B30.toInt())
    }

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
        assertTrue(reset.avoidIsland)
        assertEquals(2.398f, noSim.aspect(showNetwork = false), 0.01f)
    }

    @Test fun perPartScalesAdjustIos26MetricsAndRemainIndependentPerStyle() {
        val ios = CombinedStyle.IOS26
        val capsule = CombinedStyle.CAPSULE
        val base = CombinedStatusConfig(enabled = true, style = ios)

        assertEquals(100, base.active.signalScale)
        assertEquals(100, base.active.wifiScale)
        assertEquals(100, base.active.networkScale)
        assertEquals(100, base.active.batteryScale)
        assertEquals(100, base.active.textScale)
        assertEquals(100, base.active.boltScale)
        assertEquals(100, base.active.clockScale)
        assertEquals(1.0f, base.maxVerticalScale, 0.001f)

        val big5g = base.edit(ios) { it.copy(networkScale = 130, boltScale = 135) }
        assertTrue("Growing 5G text scale should expand iOS 26 aspect width", big5g.aspect > base.aspect)
        assertEquals(1.30f, big5g.maxVerticalScale, 0.001f)
        assertEquals(135, big5g.active.boltScale)
        // Other styles stay completely untouched
        assertEquals(100, big5g.copy(style = capsule).active.networkScale)
        assertEquals(100, big5g.copy(style = capsule).active.boltScale)

        val smallAll = base.edit(ios) {
            it.copy(signalScale = 75, wifiScale = 80, networkScale = 75, batteryScale = 80)
        }
        assertTrue("Shrinking parts should reduce iOS 26 aspect width", smallAll.aspect < base.aspect)
        assertEquals(1.0f, smallAll.maxVerticalScale, 0.001f)

        // When signal is hidden, signalScale must not inflate maxVerticalScale or aspect
        val noSimBigSignal = base.edit(ios) { it.copy(sim = SimMode.NONE, signalScale = 135) }
        assertEquals(1.0f, noSimBigSignal.maxVerticalScale, 0.001f)
        assertEquals(base.edit(ios) { it.copy(sim = SimMode.NONE) }.aspect, noSimBigSignal.aspect, 0.001f)

        // Reset restores all per-part scales to 100
        val reset = big5g.reset(ios)
        assertEquals(100, reset.active.networkScale)
        assertEquals(100, reset.active.boltScale)
        assertEquals(base.aspect, reset.aspect, 0.001f)
    }

    @Test fun perPartThicknessAndFontWeightDefaultsNormalizeAndResetIndependently() {
        val ios = CombinedStyle.IOS26
        val capsule = CombinedStyle.CAPSULE
        val ring = CombinedStyle.RING
        val baseIos = CombinedStatusConfig(enabled = true, style = ios)
        val baseCapsule = CombinedStatusConfig(enabled = true, style = capsule)

        assertEquals(100, baseIos.active.stroke)
        assertEquals(100, baseIos.active.signalStroke)
        assertEquals(100, baseIos.active.wifiStroke)
        assertEquals(100, baseIos.active.boltStroke)
        assertEquals(800, baseIos.active.networkWeight)
        assertEquals(800, baseIos.active.textWeight)
        assertEquals(800, baseIos.active.clockWeight)

        assertEquals(900, baseCapsule.active.networkWeight)
        assertEquals(900, baseCapsule.active.textWeight)
        assertEquals(900, baseCapsule.active.clockWeight)
        assertEquals(900, StyleSettings.defaultsFor(ring).textWeight)

        assertEquals(300, StyleSettings.normalizeWeight(150))
        assertEquals(300, StyleSettings.normalizeWeight(324))
        assertEquals(350, StyleSettings.normalizeWeight(325))
        assertEquals(450, StyleSettings.normalizeWeight(470))
        assertEquals(500, StyleSettings.normalizeWeight(480))
        assertEquals(750, StyleSettings.normalizeWeight(750))
        assertEquals(900, StyleSettings.normalizeWeight(1200))

        val tuned = baseIos.edit(ios) {
            it.copy(
                signalStroke = 120,
                wifiStroke = 80,
                networkWeight = 600,
                textWeight = 500,
                boltStroke = 130
            )
        }.edit(capsule) {
            it.copy(
                stroke = 115,
                clockWeight = 400
            )
        }

        assertEquals(120, tuned.active.signalStroke)
        assertEquals(80, tuned.active.wifiStroke)
        assertEquals(600, tuned.active.networkWeight)
        assertEquals(500, tuned.active.textWeight)
        assertEquals(130, tuned.active.boltStroke)
        assertEquals(115, tuned.copy(style = capsule).active.stroke)
        assertEquals(400, tuned.copy(style = capsule).active.clockWeight)
        assertEquals(100, tuned.copy(style = capsule).active.signalStroke)

        val resetIos = tuned.reset(ios)
        assertEquals(StyleSettings.defaultsFor(ios), resetIos.active)
        assertEquals(115, resetIos.copy(style = capsule).active.stroke)
        assertEquals(400, resetIos.copy(style = capsule).active.clockWeight)
    }

    @Test fun networkLabelToggleControlsCellularVisibilityWidthAndVerticalScale() {
        val ios = CombinedStyle.IOS26
        val capsule = CombinedStyle.CAPSULE
        val baseIos = CombinedStatusConfig(enabled = true, style = ios)

        assertTrue(baseIos.active.showNetworkLabel)
        assertTrue(baseIos.showsNetworkSlot(hasWifi = false))
        assertTrue(baseIos.showsNetworkSlot(hasWifi = true))
        assertFalse(baseIos.showsNetworkSlot(hasWifi = true, hideNetworkByIsland = true))

        val hidden5g = baseIos.edit(ios) { it.copy(showNetworkLabel = false, networkScale = 135) }
        assertFalse(hidden5g.active.showNetworkLabel)
        assertFalse(hidden5g.showsNetworkSlot(hasWifi = false))
        assertTrue(hidden5g.showsNetworkSlot(hasWifi = true))
        assertFalse(hidden5g.showsNetworkSlot(hasWifi = true, hideNetworkByIsland = true))

        // Cellular hides the network slot on iOS 26 so width collapses to [Signal][Battery].
        assertTrue(hidden5g.aspect(showNetwork = false) < baseIos.aspect(showNetwork = true))
        // When showNetworkLabel is off, networkScale must not inflate Wi-Fi slot width or maxVerticalScale.
        assertEquals(1.0f, hidden5g.maxVerticalScale, 0.001f)
        assertEquals(baseIos.aspect(showNetwork = true), hidden5g.aspect(showNetwork = true), 0.001f)

        // Independent per style and restored by reset().
        assertTrue(hidden5g.copy(style = capsule).active.showNetworkLabel)
        val resetIos = hidden5g.reset(ios)
        assertTrue(resetIos.active.showNetworkLabel)
        assertTrue(resetIos.showsNetworkSlot(hasWifi = false))
    }
}
