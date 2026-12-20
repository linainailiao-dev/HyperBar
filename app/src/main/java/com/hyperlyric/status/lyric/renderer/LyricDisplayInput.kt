package com.hyperlyric.status.lyric.renderer

import com.hyperlyric.status.lyric.model.LyricLine

/** The coordinator owns any suspended song. Only the current input belongs to the view. */
internal class LyricDisplayInput {
    private var wholeTrack = false
    var lines: List<LyricLine> = emptyList()
        private set
    val track: List<LyricLine> get() = if (wholeTrack) lines else emptyList()

    fun useTrack(track: List<LyricLine>) {
        wholeTrack = true
        lines = track
    }

    fun useSingle(main: String, sub: String, durationMs: Long) {
        val old = if (wholeTrack) null else lines.singleOrNull()
        if (old != null && old.main == main && old.sub == sub && old.endTimeMs == durationMs) return
        wholeTrack = false
        lines = if (main.isEmpty()) emptyList() else listOf(LyricLine(0L, durationMs, main, sub))
    }
}
