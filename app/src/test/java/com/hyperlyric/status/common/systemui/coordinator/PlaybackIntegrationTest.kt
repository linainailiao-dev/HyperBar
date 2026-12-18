package com.hyperlyric.status.common.systemui.coordinator

import android.content.ContextWrapper
import com.hyperlyric.status.combinedstatus.hook.CombinedStatusHook
import com.hyperlyric.status.combinedstatus.model.CombinedStatusConfig
import com.hyperlyric.status.combinedstatus.model.CombinedStyle
import com.hyperlyric.status.common.hook.HookBridge
import com.hyperlyric.status.notifgrid.hook.HyperOsNotifGridHook
import com.hyperlyric.status.statusbarorder.hook.HyperOsStatusBarOrderHook
import java.lang.reflect.Proxy
import com.hyperlyric.status.notifgrid.model.NotifGridConfig
import com.hyperlyric.status.statusbarorder.model.StatusBarItem
import com.hyperlyric.status.statusbarorder.model.StatusBarOrderConfig
import com.hyperlyric.status.common.config.AppConfig
import com.hyperlyric.status.lyric.hook.HyperOsStatusBarHook
import com.hyperlyric.status.lyric.media.SystemMediaTracker
import com.hyperlyric.status.lyric.model.LyricConfig
import com.hyperlyric.status.lyric.model.TimedLyricTrack
import com.hyperlyric.status.lyric.model.TrackMetadata
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Drive the actual configuration entry point, media listener and display intent without a ROM. */
class PlaybackIntegrationTest {
    private val runtime = SystemUiLyricCoordinator
    // State is cleanly reset via runtime.resetForTest() between tests.
    private val loader = javaClass.classLoader!!
    private val bar = HyperOsStatusBarHook(loader) {}
    private val base = LyricConfig(enableOnlineLookup = false)
    private val initial = TrackMetadata("player", "Song", "")
    private val complete = initial.copy(artist = "Artist", album = "Album", durationMs = 180000L)
    private lateinit var tracker: SystemMediaTracker
    private val lrc = "[00:01.00]one\n[00:02.00]two\n[00:03.00]three"

    private fun field(owner: Any, name: String) = owner.javaClass.getDeclaredField(name).apply { isAccessible = true }
    private fun value(name: String): Any? = when (name) {
        "combinedHook" -> runtime.modules.combinedHook
        "statusBarOrderHook" -> runtime.modules.statusBarOrderHook
        "statusBarHook" -> runtime.modules.statusBarHook
        "notifGridHook" -> runtime.modules.notifGridHook
        "appliedConfig" -> runtime.modules.appliedConfig
        else -> field(runtime, name).get(runtime)
    }
    private fun call(name: String, vararg args: Any?) {
        when (name) {
            "applyNewConfig" -> runtime.applyNewConfig(args[0] as AppConfig)
            "handleSessionSwitched" -> runtime.handleSessionSwitched(args[0] as String)
            "handlePlaybackStateChanged" -> runtime.handlePlaybackStateChanged(args[0] as Boolean)
            "onLiveFallbackLyric" -> runtime.onLiveFallbackLyric(args[0] as String, args[1] as String, args[2] as Boolean)
            "applyExternalLyric" -> runtime.applyExternalLyric(args[0] as String, args[1] as String, args[2] as Long)
            else -> error("Unexpected method: $name")
        }
    }
    private fun configure(lyric: LyricConfig) { runtime.applyNewConfig(AppConfig(lyric = lyric)) }
    private fun playing(enabled: Boolean) {
        field(tracker, "isPlaying").set(tracker, enabled)
        call("handlePlaybackStateChanged", enabled)
    }
    private fun wantsVisible() = field(bar, "lyricWantsVisible").getBoolean(bar)
    private fun track() = value("activeTimedTrack") as TimedLyricTrack?

    @Before fun start() {
        runtime.resetForTest()
        runtime.appContext = ContextWrapper(null)
        runtime.hostClassLoader = loader
        runtime.modules.statusBarHook = bar
        configure(base)
        tracker = requireNotNull(runtime.mediaTracker)
        field(tracker, "activePackageName").set(tracker, "player")
        runtime.handleSessionSwitched("player")
        playing(true)
    }

    @After fun restore() {
        runtime.resetForTest()
    }

    private fun receive(metadata: TrackMetadata, raw: String = lrc, itemId: String = metadata.title) {
        val handle = tracker.javaClass.declaredMethods.single { it.name == "handleMetadata" }.apply { isAccessible = true }
        val constructor = handle.parameterTypes.single().declaredConstructors.single().apply { isAccessible = true }
        handle.invoke(tracker, constructor.newInstance(metadata, itemId, raw, "", "", "", null))
    }

    @Test fun allCombinationsOfLateFieldsRetainEmbeddedLinesUnderTheCurrentKey() {
        for (mask in 0..7) {
            val song = complete.copy(title = "Song $mask")
            receive(song.copy(artist = if (mask and 1 == 0) "" else song.artist,
                album = if (mask and 2 == 0) "" else song.album,
                durationMs = if (mask and 4 == 0) 0L else song.durationMs))
            val lines = requireNotNull(track()).lines
            assertEquals(3, lines.size)
            repeat(2) {
                receive(song)
                assertSame(lines, track()?.lines)
                assertEquals(song.stableKey, track()?.trackKey)
            }
        }
    }

    @Test fun titleOnlyChangesOnTheSamePlayingMediaItemStillProvideCarLyrics() {
        receive(complete, "")
        receive(complete.copy(title = "a line"), "", itemId = complete.title)
        assertEquals(complete.stableKey, value("activeTrackKey"))
        assertEquals("a line", value("displayedMain"))
        assertEquals(LiveSource.CAR, (value("liveFallback") as LiveLyric).source)
    }

    @Test fun correctedLyricsReplaceTheOriginalAndDifferentSongClearsThem() {
        receive(initial)
        receive(complete, lrc.replace("two", "fixed"))
        assertEquals("fixed", track()?.lines?.get(1)?.main)
        receive(complete.copy(artist = "Someone else"), "")
        assertNull(track())
    }

    @Test fun lateMetadataDoesNotDiscardAnExplicitSelection() {
        receive(initial)
        val selected = requireNotNull(track()).copy(source = "manual", userRematched = true)
        field(runtime, "activeTimedTrack").set(runtime, selected)
        receive(complete)
        assertEquals("manual", track()?.source)
        assertEquals(complete.stableKey, track()?.trackKey)
        assertSame(selected.lines, track()?.lines)
    }

    @Test fun disablingNotificationAndCarSurvivesDelayedHideResumeAndLateCallbacks() {
        receive(complete, "")
        for (notification in listOf(true, false)) {
            configure(base)
            call("onLiveFallbackLyric", "player", "old", notification)
            assertTrue(wantsVisible())
            configure(base.copy(enableNotificationLyric = !notification, enableCarLyric = notification))
            assertFalse(wantsVisible())
            assertNull(value("liveFallback"))
            call("onLiveFallbackLyric", "player", "late", notification)
            playing(false)
            (value("pauseHideRunnable") as Runnable).run()
            playing(true)
            assertFalse(wantsVisible())
            assertEquals("", value("displayedMain"))
            assertNull(value("liveFallback"))
            call("onLiveFallbackLyric", "player", "other", !notification)
            assertTrue(wantsVisible())
            assertEquals("other", value("displayedMain"))
        }
    }

    @Test fun removingBothLiveSourcesNeverClearsATimedTrackOrLeaksTheOverlay() {
        receive(complete)
        val active = requireNotNull(track())
        call("onLiveFallbackLyric", "player", "fallback", true)
        call("applyExternalLyric", "overlay", "", 2000L)
        configure(base.copy(enableNotificationLyric = false, enableExternalProtocol = false))
        assertNull(value("external"))
        assertNull(value("liveFallback"))
        assertSame(active, track())
        assertEquals(active.source, value("activeSourceLabel"))
    }

    @Test fun repeatedAndOrderOnlyPreviewsDoNotReconfigureTheBarOrGrid() {
        var barChanges = 0
        var gridChanges = 0
        runtime.modules.statusBarHook = HyperOsStatusBarHook(loader) { barChanges++ }
        runtime.modules.notifGridHook = HyperOsNotifGridHook(loader) { gridChanges++ }
        val first = AppConfig(lyric = base, notifGrid = NotifGridConfig(enabled = true),
            statusBarOrder = StatusBarOrderConfig(enabled = true).toggleSide(StatusBarItem.WIFI))
        runtime.modules.appliedConfig = null
        call("applyNewConfig", first)
        assertTrue(gridChanges > 0 && barChanges > 0)
        gridChanges = 0
        barChanges = 0
        repeat(24) { call("applyNewConfig", first.copy()) }
        val second = first.copy(statusBarOrder = first.statusBarOrder.toggleSide(StatusBarItem.NETWORK_SPEED))
        repeat(24) { call("applyNewConfig", if (it % 2 == 0) second else first) }
        assertEquals(0, gridChanges)
        assertEquals(0, barChanges)
        call("applyNewConfig", first.copy(lyric = base.copy(lyricOffsetMs = 150)))
        assertTrue(barChanges > 0)
        assertEquals(0, gridChanges)
    }

    @Suppress("unused", "UNUSED_PARAMETER")
    private class FakeOrderCore {
        fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {}
    }

    private inline fun withHookBackend(
        crossinline handler: (java.lang.reflect.Method?) -> Boolean,
        block: () -> Unit
    ) {
        val f = HookBridge.javaClass.getDeclaredField("backend").apply { isAccessible = true }
        val prev = f.get(HookBridge)
        val proxy = Proxy.newProxyInstance(loader, arrayOf(HookBridge.HookBackend::class.java)) { _, m, args ->
            when {
                m.name.startsWith("hook") -> {
                    val ok = handler(args?.firstOrNull() as? java.lang.reflect.Method)
                    if (ok) HookBridge.trackUnhook {}
                    ok
                }
                m.name == "getFrameworkInfo" -> "test"
                else -> null
            }
        }
        try {
            f.set(HookBridge, proxy)
            block()
        } finally {
            f.set(HookBridge, prev)
        }
    }

    @Test fun appearanceUpdateAndOrderFailureNeverReenableTakeoverAndUnrelatedEditRetries() {
        var allowOrder = false
        var throwOrder = false
        withHookBackend({ method ->
            if (method?.declaringClass == FakeOrderCore::class.java) {
                if (throwOrder) throw IllegalStateException("rom error")
                allowOrder
            } else false
        }) {
            val combined = CombinedStatusConfig(enabled = true, style = CombinedStyle.IOS26)
            val orderCfg = StatusBarOrderConfig(enabled = true).toggleSide(StatusBarItem.WIFI)
            val initialCfg = AppConfig(lyric = base, combinedStatus = combined, statusBarOrder = orderCfg)
            runtime.modules.appliedConfig = null
            call("applyNewConfig", initialCfg)

            val combinedHook = value("combinedHook") as CombinedStatusHook
            val orderHook = value("statusBarOrderHook") as HyperOsStatusBarOrderHook
            assertTrue(orderHook.needsInstallRetry)
            assertFalse(combinedHook.ios26SplitEnabled)
            assertFalse(combinedHook.suppressIslandAvoidance)

            // Appearance-only edit while order cannot install must keep takeover flags off.
            val appearance = combined.edit(combined.style) { it.copy(showNetworkLabel = !it.showNetworkLabel) }
            call("applyNewConfig", initialCfg.copy(combinedStatus = appearance))
            assertFalse(combinedHook.ios26SplitEnabled)
            assertFalse(combinedHook.suppressIslandAvoidance)

            // Unrelated lyric edit retries pending order install once the ROM class is available.
            field(orderHook, "iconContainerCls").set(orderHook, FakeOrderCore::class.java)
            allowOrder = true
            val afterLyric = initialCfg.copy(
                combinedStatus = appearance,
                lyric = base.copy(lyricOffsetMs = 200)
            )
            call("applyNewConfig", afterLyric)
            assertFalse(orderHook.needsInstallRetry)
            assertTrue(orderHook.isUnifiedInstalled)
            assertTrue(combinedHook.ios26SplitEnabled)
            assertTrue(combinedHook.suppressIslandAvoidance)

            // Exception during a subsequent order install clears takeover flags even if previously armed.
            field(orderHook, "unifiedInstalled").setBoolean(orderHook, false)
            throwOrder = true
            val changedOrder = afterLyric.copy(
                statusBarOrder = orderCfg.toggleSide(StatusBarItem.NETWORK_SPEED)
            )
            call("applyNewConfig", changedOrder)
            assertFalse(combinedHook.ios26SplitEnabled)
            assertFalse(combinedHook.suppressIslandAvoidance)
        }
    }

    @Test fun embeddedLrcDoesNotOverwriteUserRematchedTrackEvenWhenOnlineDisabled() {
        receive(initial)
        val chosen = requireNotNull(track()).copy(source = "manual", userRematched = true)
        field(runtime, "activeTimedTrack").set(runtime, chosen)
        receive(initial, lrc.replace("two", "embedded-new"))
        assertSame(chosen, track())
        assertEquals("manual", track()?.source)
    }
}
