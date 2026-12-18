package com.hyperlyric.status.statusbarorder.model

import com.hyperlyric.status.statusbarorder.model.StatusBarItem.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneIconLayoutTest {
    private val order = StatusBarOrderConfig(true, listOf(NOTIFICATIONS), StatusBarOrderConfig.DEFAULT_RIGHT + CLOCK)
    private val planner = StatusBarOrderPlanner
    private val row = listOf(
        LayoutPieceInput(0, NETWORK_SPEED, 44),
        LayoutPieceInput(1, STATUS_ICONS, 56, 13, iconSlot = "vpn"),
        LayoutPieceInput(2, STATUS_ICONS, 37, 15, iconSlot = "bluetooth"),
        LayoutPieceInput(3, MOBILE_SIGNAL, 52, 19),
        LayoutPieceInput(4, WIFI, 42, 23),
        LayoutPieceInput(5, BATTERY, 75, 23),
        LayoutPieceInput(6, CLOCK, 103, 16)
    )
    private val icons = row.dropLast(1)

    private fun phone(
        end: List<LayoutPieceInput> = row,
        start: List<LayoutPieceInput> = emptyList(),
        rtl: Boolean = false,
        width: Int = 408,
        config: StatusBarOrderConfig = order
    ): PhoneIconLayout {
        val left = start.mapIndexed { i, p -> p.copy(id = i) }
        val right = end.mapIndexed { i, p -> p.copy(id = i + left.size) }
        val bounds = if (rtl) ZoneBounds(112, 112 + width, 680, 1008)
            else ZoneBounds(112, 440, 1008 - width, 1008)
        val outputs = planner.planDualZoneLayout(rtl, bounds, left, right)
        val clock = planner.mirrorClockSlot(rtl, config.rightOrder, if (rtl) 112 else 1008 - width,
            width, left.size, (left + right).indexOfFirst { it.item == CLOCK }, outputs, 8)
        return PhoneIconLayout(config, rtl, 1120, if (rtl) 112 else 1008, clock, left, right, outputs)
    }

    @Test
    fun recordingReproDropsBothIconsBeforeClockReservationAndKeepsSpeedAt611() {
        val phone = phone()
        val expanded = planner.planSingleEndZoneLayout(false, 0, 408, icons)
        val previous = planner.planSingleEndZoneLayout(false, 0, 408, icons, phone.clockSlot)
        assertTrue(expanded.all { it.visible })
        assertEquals(490, previous[0].targetLeftPx + 600)
        assertEquals(611, phone.outputs[0].targetLeftPx)
        val mirror = phone.project(icons, 0, 408, 408, false)
        assertEquals(listOf(611, 674, 749, 814), mirror.filter { it.visible }.map { it.targetLeftPx + 600 })
        assertEquals(listOf(1, 2), mirror.filterNot { it.visible }.map { it.id })
        assertEquals(expanded, planner.planSingleEndZoneLayout(false, 0, 408, icons))
    }

    @Test
    fun hiddenAtSourceBeforePackingAndIndependentOfClockPresence() {
        val phone = phone(icons.filterNot { it.item == STATUS_ICONS })
        val mirror = phone.project(icons, 0, 408, 408, false)
        assertEquals(listOf(0, 3, 4, 5), mirror.filter { it.visible }.map { it.id })
        assertEquals(phone.outputs.map { it.targetLeftPx }, mirror.filter { it.visible }.map { it.targetLeftPx + 600 })
    }

    @Test
    fun mirrorOrderIsNotAnIdentityAndMissingViewsDoNotMoveSiblings() {
        val phone = phone(width = 530)
        val reversed = listOf(icons[5], icons[2], icons[1], icons[0], icons[1].copy(id = 9, iconSlot = "alarm"))
        val mirror = phone.project(reversed, 0, 270, 270, false)
        for (out in mirror.take(4)) {
            assertTrue(out.visible)
            assertEquals(phone.outputs[out.id].targetLeftPx, out.targetLeftPx + 738)
        }
        assertFalse(mirror.last().visible)
    }

    @Test
    fun sameSlotDuplicatesConsumeTheirOwnDroppedOrVisibleOccurrence() {
        val duplicates = row.map { if (it.item == STATUS_ICONS) it.copy(iconSlot = "same") else it }
        val phone = phone(duplicates, width = 460)
        val mirror = phone.project(duplicates.dropLast(1), 0, 460, 460, false)
        assertFalse(mirror[1].visible)
        assertTrue(mirror[2].visible)
        assertEquals(phone.outputs[2].targetLeftPx, mirror[2].targetLeftPx + 548)
    }

    @Test
    fun rtlKeepsThePhoneSelectionAndProjectsFromThePhysicalLeftEdge() {
        val phone = phone(rtl = true)
        val mirror = phone.project(icons, 10, 254, 280, false)
        for (i in mirror.indices) {
            assertEquals(phone.outputs[i].visible, mirror[i].visible)
            if (mirror[i].visible) assertEquals(phone.outputs[i].targetLeftPx, mirror[i].targetLeftPx + 112)
        }
    }

    @Test
    fun leftNetworkAndSplitPartsKeepTheirCoordinatesAcrossTheCutout() {
        val left = listOf(LayoutPieceInput(0, CLOCK, 70), LayoutPieceInput(1, NOTIFICATIONS, 60, 5),
            LayoutPieceInput(2, NETWORK_TYPE, 32, 6), icons[0].copy(gapStart = 7))
        val right = listOf(icons[3], icons[3].copy(width = 17), icons[5])
        val phone = phone(right, left)
        val pieces = (left.drop(2) + right).mapIndexed { i, p -> p.copy(id = i) }
        val mirror = phone.project(pieces, 0, 250, 250, false)
        assertEquals(phone.outputs.drop(2).map { it.targetLeftPx }, mirror.map { it.targetLeftPx + 758 })
        assertTrue(mirror.take(2).all { it.visible && it.targetLeftPx < 0 })
    }

    @Test
    fun widerReplacementDoesNotOverrunClockOrResurrectFilteredIcons() {
        val phone = phone()
        val wider = icons.map { if (it.item == BATTERY) it.copy(width = 91) else it }
        val mirror = phone.project(wider, 0, 408, 408, false).associateBy { it.id }
        assertTrue(mirror.keys == wider.indices.toSet())
        assertFalse(mirror.getValue(1).visible)
        assertFalse(mirror.getValue(2).visible)
        val battery = mirror.getValue(5)
        assertTrue(battery.visible)
        assertTrue(battery.targetLeftPx + battery.allocatedWidthPx + 600 <= phone.outputs.last().targetLeftPx)
    }

    @Test
    fun switchingToNativeShadeNetworkKeepsSignalsButDoesNotUnhideStatusIcons() {
        val phone = phone(listOf(row[0], row[5].copy(width = 170), row[6]))
        val native = phone.project(icons, 0, 408, 408, true)
        assertEquals(setOf(0, 3, 4, 5), native.filter { it.visible }.map { it.id }.toSet())
        val combined = phone.project(icons, 0, 408, 408, false)
        assertEquals(setOf(0, 5), combined.filter { it.visible }.map { it.id }.toSet())
    }

    @Test
    fun sameSizeSlotChangeAndNewOverflowSelectionUpdateTheMirror() {
        val narrow = phone()
        val wide = phone(width = 530)
        val replacement = phone(row.map { if (it.id == 1) it.copy(iconSlot = "mute") else it }, width = 530)
        assertFalse(narrow.project(icons, 0, 530, 530, false)[1].visible)
        assertTrue(wide.project(icons, 0, 530, 530, false)[1].visible)
        assertTrue(wide != replacement)
        assertFalse(replacement.project(icons, 0, 530, 530, false)[1].visible)
        assertEquals(wide, phone(width = 530))
    }

    @Test
    fun staleDisabledUnknownAndLockedSourcesNeverMatch() {
        val phone = phone()
        assertTrue(phone.matches(0, order, false, 1120))
        for (state in listOf(-1, 1, 2)) assertFalse(phone.matches(state, order, false, 1120))
        assertFalse(phone.matches(0, order.copy(enabled = false), false, 1120))
        assertFalse(phone.matches(0, order.copy(leftOrder = emptyList()), false, 1120))
        assertFalse(phone.matches(0, order, true, 1120))
        assertFalse(phone.matches(0, order, false, 2436))
        assertFalse(phone.matches(0, order, false, 0))
    }
}
