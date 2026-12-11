package com.hyperlyric.status.xposed

import com.hyperlyric.status.model.LyricConfig
import com.hyperlyric.status.model.LyricLine
import com.hyperlyric.status.model.TimedLyricTrack
import com.hyperlyric.status.model.TrackMetadata
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SystemUiLyricCoordinatorTest {
    private val coordinator = SystemUiLyricCoordinator
    private val savedFields = linkedMapOf<String, Any?>()

    @Before
    fun prepareCoordinator() {
        listOf(
            "activeTimedTrack", "activeTrackKey", "currentTimedLineIndex",
            "inFlightTrackKey", "exhaustedTrackKey", "pendingRetryRunnable",
            "liveFallbackMain", "liveFallbackSub", "liveFallbackSource",
            "liveFallbackPackage", "liveFallbackTimeMs", "config",
            "isTestMode", "externalMain"
        ).forEach { name -> savedFields[name] = field(name).get(coordinator) }
        set("isTestMode", false)
        set("externalMain", "")
        set("config", LyricConfig(lyricOffsetMs = 1000))
        epochs().invalidate()
    }

    @After
    fun restoreCoordinator() {
        savedFields.forEach { (name, value) -> set(name, value) }
        epochs().invalidate()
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
    fun embeddedLyricsInvalidateTheOutstandingLookup() {
        val embedded = timedTrack("媒体元数据 LRC")
        set("activeTrackKey", embedded.trackKey)
        set("inFlightTrackKey", embedded.trackKey)
        val request = epochs().begin()

        invoke("applyEmbeddedTimedTrack", embedded.trackKey, embedded)

        assertFalse(epochs().isCurrent(request))
        assertEquals("", field("inFlightTrackKey").get(coordinator))
        assertSame(embedded, field("activeTimedTrack").get(coordinator))
    }

    @Test
    fun explicitRematchSurvivesArrivingEmbeddedLyricsAndReplacesThem() {
        val trackKey = "pkg.music|title|artist|200"
        val embedded = timedTrack("媒体元数据 LRC", trackKey)
        val rematched = timedTrack("酷狗逐字双语 (KRC)", trackKey)
        set("activeTrackKey", trackKey)
        set("inFlightTrackKey", trackKey)
        val rematchEpoch = epochs().begin(explicitRematch = true)

        invoke("applyEmbeddedTimedTrack", trackKey, embedded)

        assertTrue(epochs().isCurrent(rematchEpoch))
        assertEquals(trackKey, field("inFlightTrackKey").get(coordinator))
        assertSame(embedded, field("activeTimedTrack").get(coordinator))

        invoke("handleLyricLookupSuccess", rematchEpoch, trackKey, true, rematched)

        assertSame(rematched, field("activeTimedTrack").get(coordinator))
        assertEquals("", field("inFlightTrackKey").get(coordinator))
    }

    @Test
    fun automaticLookupOrRetryCannotOverwriteExistingEmbeddedLyrics() {
        val trackKey = "pkg.music|title|artist|200"
        val embedded = timedTrack("媒体元数据 LRC", trackKey)
        val online = timedTrack("网易云官方词库", trackKey)
        set("activeTrackKey", trackKey)
        set("activeTimedTrack", embedded)
        val retryEpoch = epochs().begin(explicitRematch = false)

        invoke("handleLyricLookupSuccess", retryEpoch, trackKey, false, online)

        assertSame(embedded, field("activeTimedTrack").get(coordinator))
    }

    @Test
    fun staleLookupCompletionCannotReplaceCurrentRematchedTrack() {
        val trackKey = "pkg.music|title|artist|200"
        val stale = timedTrack("stale", trackKey)
        val rematched = timedTrack("rematched", trackKey)
        set("activeTrackKey", trackKey)
        set("inFlightTrackKey", trackKey)
        val oldEpoch = epochs().begin(explicitRematch = false)
        val rematchEpoch = epochs().begin(explicitRematch = true)

        invoke("handleLyricLookupSuccess", rematchEpoch, trackKey, true, rematched)
        invoke("handleLyricLookupSuccess", oldEpoch, trackKey, false, stale)

        assertSame(rematched, field("activeTimedTrack").get(coordinator))
    }

    @Test
    fun trackDurationResolutionPreservesTrackUntilExactDurationMatchesAndHandlesZeroDuration() {
        val initial = TrackMetadata("PKG.Music", "Song", "Artist", durationMs = 0L)
        val loaded = timedTrack("online", initial.stableKey)
        set("activeTrackKey", initial.stableKey)
        set("activeTimedTrack", loaded)

        val resolved = TrackMetadata("PKG.Music", "Song", "Artist", durationMs = 210_000L)
        invoke("handleTrackChanged", resolved)

        assertEquals(resolved.stableKey, field("activeTrackKey").get(coordinator))
        assertSame(loaded, field("activeTimedTrack").get(coordinator))

        val anotherZeroDur = TrackMetadata("PKG.Music", "Song", "Artist", durationMs = 0L)
        set("activeTrackKey", anotherZeroDur.stableKey)
        set("activeTimedTrack", loaded)
        invoke("handleTrackChanged", anotherZeroDur)
        assertNull(field("activeTimedTrack").get(coordinator))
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

    private fun epochs(): LyricRequestEpoch = field("lyricRequestEpoch").get(coordinator) as LyricRequestEpoch

    private fun field(name: String) = coordinator.javaClass.getDeclaredField(name).apply { isAccessible = true }

    private fun set(name: String, value: Any?) {
        field(name).set(coordinator, value)
    }

    private fun invoke(name: String, vararg args: Any) {
        val method = coordinator.javaClass.declaredMethods.single { it.name == name }
        method.isAccessible = true
        method.invoke(coordinator, *args)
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
