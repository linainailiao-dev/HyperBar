package com.hyperlyric.status.lyric.model

import org.json.JSONArray
import org.json.JSONObject

data class WordTiming(
    val startMs: Long,
    val durationMs: Long,
    val text: String
)

data class LyricLine(
    val timeMs: Long,
    val endTimeMs: Long,
    val main: String,
    val sub: String = "",
    val words: List<WordTiming> = emptyList(),
    /**
     * Exact end time of vocal singing for this line (<= endTimeMs).
     * For KRC/YRC word-by-word tracks, equals the exact end of the last sung word.
     * For plain LRC tracks, excludes trailing instrumental interludes/silence.
     */
    val singEndTimeMs: Long = endTimeMs
) {
    val durationMs: Long
        get() = (endTimeMs - timeMs).coerceAtLeast(400L)

    val singDurationMs: Long
        get() = (singEndTimeMs - timeMs).coerceAtLeast(400L)

    val hasWordTimings: Boolean
        get() = words.isNotEmpty()
}

/**
 * Snapshot of singing progress for a single line at a given playback millisecond.
 * - [ratio]: normalized progress [0f..1f] (used for translation line sync & fallback)
 * - [charProgress]: exact floating-point character offset [0f..main.length] when word timings exist,
 *   or -1f when only line-level timing exists. Allows KaraokeMarqueeLineView to measure exact glyph pixel X!
 */
data class LineProgressSample(
    val ratio: Float,
    val charProgress: Float = -1f
)

data class TimedLyricTrack(
    val trackKey: String,
    val title: String,
    val artist: String,
    val source: String,
    val lines: List<LyricLine>,
    val userRematched: Boolean = false
) {
    fun findLineIndexAt(positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        if (positionMs < lines[0].timeMs) return -1
        var lo = 0
        var hi = lines.lastIndex
        var ans = 0
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].timeMs <= positionMs) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return ans
    }

    /**
     * Computes exact singing progress at [positionMs] using real word-by-word timings (KRC/YRC)
     * when available, or estimated vocal singing duration (excluding trailing interludes) for plain LRC.
     */
    fun computeLineProgress(lineIndex: Int, positionMs: Long): LineProgressSample =
        withLineProgress(lineIndex, positionMs) { ratio, chars -> LineProgressSample(ratio, chars) }

    /** The SystemUI frame path consumes both primitives directly; previews and tests keep the snapshot API. */
    internal inline fun <T> withLineProgress(
        lineIndex: Int, positionMs: Long, consume: (ratio: Float, charProgress: Float) -> T
    ): T {
        val line = lines.getOrNull(lineIndex) ?: return consume(0f, -1f)
        if (line.words.isNotEmpty() && line.main.isNotEmpty()) {
            val mainLen = line.main.length
            var charCursor = 0f
            var totalWordChars = 0
            for (i in line.words.indices) totalWordChars += line.words[i].text.length
            for (i in line.words.indices) {
                val word = line.words[i]
                val wDur = word.durationMs.coerceAtLeast(1L)
                val wEnd = word.startMs + wDur
                when {
                    positionMs >= wEnd -> charCursor += word.text.length
                    positionMs > word.startMs -> {
                        val frac = ((positionMs - word.startMs).toFloat() / wDur.toFloat()).coerceIn(0f, 1f)
                        charCursor += word.text.length * frac
                        break
                    }
                    else -> break
                }
            }
            val ratio = (charCursor / totalWordChars.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
            val mappedCharPos = (ratio * mainLen.toFloat()).coerceIn(0f, mainLen.toFloat())
            return consume(ratio, mappedCharPos)
        }

        // Plain line-level LRC: use singDurationMs (which excludes post-line silence/interludes)
        val elapsed = (positionMs - line.timeMs).coerceAtLeast(0L)
        val ratio = (elapsed.toFloat() / line.singDurationMs.toFloat()).coerceIn(0f, 1f)
        return consume(ratio, -1f)
    }

    fun computeKaraokeProgress(lineIndex: Int, positionMs: Long): Float =
        withLineProgress(lineIndex, positionMs) { ratio, _ -> ratio }

    fun toJson(): String {
        val root = JSONObject()
        root.put("trackKey", trackKey)
        root.put("title", title)
        root.put("artist", artist)
        root.put("source", source)
        val arr = JSONArray()
        for (line in lines) {
            val lo = JSONObject()
            lo.put("t", line.timeMs)
            lo.put("e", line.endTimeMs)
            if (line.singEndTimeMs != line.endTimeMs) lo.put("se", line.singEndTimeMs)
            lo.put("m", line.main)
            if (line.sub.isNotEmpty()) lo.put("s", line.sub)
            if (line.words.isNotEmpty()) {
                val wArr = JSONArray()
                for (w in line.words) {
                    val wo = JSONObject()
                    wo.put("s", w.startMs)
                    wo.put("d", w.durationMs)
                    wo.put("t", w.text)
                    wArr.put(wo)
                }
                lo.put("w", wArr)
            }
            arr.put(lo)
        }
        root.put("lines", arr)
        return root.toString()
    }

    companion object {
        fun fromJson(json: String?): TimedLyricTrack? {
            if (json.isNullOrBlank()) return null
            return try {
                val root = JSONObject(json)
                val arr = root.optJSONArray("lines") ?: return null
                val list = ArrayList<LyricLine>(arr.length())
                for (i in 0 until arr.length()) {
                    val lo = arr.getJSONObject(i)
                    val wArr = lo.optJSONArray("w")
                    val words = if (wArr != null) {
                        val wl = ArrayList<WordTiming>(wArr.length())
                        for (j in 0 until wArr.length()) {
                            val wo = wArr.getJSONObject(j)
                            wl.add(
                                WordTiming(
                                    startMs = wo.optLong("s"),
                                    durationMs = wo.optLong("d"),
                                    text = wo.optString("t")
                                )
                            )
                        }
                        wl
                    } else {
                        emptyList()
                    }
                    val endMs = lo.optLong("e")
                    val singEndMs = if (lo.has("se")) lo.optLong("se") else endMs
                    list.add(
                        LyricLine(
                            timeMs = lo.optLong("t"),
                            endTimeMs = endMs,
                            main = lo.optString("m"),
                            sub = lo.optString("s", ""),
                            words = words,
                            singEndTimeMs = singEndMs
                        )
                    )
                }
                TimedLyricTrack(
                    trackKey = root.optString("trackKey"),
                    title = root.optString("title"),
                    artist = root.optString("artist"),
                    source = root.optString("source"),
                    lines = list
                )
            } catch (_: Throwable) {
                null
            }
        }
    }
}

data class TrackMetadata(
    val packageName: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0L
) {
    val stableKey: String
        get() = listOf(packageName, title, artist, album).joinToString("|", postfix = "|$durationMs") {
            it.trim().lowercase().replace("%", "%25").replace("|", "%7C")
        }
}
