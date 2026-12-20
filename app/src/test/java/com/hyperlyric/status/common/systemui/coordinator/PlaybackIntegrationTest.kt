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
import com.hyperlyric.status.lyric.engine.LrcParser
import com.hyperlyric.status.lyric.hook.HyperOsStatusBarHook
import com.hyperlyric.status.lyric.media.SystemMediaTracker
import com.hyperlyric.status.lyric.model.AnimationMode
import com.hyperlyric.status.lyric.model.LyricConfig
import com.hyperlyric.status.lyric.model.TimedLyricTrack
import com.hyperlyric.status.lyric.model.TrackMetadata
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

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
        "liveFallback" -> runtime.liveFallback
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
    private fun notifyLine(key: String, text: String) =
        runtime.onLiveFallbackLyric("player", text, fromNotification = true, notificationKey = key)

    private fun expireExternal() {
        runtime.external = requireNotNull(runtime.external).copy(receivedAt = -ExternalLyric.TIMEOUT_MS)
        (value("expireExternal") as Runnable).run()
    }

    @Before fun start() {
        runtime.resetForTest()
        // Most tests drive the media path synchronously. Dedicated tests below use the real worker
        // or hold the main-thread delivery to exercise races deterministically.
        runtime.embeddedLyrics = EmbeddedLyricLoader(postToMain = { it.run() }, executorOverride = Executor { it.run() })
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

    @Test fun sameTitleNewMediaIdKeepsRecordingKeyForSubsequentCarLines() {
        receive(complete, "", itemId = "a")
        receive(complete, "", itemId = "b")
        receive(complete.copy(title = "new lyric"), "", itemId = "b")
        assertEquals(complete, tracker.getCurrentTrack())
        assertEquals(complete.stableKey, runtime.activeTrackKey)
        assertEquals("new lyric", runtime.displayedMain)
    }

    @Test fun correctedLyricsReplaceTheOriginalAndDifferentSongClearsThem() {
        receive(initial)
        receive(complete, lrc.replace("two", "fixed"))
        assertEquals("fixed", track()?.lines?.get(1)?.main)
        receive(complete.copy(artist = "Someone else"), "")
        assertNull(track())
    }

    @Test fun parserRunsOffTheCallbackThreadAndOnlyLatestCorrectionCanReachTheBar() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val main = LinkedBlockingQueue<Runnable>()
        val caller = Thread.currentThread()
        val parserThreads = mutableListOf<Thread>()
        runtime.embeddedLyrics = EmbeddedLyricLoader(postToMain = { main.add(it) }) { song, raw ->
            parserThreads.add(Thread.currentThread())
            entered.countDown()
            release.await(10, TimeUnit.SECONDS)
            LrcParser.parseCombined(song.stableKey, song.title, song.artist, EMBEDDED_LYRIC_SOURCE, raw)
        }
        val longLrc = (1..300).joinToString(System.lineSeparator()) { "[${it / 60}:${it % 60}.00]line $it" }
        try {
            receive(complete, longLrc)
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            repeat(20) { receive(complete, longLrc.replace("line 300", "revision $it")) }
            assertNull(track())
        } finally {
            release.countDown()
        }
        val latest = requireNotNull(main.poll(10, TimeUnit.SECONDS))
        assertEquals(2, parserThreads.size)
        assertTrue(parserThreads.none { it === caller })
        assertNull(track())
        latest.run()
        assertEquals("revision 19", track()?.lines?.last()?.main)
    }

    @Test fun postedEmbeddedResultsAreFencedAcrossCorrectionTrackAndSamePackageSessionChanges() {
        val main = ArrayDeque<Runnable>()
        runtime.embeddedLyrics = EmbeddedLyricLoader({ main.addLast(it) }, Executor { it.run() })
        receive(complete)
        receive(complete, lrc.replace("one", "corrected"))
        main.removeFirst().run()
        assertNull(track())
        main.removeFirst().run()
        assertEquals("corrected", track()?.lines?.first()?.main)

        receive(complete, lrc)
        receive(complete.copy(title = "Other"), "")
        receive(complete, "")
        main.removeFirst().run()
        assertNull(track())

        receive(complete, lrc)
        runtime.handleSessionSwitched(complete.packageName)
        runtime.handleTrackChanged(complete)
        main.removeFirst().run()
        assertNull(track())
    }

    @Test fun lateMetadataRekeysPendingEmbeddedResultWithoutParsingTheSameTextTwice() {
        val main = ArrayDeque<Runnable>()
        runtime.embeddedLyrics = EmbeddedLyricLoader({ main.addLast(it) }, Executor { it.run() })
        receive(initial)
        receive(complete)
        main.single().run()
        assertEquals(complete.stableKey, track()?.trackKey)
        assertEquals(complete.artist, track()?.artist)
        assertEquals(3, track()?.lines?.size)
    }

    @Test fun higherPriorityTrackSkipsAllNewParsingAndRejectsAlreadyPostedResult() {
        val main = ArrayDeque<Runnable>()
        var submitted = 0
        runtime.embeddedLyrics = EmbeddedLyricLoader({ main.addLast(it) }, Executor { submitted++; it.run() })
        receive(complete)
        main.removeFirst().run()
        val online = requireNotNull(track()).copy(source = "online")
        receive(complete, lrc.replace("one", "in flight"))
        runtime.config = base.copy(enableOnlineLookup = true)
        runtime.applyTimedTrack(online)
        main.removeFirst().run()
        assertSame(online, track())
        submitted = 0
        receive(complete, lrc.replace("one", "ignored"))
        assertEquals(0, submitted)
        runtime.config = base
        val selected = online.copy(userRematched = true)
        runtime.applyTimedTrack(selected)
        receive(complete, lrc.replace("one", "also ignored"))
        assertEquals(0, submitted)
        assertSame(selected, track())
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

    @Test fun onlyTheAcceptedNotificationKeyCanWithdrawItsLine() {
        notifyLine("a", "first")
        runtime.clearNotificationLyric("player", "unrelated")
        assertEquals("first", runtime.displayedMain)
        notifyLine("b", "second")
        runtime.clearNotificationLyric("player", "a")
        runtime.clearNotificationLyric("other", "b")
        assertEquals("second", runtime.displayedMain)
        assertTrue(wantsVisible())
        runtime.clearNotificationLyric("player", "b")
        assertNull(runtime.liveFallback)
        assertFalse(wantsVisible())
    }

    @Test fun newerCarLineSurvivesExternalTakeoverAndNotificationRemoval() {
        receive(complete, "")
        runtime.onLiveFallbackLyric("player", "old", false)
        runtime.applyExternalLyric("overlay", "", 2_000L)
        runtime.onLiveFallbackLyric("player", "new", false)
        notifyLine("a", "notification")
        runtime.clearNotificationLyric("player", "a")
        assertEquals("overlay", runtime.displayedMain)
        expireExternal()
        assertEquals("new", runtime.displayedMain)
        assertEquals(LiveSource.CAR.label, runtime.activeSourceLabel)
    }

    @Test fun lateNotificationDoesNotTakeOverPausedSessionAndIsReadyOnResume() {
        notifyLine("a", "playing")
        playing(false)
        notifyLine("a", "late")
        assertEquals("playing", runtime.displayedMain)
        runtime.pauseHideRunnable.run()
        notifyLine("a", "latest")
        assertFalse(wantsVisible())
        playing(true)
        assertEquals("latest", runtime.displayedMain)
        assertTrue(wantsVisible())
    }

    @Test fun independentNotificationsResumeAfterOverlayButNeverCrossSessionBoundaries() {
        tracker.stop()
        assertFalse(runtime.sessionActive)
        notifyLine("a", "independent")
        assertTrue(wantsVisible())
        runtime.applyExternalLyric("overlay", "", 2_000L)
        notifyLine("a", "updated")
        expireExternal()
        assertEquals("updated", runtime.displayedMain)
        runtime.handleSessionSwitched("next")
        playing(true)
        notifyLine("a", "stale")
        assertFalse(wantsVisible())
        assertNull(runtime.liveFallback)
    }

    @Test fun externalLineSurvivesStyleChangesAndTimedTrackRestoresAtCurrentOffset() {
        receive(complete)
        val loaded = requireNotNull(track())
        configure(base.copy(lyricOffsetMs = 1_000))
        runtime.ticker.refresh(shouldTick = true, immediate = true)
        assertEquals("one", runtime.displayedMain)
        runtime.applyExternalLyric("overlay", "translation", 2_000L)
        configure(base.copy(animationMode = AnimationMode.VERTICAL_INFINITE, mainTextSizeSp = 12f, lyricOffsetMs = 2_100))
        runtime.javaClass.getDeclaredMethod("restoreLyricsOnBarAttach", HyperOsStatusBarHook::class.java).apply {
            isAccessible = true
        }.invoke(runtime, bar)
        assertFalse(runtime.ticker.running)
        assertEquals("overlay", runtime.displayedMain)
        assertEquals("translation", runtime.displayedSub)
        assertEquals(EXTERNAL_LABEL, runtime.activeSourceLabel)
        assertEquals(-1, runtime.currentTimedLineIndex)
        assertSame(loaded, track())
        expireExternal()
        assertSame(loaded, track())
        assertTrue(runtime.ticker.running)
        assertEquals(1, runtime.currentTimedLineIndex)
        assertEquals("two", runtime.displayedMain)
        assertEquals(loaded.source, runtime.activeSourceLabel)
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

    @Test fun missingNetworkCallbacksCannotRevokeTheInstalledBatteryLayout() {
        var installs = 0
        withHookBackend({ method ->
            val accepted = method?.declaringClass == FakeOrderCore::class.java
            if (accepted) installs++
            accepted
        }) {
            val cfg = AppConfig(
                lyric = base,
                combinedStatus = CombinedStatusConfig(enabled = true, style = CombinedStyle.IOS26),
                statusBarOrder = StatusBarOrderConfig(enabled = true, networkLabel5ga = "5GA+")
                    .toggleSide(StatusBarItem.WIFI)
            )
            runtime.applyNewConfig(cfg)
            val order = checkNotNull(runtime.modules.statusBarOrderHook)
            val combined = checkNotNull(runtime.modules.combinedHook)
            field(order, "batteryContainerCls").set(order, FakeOrderCore::class.java)
            repeat(5) {
                runtime.applyNewConfig(cfg)
                assertTrue(order.isUnifiedInstalled)
                assertTrue(order.needsInstallRetry)
                assertTrue(combined.ios26SplitEnabled)
                assertTrue(combined.suppressIslandAvoidance)
                assertEquals(1, installs)
            }
            field(order, "iconContainerCls").set(order, FakeOrderCore::class.java)
            runtime.applyNewConfig(cfg)
            assertFalse(order.needsInstallRetry)
            assertEquals(2, installs)
            assertTrue(combined.ios26SplitEnabled && combined.suppressIslandAvoidance)
        }
    }

    @Test fun missingNotificationRefreshCallbackKeepsNativeIconsAndReportsDegradationOnce() {
        var changes = 0
        val grid = HyperOsNotifGridHook(loader) { changes++ }
        grid.updateConfig(NotifGridConfig(enabled = true))
        repeat(20) { grid.retryInstallation() }
        assertFalse(grid.hooked)
        assertFalse(grid.attached)
        assertFalse(grid.isGridActiveAndVisible())
        assertEquals(0, grid.getRenderedWidthPx())
        assertTrue(grid.debugInfo.contains("保留系统图标"))
        assertEquals(1, changes)
        grid.updateConfig(NotifGridConfig(enabled = false))
        assertTrue(grid.debugInfo.contains("已关闭"))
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
