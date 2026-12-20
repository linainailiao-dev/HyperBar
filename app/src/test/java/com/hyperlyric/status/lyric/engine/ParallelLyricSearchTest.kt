package com.hyperlyric.status.lyric.engine

import com.hyperlyric.status.lyric.hook.NotificationLyricHook
import com.hyperlyric.status.lyric.model.LyricLine
import com.hyperlyric.status.lyric.model.TimedLyricTrack
import com.hyperlyric.status.lyric.model.TrackMetadata
import com.hyperlyric.status.lyric.model.WordTiming
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParallelLyricSearchTest {
    private val song = TrackMetadata("com.miui.player", "遇见", "孙燕姿", "专辑", 210_000L)
    private val reference = TimedLyricTrack(song.stableKey, song.title, song.artist, "LRC",
        listOf("第一句", "第二句", "第三句").mapIndexed { i, text ->
            val start = 1000L + i * 5000L
            LyricLine(start, start + 4000L, text)
        })
    private val words = reference.copy(source = "KRC", lines = reference.lines.map {
        it.copy(words = listOf(WordTiming(it.timeMs, 1200, it.main)))
    })

    @Test fun everyPlayerRejectsFastCoversLiveCutsAndWrongDurations() {
        val fetcher = OnlineLyricFetcher()
        for (pkg in listOf("com.miui.player", "com.netease.cloudmusic", "com.tencent.qqmusic",
            "com.kugou.android", "local.player", "")) {
            val current = song.copy(packageName = pkg)
            assertTrue(pkg, fetcher.acceptsVersion(current, "遇見", "孫燕姿", 209_015))
            assertFalse(pkg, fetcher.acceptsVersion(current, "遇见 (Live)", song.artist, 210_000))
            assertFalse(pkg, fetcher.acceptsVersion(current, song.title, "其他歌手", 210_000))
            assertFalse(pkg, fetcher.acceptsVersion(current, song.title, song.artist, 215_000))
        }
    }

    @Test fun trailingLyricCaptionCanBeAbsentInEitherCatalog() {
        val fetcher = OnlineLyricFetcher()
        val longTitle = "Violet (baby自从遇见你)"
        val artist = "郑润泽"
        assertEquals("Violet", OnlineLyricFetcher.cleanSongTitle(longTitle))
        assertEquals("遇見", OnlineLyricFetcher.cleanSongTitle("遇見【我遇見誰會有怎樣的對白】"))
        for (pkg in listOf("com.netease.cloudmusic", "com.tencent.qqmusic", "local.player")) {
            val song = TrackMetadata(pkg, longTitle, artist, durationMs = 166_000L)
            assertTrue(pkg, fetcher.acceptsVersion(song, "Violet", artist, 166_200L))
            assertTrue(pkg, fetcher.acceptsVersion(song.copy(title = "Violet"), "Violet（baby自从遇见你）", artist, 166_200L))
            assertFalse(pkg, fetcher.acceptsVersion(song, "Violet", "说唱先锋Official", 166_000L))
            assertFalse(pkg, fetcher.acceptsVersion(song, "Violet", artist, 146_000L))
        }
    }

    @Test fun captionIsNotAnExcuseToIgnoreDifferentEditionsOrMissingEvidence() {
        val fetcher = OnlineLyricFetcher()
        val song = TrackMetadata("local", "Violet (baby自从遇见你)", "郑润泽", durationMs = 166_000L)
        for (other in listOf("Violet (Live)", "Violet（钢琴伴奏版）", "Violet（重新录制版）",
                "Violet (Remastered)", "Violet (Pt. 2)", "Violet（下）", "Violet Sky")) {
            assertFalse(other, fetcher.acceptsVersion(song, other, song.artist, song.durationMs))
        }
        assertFalse(fetcher.acceptsVersion(song, "Violet", song.artist, 0L))
        assertFalse(fetcher.acceptsVersion(song.copy(durationMs = 0L), "Violet", song.artist, song.durationMs))
        assertFalse(fetcher.acceptsVersion(song.copy(artist = ""), "Violet", song.artist, song.durationMs))
        assertTrue(fetcher.acceptsVersion(song, song.title, song.artist, 0L))
    }

    @Test fun fastReferenceDisplaysBeforeSlowerWordsAndOnlyAlignedWordsCanUpgrade() {
        val preview = CountDownLatch(1)
        val result = ParallelLyricSearch.find(listOf(
            { if (preview.await(2, TimeUnit.SECONDS)) words else null },
            { reference }
        ), { preview.countDown() }, {})
        assertTrue(result!!.lines.all { it.hasWordTimings })
        val wrong = words.copy(lines = words.lines.map { it.copy(main = "完全不同") })
        val again = CountDownLatch(1)
        val keep = ParallelLyricSearch.find(listOf(
            { if (again.await(2, TimeUnit.SECONDS)) wrong else null }, { reference }
        ), { again.countDown() }, {})
        assertEquals(reference, keep)
    }

    @Test fun verifiedWordTrackCancelsRemainingSlowSource() {
        val stop = CountDownLatch(1)
        val result = ParallelLyricSearch.find(listOf(
            { stop.await(2, TimeUnit.SECONDS); null }, { words }
        ), {}, { stop.countDown() })
        assertEquals(0L, stop.count)
        assertEquals(words, result)
    }

    @Test fun limitedAndBlockedSourcesDoNotHoldBackThirdSource() {
        val started = CountDownLatch(3)
        val visible = CountDownLatch(1)
        val events = mutableListOf<String>()
        val result = ParallelLyricSearch.find(listOf(
            { started.countDown(); error("rate limited") },
            { started.countDown(); if (visible.await(2, TimeUnit.SECONDS)) null else words },
            { started.countDown(); if (started.await(2, TimeUnit.SECONDS)) reference else null }
        ), { events += it.source; visible.countDown() }, {}, { words })
        assertEquals(listOf("LRC"), events)
        assertEquals(reference, result)
    }

    @Test fun noUsablePrimaryStartsBackupEvenIfOneReturnedAnEmptyTrack() {
        val result = ParallelLyricSearch.find(listOf(
            { null }, { reference.copy(lines = emptyList()) }, { error("failed") }
        ), {}, {}, { words })
        assertEquals(words, result)
    }

    private fun shiftedReference(delta: Long) = reference.copy(
        source = "网易云官方词库",
        lines = reference.lines.map {
            it.copy(timeMs = it.timeMs + delta, endTimeMs = it.endTimeMs + delta, singEndTimeMs = it.singEndTimeMs + delta)
        }
    )

    @Test fun foreignKrcIsPreviewedButCannotCancelTheOfficialClock() {
        val visible = CountDownLatch(1)
        val stop = CountDownLatch(1)
        val official = shiftedReference(900L)
        val primary: () -> TimedLyricTrack? = {
            if (visible.await(3, TimeUnit.SECONDS) && stop.count == 1L) official else null
        }
        val previews = mutableListOf<TimedLyricTrack>()
        val result = ParallelLyricSearch.find(
            sources = listOf({ words }, primary, { stop.await(3, TimeUnit.SECONDS); null }),
            preview = { previews.add(it); visible.countDown() },
            cancelRemaining = { stop.countDown() },
            primarySource = primary
        )
        assertEquals(listOf(words), previews)
        assertEquals(0L, stop.count)
        val aligned = requireNotNull(result)
        assertTrue(aligned.source.contains("对齐+900ms"))
        assertTrue(aligned.source.contains(official.source))
        assertEquals(official.lines.map { it.timeMs }, aligned.lines.map { it.words.single().startMs })
    }

    @Test fun officialYrcReplacesAnAlreadyVisibleForeignWordTrack() {
        val shown = CountDownLatch(1)
        val yrc = words.copy(source = "网易云 YRC")
        val primary = { if (shown.await(3, TimeUnit.SECONDS)) yrc else null }
        val result = ParallelLyricSearch.find(
            listOf(primary, { words }),
            preview = { assertEquals(words, it); shown.countDown() },
            cancelRemaining = {}, primarySource = primary
        )
        assertEquals(yrc, result)
    }

    @Test fun samePlatformWordsWinWithoutWaitingForSlowProviders() {
        val stop = CountDownLatch(1)
        val primary = { words }
        val result = ParallelLyricSearch.find(
            listOf({ stop.await(3, TimeUnit.SECONDS); reference }, primary),
            preview = { error("native words are already final") },
            cancelRemaining = { stop.countDown() }, primarySource = primary
        )
        assertEquals(words, result)
        assertEquals(0L, stop.count)
    }

    @Test fun earlyForeignLrcNeverBecomesTheReferenceForTheWordUpgrade() {
        val foreignVisible = CountDownLatch(1)
        val officialVisible = CountDownLatch(1)
        val official = shiftedReference(1_200L)
        val primary = { if (foreignVisible.await(3, TimeUnit.SECONDS)) official else null }
        val previews = mutableListOf<TimedLyricTrack>()
        val result = ParallelLyricSearch.find(
            listOf({ reference }, primary, { if (officialVisible.await(3, TimeUnit.SECONDS)) words else null }),
            preview = {
                previews.add(it)
                if (it === reference) foreignVisible.countDown()
                if (it === official) officialVisible.countDown()
            },
            cancelRemaining = {}, primarySource = primary
        )
        assertEquals(listOf(reference, official), previews)
        assertEquals(2_200L, requireNotNull(result).lines.first().words.single().startMs)
    }

    @Test fun uniqueCompatibleWordTrackWinsInEveryCompletionOrder() {
        val official = shiftedReference(900L)
        val primary = { official }
        val mismatch = words.copy(lines = words.lines.map { it.copy(main = "其他版本歌词") })
        val expected = requireNotNull(LyricMatcher.alignWordTrackToReference(words, official))
        for (order in listOf("012", "021", "102", "120", "201", "210")) {
            fun race(candidate: TimedLyricTrack): TimedLyricTrack? {
                val queued = mutableListOf<Runnable>()
                return ParallelLyricSearch.find(
                    sources = listOf(primary, { candidate }, { mismatch }),
                    primarySource = primary, preview = {}, cancelRemaining = {},
                    executor = Executor { task ->
                        queued.add(task)
                        if (queued.size == 3) order.forEach { queued[it.digitToInt()].run() }
                    }
                )
            }
            assertEquals(order, expected, race(words))
            assertEquals(order, official, race(mismatch.copy(source = "YRC")))
            assertEquals(order, official, race(words.copy(trackKey = "other")))
        }
    }

    @Test fun incompatibleEarlyWordsFallBackToTheOfficialLines() {
        val shown = CountDownLatch(1)
        val mismatch = words.copy(lines = words.lines.map { it.copy(main = "完全不同的版本") })
        val primary = { if (shown.await(3, TimeUnit.SECONDS)) reference else null }
        val result = ParallelLyricSearch.find(
            listOf({ mismatch }, primary),
            preview = { assertEquals(mismatch, it); shown.countDown() },
            cancelRemaining = {}, primarySource = primary
        )
        assertEquals(reference, result)
    }

    @Test fun primaryFailureReleasesEitherKindOfPreviewWithoutWaitingForThirdSource() {
        for (fallback in listOf(words, reference)) {
            for (failure in listOf("405", "429", "no match")) {
                val shown = CountDownLatch(1)
                val cancelled = CountDownLatch(1)
                val primary: () -> TimedLyricTrack? = {
                    shown.await(3, TimeUnit.SECONDS)
                    if (failure != "no match") error(failure)
                    null
                }
                val result = ParallelLyricSearch.find(
                    listOf(primary, { fallback }, { cancelled.await(4, TimeUnit.SECONDS); null }),
                    preview = { assertEquals(fallback, it); shown.countDown() },
                    cancelRemaining = { cancelled.countDown() }, primarySource = primary
                )
                assertEquals(0L, shown.count)
                assertEquals(0L, cancelled.count)
                assertEquals(failure, fallback, result)
            }
        }
    }

    @Test fun primaryTimeoutKeepsThePreviewAndCancelsTheOutstandingLookup() {
        val cancelled = CountDownLatch(1)
        val primary: () -> TimedLyricTrack? = {
            cancelled.await(5, TimeUnit.SECONDS)
            reference
        }
        val previews = mutableListOf<TimedLyricTrack>()
        val result = ParallelLyricSearch.find(
            listOf(primary, { words }), preview = { previews.add(it) },
            cancelRemaining = { cancelled.countDown() }, primarySource = primary
        )
        assertEquals(listOf(words), previews)
        assertEquals(words, result)
        assertEquals(0L, cancelled.count)
    }

    @Test fun neteasePlaybackMessageIsNotALyric() {
        val pkg = "com.netease.cloudmusic"
        assertTrue(NotificationLyricHook.isPlaybackNotice(pkg, "网易云音乐正在播放"))
        assertTrue(NotificationLyricHook.isPlaybackNotice(pkg, "网易云音乐 正在播放…"))
        assertFalse(NotificationLyricHook.isPlaybackNotice(pkg, "收音机正在播放我们的歌"))
        assertFalse(NotificationLyricHook.isPlaybackNotice(pkg, "我遇见谁会有怎样的对白"))
    }
}
