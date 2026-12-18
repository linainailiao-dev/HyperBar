package com.hyperlyric.status.common.systemui.coordinator

import android.content.Context
import android.os.Handler
import com.hyperlyric.status.common.ipc.SystemUiStatus
import com.hyperlyric.status.lyric.model.LyricConfig
import com.hyperlyric.status.lyric.model.LyricLine
import com.hyperlyric.status.lyric.model.TimedLyricTrack
import com.hyperlyric.status.lyric.model.TrackMetadata
import com.hyperlyric.status.lyric.model.WordTiming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

class CoordinatorCollaboratorsTest {

    @Test
    fun companionStatusReporter_boundsWatchWindowAndDeduplicatesNonImmediateStatuses() {
        var now = 10_000L
        val reporter = CompanionStatusReporter(nowMs = { now }, executorOverride = Executor { it.run() })
        assertFalse(reporter.isWatchWindowOpen())

        reporter.openWatchWindow()
        assertTrue(reporter.isWatchWindowOpen())
        now += CompanionStatusReporter.COMPANION_WATCH_MS - 1
        assertTrue(reporter.isWatchWindowOpen())
        now += 1
        assertFalse(reporter.isWatchWindowOpen())

        assertEquals(1L, reporter.advanceConfigGeneration())
        assertEquals(2L, reporter.advanceConfigGeneration())

        val status = SystemUiStatus(connected = true, systemUiPid = 42, activeSource = "待机")
        assertTrue(reporter.shouldDeliver(status, immediate = false))
        reporter.recordDelivered(status)
        assertFalse(reporter.shouldDeliver(status, immediate = false))
        assertTrue(reporter.shouldDeliver(status, immediate = true))
        assertTrue(reporter.shouldDeliver(status.copy(activeSource = "酷狗"), immediate = false))
    }

    @Test
    fun lyricLookupController_backsOffThenExhaustsAndClearsOnDisable() {
        val song = TrackMetadata("com.miui.player", "Song", "Artist")
        var activeTrack: TimedLyricTrack? = null
        var statusReports = 0
        var promoted: TimedLyricTrack? = null
        val host = object : LyricLookupController.Host {
            override val context: Context? = null
            override val handler: Handler? = null
            override val config: LyricConfig = LyricConfig(enabled = true, enableOnlineLookup = true)
            override val activeTrackKey: String = song.stableKey
            override val activeTimedTrack: TimedLyricTrack? get() = activeTrack
            override val playbackActive: Boolean = true
            override val isTestMode: Boolean = false
            override fun applyTimedTrack(track: TimedLyricTrack) { activeTrack = track }
            override fun promotePreviewTrack(track: TimedLyricTrack) {
                activeTrack = track
                promoted = track
            }
            override fun reportStatus() { statusReports++ }
        }
        val controller = LyricLookupController(host)

        val e0 = controller.epoch.begin()
        controller.inFlightTrackKey = song.stableKey
        assertEquals("（匹配中）", controller.statusTag(song.stableKey, null))

        controller.handleFailure(song, e0, song.stableKey, explicitRematch = false, retryAttempt = 0)
        assertEquals(LyricLookupController.FIRST_RETRY_DELAY_MS, controller.lastScheduledRetryDelayMs)
        assertNotNull(controller.pendingRetryRunnable)
        assertEquals("（等待重试）", controller.statusTag(song.stableKey, null))

        controller.handleFailure(song, e0, song.stableKey, explicitRematch = false, retryAttempt = 1)
        assertEquals(LyricLookupController.SECOND_RETRY_DELAY_MS, controller.lastScheduledRetryDelayMs)
        assertNotNull(controller.pendingRetryRunnable)

        controller.handleFailure(song, e0, song.stableKey, explicitRematch = false, retryAttempt = 2)
        assertEquals(song.stableKey, controller.exhaustedTrackKey)
        assertEquals("（匹配失败）", controller.statusTag(song.stableKey, null))
        assertTrue(statusReports >= 3)

        // Disabling online lookup resets in-flight, retry, and exhaustion state.
        controller.onOnlineDisabled()
        assertEquals("", controller.inFlightTrackKey)
        assertEquals("", controller.exhaustedTrackKey)
        assertNull(controller.pendingRetryRunnable)
        assertEquals("", controller.statusTag(song.stableKey, null))

        // Preview-reuse promotes without re-applying the track.
        val preview = TimedLyricTrack(song.stableKey, song.title, song.artist, "online", listOf(LyricLine(0, 1000, "hi")))
        activeTrack = preview
        val e1 = controller.epoch.begin()
        controller.handleSuccess(e1, song.stableKey, explicitRematch = true, track = preview)
        assertEquals(preview.copy(userRematched = true), promoted)
        assertEquals("（手动重匹）", controller.statusTag(song.stableKey, activeTrack))
    }

    @Test
    fun syncDebugFormatter_formatsPlayersModesOffsetsAndNegativeTimestamps() {
        assertEquals("00:00.000", SyncDebugFormatter.formatMs(-50L))
        assertEquals("01:05.007", SyncDebugFormatter.formatMs(65_007L))

        val wordTrack = TimedLyricTrack(
            trackKey = "k",
            title = "t",
            artist = "a",
            source = "酷狗",
            lines = listOf(LyricLine(12_340L, 15_000L, "hello", words = listOf(WordTiming(12_340L, 200L, "he"))))
        )
        val formatted = SyncDebugFormatter.format(
            packageName = "com.netease.cloudmusic",
            isTestMode = false,
            isExternal = false,
            track = wordTrack,
            lineIndex = 0,
            activeSourceLabel = "待机",
            lookupTag = "（手动重匹）",
            positionMs = 12_500L,
            lyricOffsetMs = 250L
        )
        assertEquals("网易云 · 酷狗（手动重匹） · 逐字 · 播放 00:12.500 / 词行 00:12.340 · 手动+250ms", formatted)

        val external = SyncDebugFormatter.format(
            packageName = "com.miui.player",
            isTestMode = false,
            isExternal = true,
            track = null,
            lineIndex = -1,
            activeSourceLabel = EXTERNAL_LABEL,
            lookupTag = "（匹配中）",
            positionMs = 0L,
            lyricOffsetMs = -100L
        )
        assertEquals("小米音乐 · $EXTERNAL_LABEL · 无时间轴 · 播放 00:00.000 / 词行 --:-- · 手动-100ms", external)
    }

    @Test
    fun lyricTicker_stopsWhenNotInteractiveOrNotTicking() {
        val interactive = false
        var ticks = 0
        val ticker = LyricTicker(
            handler = { null },
            isInteractive = { interactive },
            onTick = { ticks++; LyricTicker.STATIC_TICK_MS }
        )
        ticker.refresh(shouldTick = true)
        assertTrue(ticker.running)
        assertFalse(ticker.queued) // null handler in JVM test
        ticker.refresh(shouldTick = false)
        assertFalse(ticker.running)
        assertEquals(0, ticks)
        assertEquals(LyricTicker.STATIC_TICK_MS, LyricTicker.nextTickDelayMs(0L, 1f, LyricTicker.STATIC_TICK_MS))
    }
}
