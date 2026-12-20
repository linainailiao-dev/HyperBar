package com.hyperlyric.status.lyric.animation

import java.text.Bidi

/** UTF-16 timing offsets map to advances from one shaping pass over the complete line. */
internal class GlyphAdvances {
    var starts = IntArray(0)
        private set
    var edges = FloatArray(0)
        private set
    var count = 0
        private set
    var visualRuns: Array<Run>? = null
        private set

    class Run(val start: Float, val end: Float, val level: Byte) {
        val rtl: Boolean get() = level.toInt() and 1 != 0
        var left = 0f
        val right: Float get() = left + (end - start)
        fun visualX(sung: Float) = left + if (rtl) end - sung else sung - start
    }

    fun reset(length: Int, widths: FloatArray, bidi: Bidi?, isBoundary: (Int) -> Boolean) {
        if (starts.size <= length) {
            starts = IntArray(maxOf(64, length + 1))
            edges = FloatArray(starts.size)
        }
        count = 0
        visualRuns = null
        if (length == 0) return
        var x = 0f
        for (i in 0 until length) {
            // Some ligatures span several graphemes with only the first receiving an advance.
            if (i > 0 && widths[i] > 0f && isBoundary(i)) {
                starts[++count] = i
                edges[count] = x
            }
            x += widths[i]
        }
        starts[++count] = length
        edges[count] = x
        if (bidi != null) visualRuns = runs(bidi)
    }

    fun distanceAt(offset: Float): Float {
        if (count == 0 || offset <= 0f) return 0f
        if (offset >= starts[count]) return edges[count]
        val pos = starts.binarySearch(offset.toInt(), 0, count + 1)
        val i = if (pos >= 0) pos else -pos - 2
        val t = (offset - starts[i]) / (starts[i + 1] - starts[i])
        return edges[i] + (edges[i + 1] - edges[i]) * t
    }

    fun runAt(sung: Float): Run? {
        val runs = visualRuns ?: return null
        for (run in runs) {
            if (sung >= run.start && (sung < run.end || run.end == edges[count])) return run
        }
        return null
    }

    private fun runs(bidi: Bidi): Array<Run> {
        val logical = ArrayList<Run>()
        var start = 0
        while (start < count) {
            val level = bidi.getLevelAt(starts[start])
            var end = start + 1
            while (end < count && bidi.getLevelAt(starts[end]) == level) end++
            logical += Run(edges[start], edges[end], level.toByte())
            start = end
        }
        val visual = logical.toTypedArray()
        val levels = ByteArray(visual.size) { visual[it].level }
        Bidi.reorderVisually(levels, 0, visual, 0, visual.size)
        var x = 0f
        for (run in visual) {
            run.left = x
            x = run.right
        }
        return visual
    }
}
