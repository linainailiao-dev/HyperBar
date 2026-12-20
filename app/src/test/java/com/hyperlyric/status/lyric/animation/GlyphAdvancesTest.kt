package com.hyperlyric.status.lyric.animation

import java.text.Bidi
import org.junit.Assert.*
import org.junit.Test

class GlyphAdvancesTest {
    private val map = GlyphAdvances()

    @Test fun interpolatesSurrogatesAndCombiningMarksWithoutSplittingTheirShapedCluster() {
        // A, a surrogate pair, e + combining acute, then the fi ligature.
        val text = "A😀éfi"
        val widths = floatArrayOf(8f, 24f, 0f, 9f, 1f, 12f, 0f)
        var boundaryChecks = 0
        map.reset(text.length, widths, null) {
            boundaryChecks++
            it != 4
        }
        val built = boundaryChecks
        assertEquals(4, map.count)
        assertEquals(20f, map.distanceAt(2f), 0f)
        assertEquals(37f, map.distanceAt(4f), 0f)
        assertEquals(48f, map.distanceAt(6f), 0f)
        repeat(1000) { assertEquals(40.75f, map.distanceAt(4.75f), 0.001f) }
        assertEquals(built, boundaryChecks)
        assertEquals(54f, map.distanceAt(100f), 0f)
    }

    @Test fun aZwjEmojiKeepsOneContinuousAdvanceAndFontChangesReplaceIt() {
        val emoji = "👩‍💻"
        val widths = FloatArray(emoji.length).apply { this[0] = 12f; this[3] = 8f }
        map.reset(emoji.length, widths, null) { false }
        assertEquals(1, map.count)
        assertEquals(10f, map.distanceAt(emoji.length / 2f), 0f)
        widths[0] = 24f
        map.reset(emoji.length, widths, null) { false }
        assertEquals(16f, map.distanceAt(emoji.length / 2f), 0f)
        map.reset(0, widths, null) { false }
        assertEquals(0f, map.distanceAt(1f), 0f)
    }

    @Test fun rtlHighlightAndScrollFollowTheReadingDirection() {
        val text = "שלום"
        map.reset(text.length, FloatArray(text.length) { 10f }, Bidi(text, Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT)) { true }
        val run = map.visualRuns!!.single()
        assertTrue(run.rtl)
        assertEquals(40f, run.visualX(map.distanceAt(0f)), 0f)
        assertEquals(25f, run.visualX(map.distanceAt(1.5f)), 0f)
        assertEquals(0f, run.visualX(map.distanceAt(4f)), 0f)
    }

    @Test fun mixedRunsKeepLogicalTimingAndVisualPositionsSeparate() {
        val text = "aאבb"
        map.reset(text.length, FloatArray(text.length) { 10f }, Bidi(text, Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT)) { true }
        assertEquals(3, map.visualRuns!!.size)
        assertEquals(5f, map.runAt(5f)!!.visualX(5f), 0f)
        assertEquals(25f, map.runAt(15f)!!.visualX(15f), 0f)
        assertEquals(15f, map.runAt(25f)!!.visualX(25f), 0f)
        assertEquals(35f, map.runAt(35f)!!.visualX(35f), 0f)
    }
}
