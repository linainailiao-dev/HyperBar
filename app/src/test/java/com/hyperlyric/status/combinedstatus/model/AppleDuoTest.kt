package com.hyperlyric.status.combinedstatus.model

import com.hyperlyric.status.combinedstatus.renderer.AppleDuoLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppleDuoTest {
    private val ring = CombinedStyle.RING
    private val classic = CombinedStatusConfig(style = ring)
    private val duo = classic.copy(ringStyle = RingStyle.APPLE_DUO)

    @Test fun duoIsARingVariantNotANewPrimaryStyle() {
        assertEquals(4, CombinedStyle.entries.size)
        assertEquals(RingStyle.CLASSIC, classic.ringStyle)
        assertEquals(StyleSettings.defaultsFor(ring), classic.active)
        assertEquals(24, duo.active.heightDp)
        assertEquals(1f, duo.aspect, .001f)
        assertEquals(SimMode.BOTH, duo.active.sim)
        for (style in CombinedStyle.entries.filterNot { it == ring }) {
            val switched = duo.copy(style = style)
            assertFalse(switched.isDuo)
            assertEquals(StyleSettings.defaultsFor(style), switched.active)
            assertEquals(duo, switched.copy(style = ring))
        }
    }

    @Test fun delayedEditsAndResetStayInTheirOwnProfile() {
        val original = classic.edit(ring) { it.copy(heightDp = 15, numbers = false, onLock = false) }
        val tuned = original.copy(ringStyle = RingStyle.APPLE_DUO)
            .edit(ring) { it.copy(signalScale = 114, iconGap = 73, inShade = false) }
        val back = tuned.copy(ringStyle = RingStyle.CLASSIC)
            .edit(ring, RingStyle.APPLE_DUO) { it.copy(iconGap = 86) }
        assertEquals(original.active, back.active)
        assertEquals(86, back.copy(ringStyle = RingStyle.APPLE_DUO).active.iconGap)
        assertEquals(original, back.reset(ring, RingStyle.APPLE_DUO))
        assertEquals(tuned.active, tuned.reset(ring, RingStyle.CLASSIC).active)
    }

    @Test fun zeroStrengthIsNotAMissingSim() {
        for (a in 0..4) for (b in 0..4) {
            val radio = RadioState(first = a, second = b, dataOnSecond = true)
            assertEquals(a to b, radio.rows(duo.active.sim))
            assertEquals(b to null, radio.rows(SimMode.DATA))
            assertEquals(a to null, radio.copy(second = null).rows(duo.active.sim))
            assertEquals(b to null, radio.copy(first = null).rows(duo.active.sim))
            assertEquals(null to null, radio.rows(SimMode.NONE))
        }
    }

    @Test fun wifiDoesNotDependOnTheNetworkTextSwitch() {
        val noLabel = duo.edit(ring) { it.copy(showNetworkLabel = false) }
        assertFalse(noLabel.showsNetworkSlot(false))
        assertTrue(noLabel.showsNetworkSlot(true))
        assertFalse(noLabel.showsNetworkSlot(true, hideNetworkByIsland = true))
    }

    @Test fun oneArcAndContinuousTopWhenThereIsNoLabel() {
        val layout = AppleDuoLayout()
        val hidden = duo.active.copy(numbers = false)
        for (battery in -1..101) {
            layout.update(hidden, battery, false)
            assertEquals(0f, layout.topHalf, 0f)
            assertEquals(50f, layout.centerY, 0f)
            assertEquals(2.4f * battery.coerceIn(0, 100), layout.sweep, .001f)
        }
        layout.update(hidden, 42, true)
        assertEquals(11f, layout.topHalf, .001f)
        layout.update(hidden.copy(bolt = false), 42, true)
        assertEquals(0f, layout.topHalf, 0f)
    }

    @Test fun headerFollowsTheOneTwoAndThreeDigitWidths() {
        val layout = AppleDuoLayout()
        for ((power, half) in listOf(9 to 14f, 10 to 23.9f, 99 to 23.9f, 100 to 28.3f)) {
            layout.update(duo.active, power, false)
            assertEquals(half, layout.topHalf, .001f)
            layout.update(duo.active, power, true)
            assertEquals(half + 6.8f, layout.topHalf, .001f)
        }
    }

    @Test fun extremeSizesKeepTheHeaderAndBothDotRowsInsideTheGrid() {
        val layout = AppleDuoLayout()
        val large = duo.active.copy(textScale = 130, boltScale = 140, boltStroke = 140,
            signalScale = 135, signalStroke = 135)
        for (gap in 50..150) {
            val c = large.copy(iconGap = gap)
            layout.update(c, 100, true)
            assertTrue(layout.topHalf <= 40.001f)
            val bottom = 83.21f + layout.offset + layout.dotsScale(c, true) *
                (6.12f + 4.06f * kotlin.math.sqrt(1.35f))
            assertTrue(bottom < 100f)
        }
    }
}
