package com.hyperlyric.status.lyric.renderer

import com.hyperlyric.status.lyric.model.LyricLine

/** Prefix offsets and the mapping from displayed rows back to the original playback indices. */
internal class VerticalTickerLayout(private val minRepeatPx: Float) {
    private var lines: List<LyricLine> = emptyList()
    private var sourceIndices = IntArray(0)
    private var offsets = floatArrayOf(0f)
    private var rowHeight = 0f
    private var translationHeight = 0f
    private var playbackIndex = -1
    var count = 0
        private set
    var contentHeightPx = 0f
        private set
    val cycleHeightPx: Float get() = offsets[count]
    var scrollPx = 0f
        private set

    fun lineAt(row: Int): LyricLine = lines[sourceIndices[row]]
    fun top(row: Int): Float = offsets[row]
    fun step(row: Int): Float = offsets[row + 1] - offsets[row]

    fun setMetrics(rowPx: Float, translationPx: Float) {
        if (rowHeight == rowPx && translationHeight == translationPx) return
        val row = firstVisibleRow()
        val fraction = if (cycleHeightPx > 0f) (scrollPx - top(row)) / step(row) else 0f
        rowHeight = rowPx
        translationHeight = translationPx
        if (count == 0) return
        rebuildOffsets()
        scrollPx = top(row) + step(row) * fraction
    }

    /** Tracks are immutable snapshots. Preview can submit the same instance on every tick. */
    fun setLines(source: List<LyricLine>, index: Int, resetScroll: Boolean): Boolean {
        val changed = source !== lines
        if (changed) {
            lines = source
            sourceIndices = IntArray(source.size)
            count = 0
            for (i in source.indices) {
                if (source[i].main.isNotBlank()) sourceIndices[count++] = i
            }
            offsets = FloatArray(count + 1)
            rebuildOffsets()
        }
        moveToLine(index, resetScroll || changed)
        return changed
    }

    private fun rebuildOffsets() {
        var sum = 0f
        for (row in 0 until count) {
            sum += rowHeight
            if (translationHeight > 0f && lineAt(row).sub.isNotBlank()) sum += translationHeight
            offsets[row + 1] = sum
        }
        contentHeightPx = sum
        // Include the trailing gap in the drawing step as well as in the wrap period.
        if (count == 1) offsets[1] = maxOf(sum, minRepeatPx)
    }

    /** A normal boundary keeps the free-running ticker in phase. A seek starts at the target. */
    fun moveToLine(index: Int, resetScroll: Boolean) {
        val previous = playbackIndex
        playbackIndex = index
        if (!resetScroll && previous >= 0 && (index == previous || index == previous + 1)) return
        val match = sourceIndices.binarySearch(index, 0, count)
        val row = if (match < 0) (-match - 1).coerceAtMost(count - 1) else match
        scrollPx = if (row < 0) 0f else top(row)
    }

    fun advance(distancePx: Float) {
        if (cycleHeightPx > 0f) scrollPx = (scrollPx + distancePx) % cycleHeightPx
    }

    fun firstVisibleRow(): Int {
        if (count == 0) return 0
        val match = offsets.binarySearch(scrollPx)
        return (if (match < 0) -match - 2 else match).coerceIn(0, count - 1)
    }
}
