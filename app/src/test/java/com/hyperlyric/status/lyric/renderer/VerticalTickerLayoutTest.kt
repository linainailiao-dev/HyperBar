package com.hyperlyric.status.lyric.renderer

import com.hyperlyric.status.lyric.model.LyricLine
import org.junit.Assert.*
import org.junit.Test

class VerticalTickerLayoutTest {
    private val layout = VerticalTickerLayout(40f).apply { setMetrics(18f, 12f) }
    private val song = List(6) { i -> LyricLine(i * 1000L, i * 1000L + 1000, "A$i", if (i % 2 == 0) "译" else "") }

    @Test fun takeoverDropsTrackAcrossRelayoutAndRebindThenRestoresAtCurrentPosition() {
        val input = LyricDisplayInput()
        input.useTrack(song)
        layout.setLines(input.lines, 1, true)
        input.useSingle("B", "翻译", 4000L)
        assertTrue(input.track.isEmpty())
        layout.setLines(input.lines, 0, true)
        layout.setMetrics(24f, 13f)
        assertEquals(1, layout.count)
        assertEquals("B", layout.lineAt(0).main)
        val rebound = LyricDisplayInput()
        rebound.useSingle("B", "翻译", 4000L)
        assertEquals(input.lines, rebound.lines)
        rebound.useTrack(song)
        layout.setLines(rebound.lines, 4, true)
        assertSame(song[4], layout.lineAt(layout.firstVisibleRow()))
    }

    @Test fun normalPlaybackAndRepeatedPreviewSubmissionsNeverRescanLongTrack() {
        var reads = 0
        val track = object : AbstractList<LyricLine>() {
            override val size = 10_000
            override fun get(index: Int): LyricLine {
                reads++
                return song[index % song.size]
            }
        }
        assertTrue(layout.setLines(track, 0, true))
        reads = 0
        repeat(1000) {
            layout.advance(5f)
            layout.moveToLine(it + 1, false)
            assertFalse(layout.setLines(track, it + 1, false))
            layout.setMetrics(18f, 12f)
        }
        assertEquals(5000f, layout.scrollPx, 0f)
        layout.moveToLine(9998, false)
        assertEquals(9998, layout.firstVisibleRow())
        assertEquals(0, reads)
    }

    @Test fun seekUsesOriginalSongIndicesAndReflowKeepsRowPhase() {
        val track = song.toMutableList().apply { set(1, song[1].copy(main = " ")) }
        layout.setLines(track, 3, true)
        assertEquals(5, layout.count)
        assertEquals(60f, layout.scrollPx, 0f)
        layout.advance(9f)
        layout.setMetrics(30f, 0f)
        assertEquals(75f, layout.scrollPx, 0f)
        layout.moveToLine(4, true)
        assertEquals(90f, layout.scrollPx, 0f)
        layout.moveToLine(2, false)
        assertEquals("A2", layout.lineAt(layout.firstVisibleRow()).main)
    }

    @Test fun singleLineDrawStepMatchesFullRepeatEvenWithShortLabel() {
        layout.setLines(listOf(song[1]), 0, true)
        assertEquals(18f, layout.contentHeightPx, 0f)
        assertEquals(40f, layout.step(0), 0f)
        assertEquals(layout.step(0), layout.cycleHeightPx, 0f)
        layout.advance(39.5f)
        assertEquals(0.5f, layout.step(0) - layout.scrollPx, 0f)
        layout.advance(0.5f)
        assertEquals(0f, layout.scrollPx, 0f)
    }
}
