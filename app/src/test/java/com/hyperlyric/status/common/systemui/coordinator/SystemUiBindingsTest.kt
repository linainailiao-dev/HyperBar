package com.hyperlyric.status.common.systemui.coordinator

import com.hyperlyric.status.combinedstatus.model.CombinedStyle
import com.hyperlyric.status.common.config.AppConfig
import com.hyperlyric.status.common.hook.HookBridge
import com.hyperlyric.status.common.ipc.SystemUiStatus
import com.hyperlyric.status.lyric.hook.StatusBarHookGroups
import com.hyperlyric.status.lyric.island.LeftIslandConfig
import com.hyperlyric.status.lyric.model.LyricConfig
import com.hyperlyric.status.statusbarorder.model.BarSide
import com.hyperlyric.status.statusbarorder.model.StatusBarItem
import com.hyperlyric.status.statusbarorder.model.StatusBarOrderConfig
import org.junit.Assert.*
import org.junit.Test

class SystemUiBindingsTest {
    private val off = AppConfig(lyric = LyricConfig(enabled = false,
        leftIsland = LeftIslandConfig(enabled = true, showAlbumCover = true)))

    @Test fun disabledSkipsBarMediaArtworkAndHiddenStatusGrid() {
        val plan = SystemUiBindings.from(off.copy(statusIconGrid = off.statusIconGrid.copy(enabled = true)))
        assertFalse(plan.needsBar)
        assertFalse(plan.lyrics || plan.notificationLyrics || plan.artwork)
        assertFalse(plan.notificationGrid || plan.combined || plan.statusGrid)
    }

    @Test fun independentClientsKeepOnlySharedSignals() {
        val grid = SystemUiBindings.from(off.copy(notifGrid = off.notifGrid.copy(enabled = true)))
        val battery = SystemUiBindings.from(off.copy(combinedStatus = off.combinedStatus.copy(enabled = true)))
        assertTrue(grid.notificationGrid && !grid.combined)
        assertTrue(battery.combined && !battery.notificationGrid)
        for (plan in listOf(grid, battery)) {
            assertTrue(plan.needsBar)
            assertFalse(plan.lyrics || plan.artwork || plan.notificationLyrics)
        }
    }

    @Test fun hotEnableThenDisableDoesNotKeepPreviousPlan() {
        val on = off.copy(lyric = off.lyric.copy(enabled = true, enableNotificationLyric = false))
        val plan = SystemUiBindings.from(on)
        assertTrue(plan.lyrics && plan.artwork && plan.needsBar)
        assertFalse(plan.notificationLyrics)
        assertFalse(SystemUiBindings.from(off).needsBar)
    }

    @Test fun connectedWithoutLyricsDoesNotReportInactive() {
        val heartbeat = SystemUiStatus(connected = true, systemUiPid = 314, statusBarBound = false)
        assertTrue(heartbeat.isSystemUiConnected)
        assertTrue(heartbeat.copy(statusBarBound = true).isSystemUiConnected)
        assertFalse(heartbeat.copy(connected = false, statusBarBound = true).isSystemUiConnected)
        assertFalse(heartbeat.copy(systemUiPid = 0, statusBarBound = true).isSystemUiConnected)
    }

    @Test fun allFeaturesDisabledShowsStandbyWithoutBarBinding() {
        val status = SystemUiStatus(connected = true, systemUiPid = 314)
        val plan = SystemUiBindings.from(off)
        assertTrue(status.isSystemUiConnected && !plan.needsBar)
        assertFalse(status.statusBarBound || plan.needsClockVisibility)
        val hooks = HookRecorder()
        hooks.applyConfig(off)
        assertTrue(hooks.events.isEmpty())
    }

    @Test fun notificationGridKeepsSharedTintWithoutLyrics() {
        val hooks = HookRecorder()
        val grid = off.copy(notifGrid = off.notifGrid.copy(enabled = true))
        hooks.applyConfig(grid)
        assertEquals(listOf("+shared"), hooks.events)
        hooks.applyConfig(grid.copy(lyric = grid.lyric.copy(enabled = true)))
        hooks.applyConfig(grid)
        hooks.applyConfig(grid)
        assertEquals(listOf("+shared", "+clock", "+lyric", "-clock", "-lyric"), hooks.events)
        hooks.applyConfig(off)
        hooks.applyConfig(off)
        assertEquals(1, hooks.events.count { it == "-shared" })
    }

    @Test fun capsuleClockKeepsVisibilityInterceptionWithoutLyrics() {
        val hooks = HookRecorder()
        val capsule = off.combinedStatus.copy(enabled = true, style = CombinedStyle.CAPSULE)
            .edit(CombinedStyle.CAPSULE) { it.copy(clock = true) }
        val clockOnly = off.copy(combinedStatus = capsule)
        hooks.applyConfig(clockOnly)
        assertEquals(listOf("+shared", "+clock"), hooks.events)
        hooks.applyConfig(clockOnly.copy(lyric = off.lyric.copy(enabled = true)))
        hooks.applyConfig(clockOnly)
        assertEquals(listOf("+shared", "+clock", "+lyric", "-lyric"), hooks.events)
        hooks.applyConfig(off.copy(combinedStatus = capsule.edit(capsule.style) { it.copy(clock = false) }))
        hooks.applyConfig(off.copy(combinedStatus = capsule.copy(style = CombinedStyle.RING)))
        assertEquals("-clock", hooks.events.last())
        hooks.applyConfig(off)
        assertEquals("-shared", hooks.events.last())
    }

    @Test fun statusBarOrderAloneExitsStandbyWithoutInstallingBarTintHooks() {
        val orderOnly = off.copy(statusBarOrder = StatusBarOrderConfig(enabled = true))
        val plan = SystemUiBindings.from(orderOnly)
        assertTrue(plan.statusBarOrder)
        assertTrue(plan.hasAnyActive)
        assertFalse(plan.needsBar)
        assertFalse(plan.statusBarOrderNeedsIsland)
        val hooks = HookRecorder()
        hooks.applyConfig(orderOnly)
        assertTrue(hooks.events.isEmpty())
        assertFalse(SystemUiBindings.from(off).hasAnyActive)
    }

    @Test fun unifiedStatusBarOrderRequestsSharedIslandSignalOnlyWhenNeeded() {
        val sameSideFast = off.copy(
            statusBarOrder = StatusBarOrderConfig(enabled = true)
                .moveAdjacent(StatusBarItem.CLOCK, 1)
        )
        val fastPlan = SystemUiBindings.from(sameSideFast)
        assertFalse(fastPlan.statusBarOrderNeedsIsland)
        assertFalse(fastPlan.needsBar)

        val crossSide = off.copy(
            statusBarOrder = StatusBarOrderConfig(enabled = true)
                .toggleSide(StatusBarItem.WIFI)
        )
        val crossPlan = SystemUiBindings.from(crossSide)
        assertTrue(crossPlan.statusBarOrderNeedsIsland)
        assertTrue(crossPlan.needsBar)

        val splitMobile = off.copy(
            statusBarOrder = StatusBarOrderConfig(enabled = true)
                .moveItemTo(StatusBarItem.NETWORK_TYPE, BarSide.RIGHT, 0)
        )
        assertTrue(SystemUiBindings.from(splitMobile).statusBarOrderNeedsIsland)

        val disabledCross = crossSide.copy(statusBarOrder = crossSide.statusBarOrder.copy(enabled = false))
        assertFalse(SystemUiBindings.from(disabledCross).statusBarOrderNeedsIsland)
        assertFalse(SystemUiBindings.from(disabledCross).needsBar)
    }

    // Record the production groups' actual unhook ownership without a SystemUI process.
    private class HookRecorder {
        private val groups = StatusBarHookGroups()
        val events = mutableListOf<String>()

        private fun install(name: String) {
            events.add("+$name")
            assertTrue(HookBridge.trackUnhook { events.add("-$name") })
        }

        fun applyConfig(config: AppConfig) {
            groups.update(
                SystemUiBindings.from(config),
                tintAndIsland = { install("shared") },
                clockVisibility = { install("clock") },
                lyricOnly = { install("lyric") }
            )
        }
    }

    @Test fun partialSettingsDoNotWakeUnrelatedBindings() {
        val initial = AppConfig()
        val lyric = SystemUiConfigChange(initial, initial.copy(lyric = initial.lyric.copy(lyricOffsetMs = 100)))
        assertTrue(lyric.bar && lyric.lyrics)
        assertFalse(lyric.notificationGrid || lyric.order || lyric.sources || lyric.rebind)
        val disabled = initial.copy(lyric = initial.lyric.copy(enabled = false))
        val stopped = SystemUiConfigChange(initial, disabled)
        assertTrue(stopped.rebind && stopped.sources && stopped.bar)
        val hidden = SystemUiConfigChange(initial, initial.copy(statusIconGrid =
            initial.statusIconGrid.copy(enabled = !initial.statusIconGrid.enabled)))
        assertFalse(hidden.outputs || hidden.sources || hidden.lyrics)
    }

    @Test fun shadeAndStyleRemainInputsToOrderingButAppearanceOnlyIsLocal() {
        val base = AppConfig()
        val combined = base.combinedStatus.copy(enabled = true)
        val initial = base.copy(combinedStatus = combined)
        val shade = combined.edit(combined.style) { it.copy(inShade = !it.inShade) }
        assertTrue(SystemUiConfigChange(initial, initial.copy(combinedStatus = shade)).order)
        val appearance = combined.edit(combined.style) { it.copy(showNetworkLabel = !it.showNetworkLabel) }
        val delta = SystemUiConfigChange(initial, initial.copy(combinedStatus = appearance))
        assertTrue(delta.combined)
        assertFalse(delta.order || delta.notificationGrid || delta.sources || delta.bar)
    }

    @Test fun hookGroupsRetryFailedGroupsWithoutClearingInstalledOnes() {
        val groups = StatusBarHookGroups()
        val plan = SystemUiBindings.from(off.copy(lyric = off.lyric.copy(enabled = true)))
        val events = mutableListOf<String>()
        var allowClock = false
        var throwLyric = true
        fun runOnce() = groups.update(
            plan,
            tintAndIsland = {
                events.add("+shared")
                HookBridge.trackUnhook { events.add("-shared") }
            },
            clockVisibility = {
                events.add("?clock")
                if (allowClock) {
                    events.add("+clock")
                    HookBridge.trackUnhook { events.add("-clock") }
                }
            },
            lyricOnly = {
                events.add("+lyric-partial")
                HookBridge.trackUnhook { events.add("-lyric-partial") }
                if (throwLyric) error("boom")
            }
        )
        assertTrue(runOnce())
        assertTrue(groups.needsRetry(plan))
        assertEquals(listOf("+shared", "?clock", "+lyric-partial", "-lyric-partial"), events)

        events.clear()
        assertFalse(runOnce())
        assertEquals(listOf("?clock", "+lyric-partial", "-lyric-partial"), events)

        events.clear()
        allowClock = true
        throwLyric = false
        assertTrue(runOnce())
        assertFalse(groups.needsRetry(plan))
        assertEquals(listOf("?clock", "+clock", "+lyric-partial"), events)

        events.clear()
        assertFalse(runOnce())
        assertTrue(events.isEmpty())
    }

    @Test fun clockSecondsAloneExitsStandbyWithoutInstallingBarHooks() {
        val enabled = off.copy(showClockSeconds = true)
        val plan = SystemUiBindings.from(enabled)
        assertTrue(plan.clockSeconds)
        assertTrue(plan.hasAnyActive)
        assertFalse(plan.needsBar)
        assertFalse(plan.needsClockVisibility)
        assertFalse(plan.lyrics)

        val delta = SystemUiConfigChange(off, enabled)
        assertTrue(delta.clockSeconds && delta.outputs)
        assertFalse(delta.bar || delta.order || delta.combined || delta.notificationGrid || delta.statusGrid || delta.sources || delta.lyrics || delta.rebind)
    }
}
