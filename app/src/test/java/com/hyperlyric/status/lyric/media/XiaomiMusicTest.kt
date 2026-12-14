package com.hyperlyric.status.lyric.media

import com.hyperlyric.status.lyric.engine.LrcParser
import com.hyperlyric.status.lyric.model.TrackMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XiaomiMusicTest {
    private val song = TrackMetadata("com.miui.player", "歌名", "歌手", "专辑", 210_000L)

    @Test fun changingBothTitleAndArtistNeverRestartsLookup() {
        val first = XiaomiMusic.resolve(song, song.title, song.artist, null, null)!!
        assertEquals("", first.line)
        val keys = mutableSetOf(first.song.stableKey)
        for (line in listOf("第一句", "第二句", "第三句")) {
            val raw = song.copy(title = line, artist = "歌名-歌手")
            val frame = XiaomiMusic.resolve(raw, "歌名", "歌手", first.song, null)!!
            keys.add(frame.song.stableKey)
            assertEquals(line, frame.line)
            assertEquals(song, XiaomiMusic.resolve(raw, "歌名", "", null, null)!!.song)
        }
        assertEquals(setOf(song.stableKey), keys)
    }

    @Test fun differentStableTitleIsARealSkipEvenForIdenticalDurationAndArtist() {
        val next = song.copy(title = "新歌")
        val raw = next.copy(title = "新歌第一句", artist = "新歌-歌手")
        val frame = XiaomiMusic.resolve(raw, "新歌", "歌手", song, null)!!
        assertEquals(next, frame.song)
        assertEquals("新歌第一句", frame.line)
        assertNull(XiaomiMusic.resolve(raw.copy(packageName = "player"), "新歌", "歌手", song, null))
    }

    @Test fun localMetadataAndExtrasMayArriveInEitherOrderButMustMatch() {
        val raw = song.copy(title = "第一句", artist = "歌名 - 歌手", album = "歌名 - 歌手")
        val local = XiaomiMusic.Local(song, "[00:01.058]第一句")
        val initial = XiaomiMusic.resolve(raw, "", "", song, null)!!
        assertEquals(song, initial.song)
        assertEquals("第一句", initial.line)
        assertEquals(local.lrc, XiaomiMusic.resolve(raw, "", "", null, local)!!.lrc)
        assertEquals(local.lrc, XiaomiMusic.resolve(song, "", "", initial.song, local)!!.lrc)
        val stale = local.copy(song = song.copy(title = "上一首"))
        assertEquals("", XiaomiMusic.resolve(raw, "", "", song, stale)!!.lrc)
        assertNull(XiaomiMusic.resolve(song, "", "", null, stale))
        assertNull(XiaomiMusic.resolve(song.copy(durationMs = 215_000), "", "", null, local))
    }

    @Test fun nativeArraysKeepMillisecondPrecisionAndRejectBrokenTimestamps() {
        val lrc = XiaomiMusic.toLrc(listOf("甲", "乙", "丙"), intArrayOf(410, 1058, 60007))
        assertTrue(XiaomiMusic.hasTimeTags(lrc))
        val track = LrcParser.parseCombined(song.stableKey, song.title, song.artist, "LRC", lrc)!!
        assertEquals(listOf(410L, 1058L, 60007L), track.lines.map { it.timeMs })
        assertEquals("", XiaomiMusic.toLrc(listOf("a"), intArrayOf(1, 2)))
        assertEquals("", XiaomiMusic.toLrc(listOf("a", "b"), intArrayOf(1200, 1000)))
    }
}
