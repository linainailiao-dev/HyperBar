package com.hyperlyric.status.statusbarorder.model

import com.hyperlyric.status.combinedstatus.model.CombinedStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusBarOrderConfigTest {

    @Test
    fun secondsOnlyAndReturningToOpeningStyleKeepOriginalSwitch() {
        val initial = StatusBarOrderConfig().toggleSide(StatusBarItem.WIFI).withClockStyle(3f, -1f, 110)
        repeat(2) { assertEquals(initial, initial.clockDraft(3f, -1f, 110)) }
        assertTrue(initial.clockDraft(4f, -1f, 110).enabled)
        assertEquals(initial, initial.clockDraft(3f, -1f, 110))
        assertFalse(initial.clockDraft(0f, 0f, 100).enabled)
        assertTrue(initial.copy(enabled = true).clockDraft(0f, 0f, 100).enabled)
    }

    @Test
    fun labelDraftUsesOpeningSwitchAndNormalizedText() {
        val initial = StatusBarOrderConfig(clockOffsetXDp = 1f)
        assertTrue(initial.networkDraft("", "5G+", "").enabled)
        assertEquals(initial, initial.networkDraft("", "  ", ""))
        val old = initial.withNetworkLabels("", "N", "")
        assertTrue(old.networkDraft("", "X", "").enabled)
        assertEquals(old, old.networkDraft("", " N ", ""))
        assertTrue(old.copy(enabled = true).networkDraft("", "", "").enabled)
    }

    @Test
    fun defaultsAreInactiveAndStayOnFastPath() {
        val cfg = StatusBarOrderConfig()
        assertFalse(cfg.enabled)
        assertTrue(cfg.isDefault)
        assertFalse(cfg.isActive)
        assertFalse(cfg.isCrossSide)
        assertFalse(cfg.needsMobileSplit)
        assertTrue(cfg.isIos26ContiguousDefault())
        assertFalse(cfg.needsIos26Split(combinedEnabled = true, combinedStyle = CombinedStyle.IOS26))
        assertFalse(cfg.needsUnifiedLayout(combinedEnabled = true, combinedStyle = CombinedStyle.IOS26))
        assertEquals(StatusBarOrderConfig.DEFAULT_LEFT, cfg.leftOrder)
        assertEquals(StatusBarOrderConfig.DEFAULT_RIGHT, cfg.rightOrder)
    }

    @Test
    fun legacyMobileIdMigratesToNetworkTypeThenSignal() {
        val cfg = StatusBarOrderConfig.fromIds(
            enabled = true,
            leftIds = listOf("notifications", "clock"),
            rightIds = listOf("wifi", "mobile", "network_speed", "status_icons", "battery")
        )
        assertTrue(cfg.enabled)
        assertEquals(listOf(StatusBarItem.NOTIFICATIONS, StatusBarItem.CLOCK, StatusBarItem.LYRIC), cfg.leftOrder)
        assertEquals(
            listOf(
                StatusBarItem.WIFI,
                StatusBarItem.NETWORK_TYPE,
                StatusBarItem.MOBILE_SIGNAL,
                StatusBarItem.NETWORK_SPEED,
                StatusBarItem.STATUS_ICONS,
                StatusBarItem.BATTERY
            ),
            cfg.rightOrder
        )
        assertFalse(cfg.needsMobileSplit)
        assertFalse(cfg.isCrossSide)
    }

    @Test
    fun normalizeDeduplicatesAcrossSidesAndAppendsMissingItems() {
        val cfg = StatusBarOrderConfig.fromIds(
            enabled = true,
            leftIds = listOf("clock", "wifi", "clock", "unknown", null),
            rightIds = listOf("wifi", "battery")
        )
        assertEquals(
            listOf(StatusBarItem.CLOCK, StatusBarItem.LYRIC, StatusBarItem.WIFI, StatusBarItem.NOTIFICATIONS),
            cfg.leftOrder
        )
        assertEquals(
            listOf(
                StatusBarItem.BATTERY,
                StatusBarItem.NETWORK_SPEED,
                StatusBarItem.STATUS_ICONS,
                StatusBarItem.NETWORK_TYPE,
                StatusBarItem.MOBILE_SIGNAL
            ),
            cfg.rightOrder
        )
        assertEquals(StatusBarItem.entries.toSet(), (cfg.leftOrder + cfg.rightOrder).toSet())
        assertEquals(StatusBarItem.entries.size, cfg.leftOrder.size + cfg.rightOrder.size)
        assertTrue(cfg.isCrossSide)
    }

    @Test
    fun nullJsonReturnsDefaultConfig() {
        val cfg = StatusBarOrderConfig.fromJsonObject(null)
        assertEquals(StatusBarOrderConfig(), cfg)
    }

    @Test
    fun mobileSplitDetectsReverseSeparationAndCrossSide() {
        val reversed = StatusBarOrderConfig(
            enabled = true,
            rightOrder = listOf(
                StatusBarItem.NETWORK_SPEED,
                StatusBarItem.STATUS_ICONS,
                StatusBarItem.MOBILE_SIGNAL,
                StatusBarItem.NETWORK_TYPE,
                StatusBarItem.WIFI,
                StatusBarItem.BATTERY
            )
        )
        assertTrue(reversed.needsMobileSplit)
        assertTrue(reversed.needsUnifiedLayout(combinedEnabled = false, combinedStyle = CombinedStyle.RING))

        val separated = StatusBarOrderConfig(enabled = true)
            .moveItemTo(StatusBarItem.NETWORK_TYPE, BarSide.RIGHT, 0)
        assertTrue(separated.needsMobileSplit)

        val crossSide = StatusBarOrderConfig(enabled = true)
            .moveItemTo(StatusBarItem.NETWORK_TYPE, BarSide.LEFT, 2)
        assertTrue(crossSide.needsMobileSplit)
        assertTrue(crossSide.isCrossSide)
    }

    @Test
    fun crossSideIosOrderingKeepsTheBatteryIndependentOfMappedLabels() {
        val default = StatusBarOrderConfig(enabled = true).withNetworkLabels("", "5GA", "")
        assertFalse(default.needsIos26Split(true, CombinedStyle.IOS26))
        val cfg = default.moveItemTo(StatusBarItem.NETWORK_SPEED, BarSide.LEFT, 1)
            .moveItemTo(StatusBarItem.STATUS_ICONS, BarSide.LEFT, 2)
        assertTrue(cfg.isIos26ContiguousDefault())
        assertTrue(cfg.needsUnifiedLayout(true, CombinedStyle.IOS26))
        assertTrue(cfg.needsIos26Split(true, CombinedStyle.IOS26))
        assertFalse(cfg.needsIos26Split(true, CombinedStyle.CAPSULE))
        assertFalse(cfg.copy(enabled = false).needsIos26Split(true, CombinedStyle.IOS26))
        assertEquals(listOf(StatusBarItem.MOBILE_SIGNAL, StatusBarItem.NETWORK_TYPE,
            StatusBarItem.WIFI, StatusBarItem.BATTERY), cfg.ios26PartOrder(cfg.rightOrder))
        assertEquals(StatusBarItem.NETWORK_TYPE, cfg.rightOrder.first())
        val custom = cfg.moveItemTo(StatusBarItem.BATTERY, BarSide.RIGHT, 1)
        assertEquals(custom.rightOrder, custom.ios26PartOrder(custom.rightOrder))
    }

    @Test
    fun ios26SplitTracksUnifiedOrderingAndKeepsSameSideFastPath() {
        val movedSpeed = StatusBarOrderConfig(enabled = true)
            .moveItemTo(StatusBarItem.STATUS_ICONS, BarSide.RIGHT, 0)
        assertTrue(movedSpeed.isIos26ContiguousDefault())
        assertFalse(movedSpeed.needsIos26Split(true, CombinedStyle.IOS26))
        assertFalse(movedSpeed.needsUnifiedLayout(true, CombinedStyle.IOS26))
        assertTrue(movedSpeed.isRightFastActive(true, CombinedStyle.IOS26))

        val iosNativeOrder = StatusBarOrderConfig(
            enabled = true,
            rightOrder = listOf(
                StatusBarItem.NETWORK_SPEED,
                StatusBarItem.STATUS_ICONS,
                StatusBarItem.MOBILE_SIGNAL,
                StatusBarItem.WIFI,
                StatusBarItem.NETWORK_TYPE,
                StatusBarItem.BATTERY
            )
        )
        assertTrue(iosNativeOrder.isIos26ContiguousDefault())
        assertTrue(iosNativeOrder.needsMobileSplit)
        assertTrue(iosNativeOrder.needsIos26Split(true, CombinedStyle.IOS26))
        assertEquals(iosNativeOrder.rightOrder, iosNativeOrder.ios26PartOrder(iosNativeOrder.rightOrder))

        val splitBattery = StatusBarOrderConfig(enabled = true)
            .moveItemTo(StatusBarItem.BATTERY, BarSide.RIGHT, 2)
        assertFalse(splitBattery.isIos26ContiguousDefault())
        assertTrue(splitBattery.needsIos26Split(true, CombinedStyle.IOS26))
        assertTrue(splitBattery.needsUnifiedLayout(true, CombinedStyle.IOS26))
        assertFalse(splitBattery.needsIos26Split(true, CombinedStyle.CAPSULE))
        assertFalse(splitBattery.needsIos26Split(false, CombinedStyle.IOS26))
        assertFalse(splitBattery.copy(enabled = false).needsIos26Split(true, CombinedStyle.IOS26))
        assertTrue(splitBattery.isRightFastActive(true, CombinedStyle.CAPSULE))
    }

    @Test
    fun moveToggleEmptySideControlCenterOrderAndReset() {
        var cfg = StatusBarOrderConfig(enabled = true)
        cfg = cfg.moveItemTo(StatusBarItem.CLOCK, BarSide.RIGHT, 99)
        cfg = cfg.moveItemTo(StatusBarItem.LYRIC, BarSide.RIGHT, 0)
        cfg = cfg.moveItemTo(StatusBarItem.NOTIFICATIONS, BarSide.RIGHT, 0)
        assertTrue(cfg.leftOrder.isEmpty())
        assertEquals(StatusBarItem.entries.size, cfg.rightOrder.size)
        assertEquals(StatusBarItem.CLOCK, cfg.rightOrder.last())
        assertEquals(StatusBarItem.NOTIFICATIONS, cfg.rightOrder.first())

        val cc = cfg.controlCenterOrder
        assertFalse(StatusBarItem.LYRIC in cc)
        assertFalse(StatusBarItem.CLOCK in cc)
        assertFalse(StatusBarItem.NOTIFICATIONS in cc)
        assertEquals(StatusBarOrderConfig.DEFAULT_RIGHT, cc)

        val toggled = StatusBarOrderConfig(enabled = true).toggleSide(StatusBarItem.WIFI)
        assertEquals(BarSide.LEFT, toggled.sideOf(StatusBarItem.WIFI))
        assertEquals(StatusBarItem.WIFI, toggled.leftOrder.last())
        assertEquals(StatusBarItem.WIFI, toggled.controlCenterOrder.first())

        val toggledBack = toggled.toggleSide(StatusBarItem.WIFI)
        assertEquals(BarSide.RIGHT, toggledBack.sideOf(StatusBarItem.WIFI))
        assertEquals(StatusBarItem.WIFI, toggledBack.rightOrder.first())

        val movedAdj = StatusBarOrderConfig(enabled = true).moveAdjacent(StatusBarItem.CLOCK, 1)
        assertEquals(listOf(StatusBarItem.LYRIC, StatusBarItem.CLOCK, StatusBarItem.NOTIFICATIONS), movedAdj.leftOrder)
        val atEnd = movedAdj.moveAdjacent(StatusBarItem.CLOCK, 1)
        assertEquals(listOf(StatusBarItem.LYRIC, StatusBarItem.NOTIFICATIONS, StatusBarItem.CLOCK), atEnd.leftOrder)
        assertEquals(atEnd, atEnd.moveAdjacent(StatusBarItem.CLOCK, 1))

        val reset = cfg.resetOrder()
        assertTrue(reset.enabled)
        assertTrue(reset.isDefault)
    }
}
