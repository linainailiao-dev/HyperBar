package com.hyperlyric.status.lyric.engine

import com.hyperlyric.status.lyric.model.LyricLine
import com.hyperlyric.status.lyric.model.TimedLyricTrack
import kotlin.math.abs

/**
 * Provides:
 * 1. Text normalization & similarity scoring across CJK/JP/KR/EN
 * 2. Live car/notification lyric offset matching (used with 2-line consensus in coordinator)
 * 3. Cross-platform word-by-word timeline alignment (shifts Kugou KRC onto official NetEase/QQ LRC
 *    timeline when >=3 lines agree tightly within ±450ms, rejecting mismatched cuts/covers)
 */
object LyricMatcher {

    private val STRIP_REGEX = Regex("""[\s\p{P}\p{S}·•♪♫]+""")
    private val CREDIT_PREFIX_REGEX = Regex(
        """^(?:作词|作曲|编曲|词曲|制作人|原唱|演唱|主唱|词|曲|和声|吉他|贝斯|鼓|混音|母带|录音|监制|出品|发行|lyric|lyrics|composed|arranged|produced|vocal)\s*[:：]""",
        RegexOption.IGNORE_CASE
    )

    fun normalize(text: String): String =
        STRIP_REGEX.replace(ChineseScriptNormalizer.toSimplified(text).lowercase().trim(), "")

    fun isCreditLine(text: String): Boolean {
        val t = ChineseScriptNormalizer.toSimplified(text.trim())
        if (t.isEmpty()) return true
        return CREDIT_PREFIX_REGEX.containsMatchIn(t)
    }

    /**
     * Given a live lyric snippet [liveText] arriving at [currentPositionMs], searches lines
     * within ±[maxWindowMs] in [track]. Returns `matchedLine.timeMs - currentPositionMs`.
     */
    fun computeCalibrationOffsetMs(
        track: TimedLyricTrack,
        liveText: String,
        currentPositionMs: Long,
        maxWindowMs: Long = 8_000L
    ): Long? {
        if (isCreditLine(liveText)) return null
        val normLive = normalize(liveText)
        if (normLive.length < 3) return null

        var bestOffset: Long? = null
        var bestScore = 0.0
        var bestDist = Long.MAX_VALUE

        for (line in track.lines) {
            if (isCreditLine(line.main)) continue
            val dist = abs(line.timeMs - currentPositionMs)
            if (dist > maxWindowMs) continue

            val normMain = normalize(line.main)
            if (normMain.length < 3) continue

            val score = similarityScore(normLive, normMain)
            if (score >= 0.75 && (score > bestScore + 0.05 || (abs(score - bestScore) <= 0.05 && dist < bestDist))) {
                bestScore = score
                bestDist = dist
                bestOffset = line.timeMs - currentPositionMs
            }
        }
        return bestOffset
    }

    /**
     * Aligns a word-by-word [wordTrack] (e.g. Kugou KRC) onto the 0ms-accurate official timeline of
     * [referenceTrack] (e.g. NetEase or QQ Music official LRC for the exact playing app).
     *
     * Computes median timestamp delta across matching vocal lines; requires >= 3 matched lines
     * and >= 70% consistency within ±450ms (proving identical recording/tempo).
     * Returns null if the two tracks do not match (different cut/live/cover), so caller keeps [referenceTrack].
     */
    fun alignWordTrackToReference(
        wordTrack: TimedLyricTrack,
        referenceTrack: TimedLyricTrack
    ): TimedLyricTrack? {
        val refVocal = referenceTrack.lines.filter { !isCreditLine(it.main) && normalize(it.main).length >= 3 }
        val wordVocal = wordTrack.lines.filter { !isCreditLine(it.main) && normalize(it.main).length >= 3 }
        if (refVocal.size < 3 || wordVocal.size < 3) return null

        val deltas = mutableListOf<Long>()
        val usedWordIndices = HashSet<Int>()

        for (refLine in refVocal) {
            val normRef = normalize(refLine.main)
            var bestIdx = -1
            var bestScore = 0.0
            var bestDist = Long.MAX_VALUE

            for (j in wordVocal.indices) {
                if (j in usedWordIndices) continue
                val wLine = wordVocal[j]
                val dist = abs(refLine.timeMs - wLine.timeMs)
                if (dist > 6_000L) continue
                val score = similarityScore(normRef, normalize(wLine.main))
                if (score >= 0.72 && (score > bestScore + 0.05 || (abs(score - bestScore) <= 0.05 && dist < bestDist))) {
                    bestScore = score
                    bestDist = dist
                    bestIdx = j
                }
            }
            if (bestIdx >= 0) {
                usedWordIndices.add(bestIdx)
                deltas.add(refLine.timeMs - wordVocal[bestIdx].timeMs)
            }
        }

        if (deltas.size < 3) return null
        deltas.sort()
        val medianDelta = deltas[deltas.size / 2]
        if (abs(medianDelta) > 6_000L) return null

        val consistentCount = deltas.count { abs(it - medianDelta) <= 450L }
        if (consistentCount < 3 || consistentCount.toDouble() / deltas.size.toDouble() < 0.70) {
            return null
        }

        // Line-level LRC timestamps routinely pre-roll 100-300ms before the actual first vocal syllable,
        // whereas KRC/YRC word timestamps mark exact vocal emission. Preserve KRC exact timing when the
        // two masters already agree within ±350ms, and only shift on genuine mastering/intro offsets!
        val effectiveShift = if (abs(medianDelta) <= 350L) 0L else medianDelta

        // Shift every line & word timestamp in wordTrack by effectiveShift, and inherit reference translation if missing
        val refHasTrans = referenceTrack.lines.any { it.sub.isNotBlank() }
        val shiftedLines = wordTrack.lines.map { line ->
            val newTime = (line.timeMs + effectiveShift).coerceAtLeast(0L)
            val newEnd = (line.endTimeMs + effectiveShift).coerceAtLeast(newTime + 300L)
            val newSingEnd = (line.singEndTimeMs + effectiveShift).coerceIn(newTime + 250L, newEnd)
            val newWords = if (effectiveShift == 0L) {
                line.words
            } else {
                line.words.map { w ->
                    w.copy(startMs = (w.startMs + effectiveShift).coerceAtLeast(0L))
                }
            }
            val filledSub = if (line.sub.isBlank() && refHasTrans) {
                findClosestReferenceSub(newTime, referenceTrack.lines)
            } else {
                line.sub
            }
            line.copy(
                timeMs = newTime,
                endTimeMs = newEnd,
                singEndTimeMs = newSingEnd,
                sub = filledSub,
                words = newWords
            )
        }

        val shiftNote = if (effectiveShift != 0L) {
            "对齐${if (effectiveShift > 0) "+" else ""}${effectiveShift}ms"
        } else {
            "同轴校验"
        }
        return wordTrack.copy(
            source = "${wordTrack.source}·$shiftNote",
            lines = shiftedLines
        )
    }

    private fun findClosestReferenceSub(targetMs: Long, refLines: List<LyricLine>): String {
        var bestSub = ""
        var bestDiff = Long.MAX_VALUE
        for (rl in refLines) {
            if (rl.sub.isBlank()) continue
            val d = abs(rl.timeMs - targetMs)
            if (d < bestDiff) {
                bestDiff = d
                bestSub = rl.sub
            }
        }
        return if (bestDiff <= 500L) bestSub else ""
    }

    fun similarityScore(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.contains(b) || b.contains(a)) {
            val shorter = minOf(a.length, b.length).toDouble()
            val longer = maxOf(a.length, b.length).toDouble()
            return (shorter / longer).coerceAtLeast(0.75)
        }
        val bigramsA = bigrams(a)
        val bigramsB = bigrams(b)
        if (bigramsA.isEmpty() || bigramsB.isEmpty()) return 0.0
        var overlap = 0
        val countsB = HashMap<String, Int>(bigramsB.size)
        for (bg in bigramsB) countsB[bg] = (countsB[bg] ?: 0) + 1
        for (bg in bigramsA) {
            val c = countsB[bg] ?: 0
            if (c > 0) {
                overlap++
                countsB[bg] = c - 1
            }
        }
        return (2.0 * overlap) / (bigramsA.size + bigramsB.size).toDouble()
    }

    private fun bigrams(s: String): List<String> {
        if (s.length < 2) return listOf(s)
        val out = ArrayList<String>(s.length - 1)
        for (i in 0 until s.length - 1) {
            out.add(s.substring(i, i + 2))
        }
        return out
    }
}
