package com.hyperlyric.status.common.systemui.coordinator

import com.hyperlyric.status.lyric.engine.LyricRequestEpoch
import com.hyperlyric.status.lyric.model.LyricConfig
import com.hyperlyric.status.lyric.model.LyricLine
import com.hyperlyric.status.lyric.model.TimedLyricTrack
import com.hyperlyric.status.lyric.model.TrackMetadata
import com.hyperlyric.status.lyric.model.WordTiming
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SystemUiLyricCoordinatorTest {
    private val coordinator = SystemUiLyricCoordinator

    @Before
    fun prepareCoordinator() {
        coordinator.resetForTest()
        coordinator.config = LyricConfig(lyricOffsetMs = 1000)
    }

    @After
    fun restoreCoordinator() {
        coordinator.resetForTest()
    }

    // Intercept the automatic request *before* the Android Context / IPC boundary. A missing
    // appContext would otherwise make a spurious request in a paused session look like a pass.
    private fun recordAutomaticRequests(): List<TrackMetadata> {
        val requests = mutableListOf<TrackMetadata>()
        val record: (TrackMetadata) -> Unit = { requests.add(it) }
        set("requestAutomaticLookup", record)
        return requests
    }

    @Test
    fun pausedMetadataDoesNotStartAutomaticLookup() {
        val requests = recordAutomaticRequests()
        val song = TrackMetadata("player", "First", "Artist")
        invoke("handleTrackChanged", song)
        invoke("handlePlaybackStateChanged", false)
        invoke("ensurePlayingLookup") // delayed session check while still paused
        assertTrue(requests.isEmpty())
        assertEquals(song.stableKey, field("activeTrackKey").get(coordinator))
    }

    @Test
    fun resumeLooksUpOnlyLatestPausedSongOnceWithoutAnotherMetadataCallback() {
        val requests = recordAutomaticRequests()
        val first = TrackMetadata("player", "First", "Artist")
        val next = first.copy(title = "Next")
        invoke("handleTrackChanged", first)
        invoke("handleTrackChanged", next)
        assertTrue(requests.isEmpty())
        invoke("handlePlaybackStateChanged", true)
        assertEquals(listOf(next), requests)
        set("inFlightTrackKey", next.stableKey)
        invoke("handlePlaybackStateChanged", true) // seek or new anchor
        invoke("ensurePlayingLookup")
        assertEquals(listOf(next), requests)
    }

    @Test
    fun switchingPlayersDiscardsDeferredSongBeforePlaybackCallback() {
        val requests = recordAutomaticRequests()
        invoke("handleTrackChanged", TrackMetadata("old", "Old", "Artist"))
        invoke("handleSessionSwitched", "new")
        invoke("handlePlaybackStateChanged", true)
        assertTrue(requests.isEmpty())
        val next = TrackMetadata("new", "Next", "Artist")
        invoke("handleTrackChanged", next)
        assertEquals(listOf(next), requests)
    }

    @Test
    fun staticSleepNeverMissesTheNextPollAndWakesOnceBeforeLineBoundary() {
        assertEquals(350L, SystemUiLyricCoordinator.nextTickDelayMs(5_000L, 1f, 350L))
        assertEquals(800L, SystemUiLyricCoordinator.nextTickDelayMs(5_000L, 1f, 800L))
        assertEquals(117L, SystemUiLyricCoordinator.nextTickDelayMs(5_000L, 1f, 117L))
        assertEquals(267L, SystemUiLyricCoordinator.nextTickDelayMs(600L, 2f, 800L))
        assertEquals(33L, SystemUiLyricCoordinator.nextTickDelayMs(66L, 2f, 800L))
        assertEquals(17L, SystemUiLyricCoordinator.nextTickDelayMs(25L, 1.5f, 800L))
        assertEquals(350L, SystemUiLyricCoordinator.nextTickDelayMs(10L, 0f, 350L))
    }

    @Test
    fun liveTextKeepsLoadedTimelineAndManualOffset() {
        val track = timedTrack("online")
        set("activeTimedTrack", track)
        set("activeTrackKey", track.trackKey)
        set("currentTimedLineIndex", 0)
        val request = epochs().begin()

        invoke("onLiveFallbackLyric", "player", "First line", true)
        invoke("onLiveFallbackLyric", "proxy", "Second line", true)
        invoke("onLiveFallbackLyric", "player", "First line", false)

        assertSame(track, field("activeTimedTrack").get(coordinator))
        assertEquals(0, field("currentTimedLineIndex").get(coordinator))
        assertEquals(1000, (field("config").get(coordinator) as LyricConfig).lyricOffsetMs)
        assertTrue(epochs().isCurrent(request))
    }

    @Test
    fun embeddedLyricsDisplayWhileAutomaticLookupChecksForPreferredTimings() {
        val embedded = timedTrack("媒体元数据 LRC")
        set("activeTrackKey", embedded.trackKey)
        set("inFlightTrackKey", embedded.trackKey)
        val request = epochs().begin()

        invoke("applyEmbeddedTimedTrack", embedded.trackKey, embedded)

        assertTrue(epochs().isCurrent(request))
        assertEquals(embedded.trackKey, read("inFlightTrackKey"))
        assertSame(embedded, field("activeTimedTrack").get(coordinator))
    }

    @Test
    fun explicitRematchSurvivesArrivingEmbeddedLyricsAndReplacesThem() {
        val trackKey = "pkg.music|title|artist|200"
        val embedded = timedTrack("媒体元数据 LRC", trackKey)
        val rematched = timedTrack("酷狗逐字双语 (KRC)", trackKey)
        set("activeTrackKey", trackKey)
        set("inFlightTrackKey", trackKey)
        val rematchEpoch = epochs().begin()

        invoke("applyEmbeddedTimedTrack", trackKey, embedded)

        assertTrue(epochs().isCurrent(rematchEpoch))
        assertEquals(trackKey, read("inFlightTrackKey"))
        assertSame(embedded, field("activeTimedTrack").get(coordinator))

        invoke("handleLyricLookupSuccess", rematchEpoch, trackKey, true, rematched)

        assertEquals(rematched.copy(userRematched = true), field("activeTimedTrack").get(coordinator))
        assertEquals("", read("inFlightTrackKey"))
    }

    @Test
    fun automaticAndManualLookupSelectSameOnlineLrcOverEarlyEmbeddedLyrics() {
        val online = timedTrack("网易云官方词库")
        val embedded = online.copy(source = "媒体元数据 LRC", lines = online.lines.map {
            it.copy(timeMs = it.timeMs - 2000L)
        })
        set("activeTrackKey", online.trackKey)
        fun select(manual: Boolean): TimedLyricTrack {
            set("activeTimedTrack", embedded)
            invoke("handleLyricLookupSuccess", epochs().begin(), online.trackKey, manual, online)
            return field("activeTimedTrack").get(coordinator) as TimedLyricTrack
        }
        val manual = select(true)
        val automatic = select(false)
        assertEquals(10_000L, manual.lines.first().timeMs)
        assertEquals(manual.lines.first().timeMs, automatic.lines.first().timeMs)
        assertSame(online, automatic)
    }

    @Test
    fun staleLookupCompletionCannotReplaceCurrentRematchedTrack() {
        val trackKey = "pkg.music|title|artist|200"
        val stale = timedTrack("stale", trackKey)
        val rematched = timedTrack("rematched", trackKey)
        set("activeTrackKey", trackKey)
        set("inFlightTrackKey", trackKey)
        val oldEpoch = epochs().begin()
        val rematchEpoch = epochs().begin()

        invoke("handleLyricLookupSuccess", rematchEpoch, trackKey, true, rematched)
        invoke("handleLyricLookupSuccess", oldEpoch, trackKey, false, stale)

        assertEquals(rematched.copy(userRematched = true), field("activeTimedTrack").get(coordinator))
    }

    @Test
    fun trackDurationResolutionPreservesTrackUntilExactDurationMatchesAndHandlesZeroDuration() {
        val initial = TrackMetadata("PKG.Music", "Song", "Artist", durationMs = 0L)
        val loaded = timedTrack("online", initial.stableKey)
        invoke("handleTrackChanged", initial)
        set("activeTimedTrack", loaded)
        set("activeSourceLabel", loaded.source)

        val resolved = TrackMetadata("PKG.Music", "Song", "Artist", durationMs = 210_000L)
        invoke("handleTrackChanged", resolved)

        assertEquals(resolved.stableKey, field("activeTrackKey").get(coordinator))
        assertSame(loaded, field("activeTimedTrack").get(coordinator))
        assertEquals(loaded.source, field("activeSourceLabel").get(coordinator))

        // The same player can momentarily omit a known duration on an artwork update.
        invoke("handleTrackChanged", initial)
        assertSame(loaded, field("activeTimedTrack").get(coordinator))
        assertEquals(resolved.stableKey, field("activeTrackKey").get(coordinator))

        invoke("handleTrackChanged", initial.copy(title = "another song"))
        assertNull(field("activeTimedTrack").get(coordinator))
        assertEquals("暂无歌词", field("activeSourceLabel").get(coordinator))
    }

    @Test
    fun anotherTracksEmbeddedLyricsCannotInvalidateTheCurrentLookup() {
        val current = timedTrack("online")
        set("activeTrackKey", current.trackKey)
        set("activeTimedTrack", current)
        val request = epochs().begin()

        invoke("applyEmbeddedTimedTrack", "other-track", timedTrack("媒体元数据 LRC"))

        assertTrue(epochs().isCurrent(request))
        assertSame(current, field("activeTimedTrack").get(coordinator))
    }

    private fun vocalTrack() = timedTrack("KRC").copy(
        lines = listOf("First line", "Second line", "Third line", "Last line").mapIndexed { i, text ->
            val start = 10_000L + i * 5000L
            LyricLine(start, start + 5000L, text, words = listOf(
                WordTiming(start, 500L, text.take(5)), WordTiming(start + 2000L, 500L, text.drop(5))
            ))
        }
    )

    private fun lineOnly(track: TimedLyricTrack) = track.copy(
        source = "媒体元数据 LRC", lines = track.lines.map { it.copy(words = emptyList()) }
    )

    @Test
    fun automaticWordTimingsCanUpgradeMatchingEmbeddedLinesInEitherOrder() {
        val words = vocalTrack()
        val embedded = lineOnly(words)
        set("activeTrackKey", words.trackKey)
        set("inFlightTrackKey", words.trackKey)
        val request = epochs().begin()
        invoke("applyEmbeddedTimedTrack", words.trackKey, embedded)
        invoke("handleLyricLookupSuccess", request, words.trackKey, false, words)
        val selected = field("activeTimedTrack").get(coordinator) as TimedLyricTrack
        assertEquals(5f, selected.computeLineProgress(0, 11_000L).charProgress, 0.01f)
        invoke("applyEmbeddedTimedTrack", words.trackKey, embedded)
        assertSame(words, field("activeTimedTrack").get(coordinator))
    }

    @Test
    fun lateEmbeddedLinesCannotUndoSuccessfulRematch() {
        val track = timedTrack("rematch")
        val embedded = track.copy(source = "媒体元数据 LRC", lines = track.lines.map {
            it.copy(timeMs = it.timeMs + 2000L)
        })
        set("activeTrackKey", track.trackKey)
        set("inFlightTrackKey", track.trackKey)
        val request = epochs().begin()
        invoke("handleLyricLookupSuccess", request, track.trackKey, true, track)
        invoke("applyEmbeddedTimedTrack", track.trackKey, embedded)
        val selected = field("activeTimedTrack").get(coordinator) as TimedLyricTrack
        assertEquals(0, selected.findLineIndexAt(11_000L))
    }

    @Test
    fun lateEmbeddedLyricsCannotMoveAutomaticWordTimingEarlier() {
        val online = vocalTrack()
        val embedded = lineOnly(online).copy(lines = online.lines.map {
            it.copy(timeMs = it.timeMs - 2500L, words = emptyList())
        })
        set("activeTrackKey", online.trackKey)
        invoke("handleLyricLookupSuccess", epochs().begin(), online.trackKey, false, online)
        invoke("applyEmbeddedTimedTrack", online.trackKey, embedded)
        val active = field("activeTimedTrack").get(coordinator) as TimedLyricTrack
        assertEquals(-1, active.findLineIndexAt(9_000L))
        assertSame(online, active)
    }

    @Test
    fun wrongRecordingKeyCannotReplaceCurrentEmbeddedLyrics() {
        val embedded = timedTrack("媒体元数据 LRC")
        set("activeTrackKey", embedded.trackKey)
        set("activeTimedTrack", embedded)
        val mismatch = vocalTrack().copy(trackKey = "other-recording")
        invoke("handleLyricLookupSuccess", epochs().begin(), embedded.trackKey, false, mismatch)
        assertSame(embedded, field("activeTimedTrack").get(coordinator))
    }

    @Test
    fun embeddedLyricsDoNotSuppressOrCancelOnlineRetry() {
        val meta = TrackMetadata("player", "Title", "Artist")
        val embedded = timedTrack("媒体元数据 LRC", meta.stableKey)
        set("activeTrackKey", meta.stableKey)
        set("activeTimedTrack", embedded)
        val epoch = epochs().begin()
        invoke("handleLyricLookupFailure", meta, epoch, meta.stableKey, false, 0)
        val retry = read("pendingRetryRunnable")
        assertTrue(retry is Runnable)
        invoke("applyEmbeddedTimedTrack", meta.stableKey, embedded)
        assertSame(retry, read("pendingRetryRunnable"))
        invoke("handleTrackChanged", meta.copy(title = "Next"))
        assertNull(read("pendingRetryRunnable"))
    }

    @Test
    fun returningToASongDoesNotRestoreThePreviousRematch() {
        val first = TrackMetadata("player", "First", "Artist")
        val track = timedTrack("online", first.stableKey)
        set("activeTrackKey", first.stableKey)
        invoke("handleLyricLookupSuccess", epochs().begin(), first.stableKey, true, track)
        assertEquals(track.copy(userRematched = true), field("activeTimedTrack").get(coordinator))
        val next = TrackMetadata("player", "Next", "Artist")
        invoke("handleTrackChanged", next)
        val nextEmbedded = timedTrack("媒体元数据 LRC", next.stableKey)
        invoke("applyEmbeddedTimedTrack", next.stableKey, nextEmbedded)
        assertSame(nextEmbedded, field("activeTimedTrack").get(coordinator))
        invoke("handleTrackChanged", first)
        assertNull(field("activeTimedTrack").get(coordinator))
    }

    private fun epochs(): LyricRequestEpoch = coordinator.lookup.epoch

    private fun field(name: String): java.lang.reflect.Field = when (name) {
        "inFlightTrackKey", "exhaustedTrackKey", "pendingRetryRunnable", "requestAutomaticLookup" ->
            coordinator.lookup.javaClass.getDeclaredField(name).apply { isAccessible = true }
        else -> coordinator.javaClass.getDeclaredField(name).apply { isAccessible = true }
    }

    private fun read(name: String): Any? = when (name) {
        "inFlightTrackKey", "exhaustedTrackKey", "pendingRetryRunnable", "requestAutomaticLookup" ->
            field(name).get(coordinator.lookup)
        else -> field(name).get(coordinator)
    }

    @Suppress("UNCHECKED_CAST")
    private fun set(name: String, value: Any?) {
        when (name) {
            "inFlightTrackKey" -> coordinator.lookup.inFlightTrackKey = value as String
            "exhaustedTrackKey" -> coordinator.lookup.exhaustedTrackKey = value as String
            "pendingRetryRunnable" -> coordinator.lookup.pendingRetryRunnable = value as Runnable?
            "requestAutomaticLookup" -> coordinator.lookup.requestAutomaticLookup = value as (TrackMetadata) -> Unit
            else -> field(name).set(coordinator, value)
        }
    }

    private fun invoke(name: String, vararg args: Any) {
        when (name) {
            "handleTrackChanged" -> coordinator.handleTrackChanged(args[0] as TrackMetadata)
            "handlePlaybackStateChanged" -> coordinator.handlePlaybackStateChanged(args[0] as Boolean)
            "ensurePlayingLookup" -> coordinator.ensurePlayingLookup()
            "handleSessionSwitched" -> coordinator.handleSessionSwitched(args[0] as String)
            "onLiveFallbackLyric" -> coordinator.onLiveFallbackLyric(args[0] as String, args[1] as String, args[2] as Boolean)
            "applyEmbeddedTimedTrack" -> coordinator.applyEmbeddedTimedTrack(args[0] as String, args[1] as TimedLyricTrack)
            "handleLyricLookupSuccess" -> coordinator.lookup.handleSuccess(
                args[0] as Long, args[1] as String, args[2] as Boolean, args[3] as TimedLyricTrack
            )
            "handleLyricLookupFailure" -> coordinator.lookup.handleFailure(
                args[0] as TrackMetadata, args[1] as Long, args[2] as String, args[3] as Boolean, args[4] as Int
            )
            else -> error("Unexpected coordinator method: $name")
        }
    }

    private fun timedTrack(source: String, trackKey: String = "track") = TimedLyricTrack(
        trackKey = trackKey,
        title = "Title",
        artist = "Artist",
        source = source,
        lines = listOf(
            LyricLine(10_000L, 15_000L, "First line"),
            LyricLine(15_000L, 20_000L, "Second line")
        )
    )
}
