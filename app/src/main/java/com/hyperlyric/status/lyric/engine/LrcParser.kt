package com.hyperlyric.status.lyric.engine

import com.hyperlyric.status.lyric.model.LyricLine
import com.hyperlyric.status.lyric.model.TimedLyricTrack
import com.hyperlyric.status.lyric.model.WordTiming
import java.io.ByteArrayOutputStream
import java.util.zip.Inflater
import kotlin.math.abs
import org.json.JSONObject

/**
 * Parses:
 * 1. Kugou KRC word-by-word encrypted format (16-byte XOR + zlib inflate + [language:] bilingual Chinese translation)
 * 2. NetEase YRC word-by-word format + ytlrc/tlyric translation
 * 3. Standard LRC (including empty end-timestamp boundaries, [offset:] tags, duplicate-timestamp bilingual LRC,
 *    and realistic vocal singing duration capping so interludes don't slow down scroll/karaoke)
 */
object LrcParser {

    private val TIME_TAG_REGEX = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,6}))?]""")
    private val ENHANCED_TIME_TAG_REGEX = Regex("""<(\d{1,3}):(\d{1,2})(?:[.:](\d{1,6}))?>""")
    private val OFFSET_TAG_REGEX = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)
    private val YRC_LINE_REGEX = Regex("""^\[(\d+),(\d+)](.*)$""")
    private val YRC_WORD_REGEX = Regex("""\((\d+),(\d+),\d+\)((?:(?!\(\d+,\d+,\d+\)).)*)""")
    private val KRC_LINE_REGEX = Regex("""^\[(\d+),(\d+)](.*)$""")
    private val KRC_WORD_REGEX = Regex("""<(\d+),(\d+),\d+>([^<]*)""")

    private val KRC_KEY = byteArrayOf(
        64, 71, 97, 119, 94, 50, 116, 71,
        81, 54, 49, 45, 206.toByte(), 210.toByte(), 110, 105
    )

    private data class RawEntry(
        val timeMs: Long,
        val endTimeMs: Long = -1L,
        val singEndTimeMs: Long = -1L,
        val text: String,
        val words: List<WordTiming> = emptyList(),
        val isExplicitEndMarker: Boolean = false
    )

    /**
     * Decrypts a Base64-encoded Kugou KRC payload (`krc1` + XOR + zlib) into UTF-8 KRC text.
     */
    fun decryptKrcBase64(b64Content: String): String? {
        return try {
            val raw = decodeBase64Flexible(b64Content) ?: return null
            if (raw.size <= 4) return null
            if (raw[0] != 'k'.code.toByte() || raw[1] != 'r'.code.toByte() ||
                raw[2] != 'c'.code.toByte() || raw[3] != '1'.code.toByte()
            ) {
                return null
            }
            val decrypted = ByteArray(raw.size - 4)
            for (i in decrypted.indices) {
                decrypted[i] = (raw[i + 4].toInt() xor KRC_KEY[i % KRC_KEY.size].toInt()).toByte()
            }
            val inflater = Inflater()
            try {
                inflater.setInput(decrypted)
                val out = ByteArrayOutputStream()
                val buf = ByteArray(4096)
                while (!inflater.finished()) {
                    val count = inflater.inflate(buf)
                    if (count <= 0) {
                        if (inflater.needsInput() || inflater.needsDictionary()) break
                    } else {
                        out.write(buf, 0, count)
                    }
                }
                out.toString("UTF-8")
            } finally {
                inflater.end()
            }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Parses decrypted Kugou KRC text (including embedded `[language:...]` type=1 Chinese translation).
     */
    fun parseKrc(
        trackKey: String,
        title: String,
        artist: String,
        rawKrc: String,
        durationMs: Long = 0L
    ): TimedLyricTrack? {
        var offsetMs = 0L
        OFFSET_TAG_REGEX.find(rawKrc)?.let { m ->
            offsetMs = m.groupValues[1].toLongOrNull() ?: 0L
        }

        val translations = mutableListOf<String>()
        val rawTimedLines = mutableListOf<Pair<String, Pair<Long, Long>>>()

        for (rawLine in rawKrc.lineSequence()) {
            val line = rawLine.trim().trimStart('\uFEFF')
            if (line.isEmpty()) continue

            if (line.startsWith("[language:") && line.endsWith("]")) {
                val b64 = line.substring(10, line.length - 1)
                parseKrcLanguageTranslations(b64, translations)
                continue
            }

            val m = KRC_LINE_REGEX.matchEntire(line) ?: continue
            val lineStart = (m.groupValues[1].toLongOrNull() ?: continue) - offsetMs
            val lineDur = m.groupValues[2].toLongOrNull() ?: 4000L
            rawTimedLines.add(m.groupValues[3] to (lineStart.coerceAtLeast(0L) to lineDur.coerceAtLeast(200L)))
        }

        if (rawTimedLines.isEmpty()) return null

        val parsedLines = mutableListOf<LyricLine>()
        for (i in rawTimedLines.indices) {
            val (body, timing) = rawTimedLines[i]
            val (lineStart, lineDur) = timing
            val words = mutableListOf<WordTiming>()
            val sb = StringBuilder()

            for (wm in KRC_WORD_REGEX.findAll(body)) {
                val relStart = wm.groupValues[1].toLongOrNull() ?: 0L
                val wDur = wm.groupValues[2].toLongOrNull() ?: 150L
                val wText = wm.groupValues[3]
                if (wText.isNotEmpty()) {
                    words.add(
                        WordTiming(
                            startMs = (lineStart + relStart).coerceAtLeast(0L),
                            durationMs = wDur.coerceAtLeast(20L),
                            text = wText
                        )
                    )
                    sb.append(wText)
                }
            }

            val rawFull = sb.toString()
            val fullText = rawFull.trim()
            if (fullText.isEmpty() || fullText == "//") continue

            // Trim leading/trailing whitespace on words array cleanly to keep 1:1 alignment with fullText
            val alignedWords = alignWordsToTrimmedText(words, rawFull)
            val rawSub = translations.getOrNull(i)?.trim().orEmpty()
            val cleanSub = if (isTranslationCreditBoilerplate(rawSub)) "" else rawSub

            val exactSingEnd = alignedWords.lastOrNull()?.let { it.startMs + it.durationMs }
                ?: (lineStart + lineDur)

            parsedLines.add(
                LyricLine(
                    timeMs = lineStart,
                    endTimeMs = lineStart + lineDur,
                    main = fullText,
                    sub = cleanSub,
                    words = alignedWords,
                    singEndTimeMs = exactSingEnd.coerceAtLeast(lineStart + 250L)
                )
            )
        }

        if (parsedLines.isEmpty()) return null

        val hasTranslation = parsedLines.any { it.sub.isNotBlank() }
        val finalized = parsedLines.mapIndexed { idx, line ->
            val nextStart = parsedLines.getOrNull(idx + 1)?.timeMs
            val displayEnd = when {
                nextStart != null && nextStart > line.timeMs -> maxOf(line.singEndTimeMs, minOf(nextStart, line.singEndTimeMs + 4000L))
                durationMs > line.timeMs -> minOf(durationMs, line.singEndTimeMs + 3000L)
                else -> line.singEndTimeMs + 2000L
            }
            val safeSingEnd = if (nextStart != null && nextStart > line.timeMs) {
                minOf(line.singEndTimeMs, nextStart)
            } else {
                line.singEndTimeMs
            }
            line.copy(
                endTimeMs = displayEnd.coerceAtLeast(safeSingEnd),
                singEndTimeMs = safeSingEnd.coerceAtLeast(line.timeMs + 250L)
            )
        }

        val sourceLabel = if (hasTranslation) "酷狗逐字双语 (KRC)" else "酷狗逐字词库 (KRC)"
        return TimedLyricTrack(
            trackKey = trackKey,
            title = title,
            artist = artist,
            source = sourceLabel,
            lines = finalized
        )
    }

    fun parseCombined(
        trackKey: String,
        title: String,
        artist: String,
        source: String,
        mainLrc: String?,
        transLrc: String? = null,
        yrcLrc: String? = null,
        durationMs: Long = 0L
    ): TimedLyricTrack? {
        val mainEntries = when {
            !yrcLrc.isNullOrBlank() -> {
                val parsedYrc = parseYrcEntries(yrcLrc)
                if (parsedYrc.isNotEmpty()) parsedYrc else parseLrcEntries(mainLrc.orEmpty())
            }
            !mainLrc.isNullOrBlank() -> parseLrcEntries(mainLrc)
            else -> emptyList()
        }
        if (mainEntries.isEmpty()) return null

        val transEntries = if (!transLrc.isNullOrBlank()) {
            parseLrcEntries(transLrc).filter { !it.isExplicitEndMarker }
        } else {
            emptyList()
        }

        // Convert explicit empty timestamp lines into endTimeMs boundaries for the preceding line
        val contentEntries = mutableListOf<RawEntry>()
        for (entry in mainEntries) {
            if (entry.isExplicitEndMarker) {
                val prevIdx = contentEntries.lastIndex
                if (prevIdx >= 0 && contentEntries[prevIdx].endTimeMs <= contentEntries[prevIdx].timeMs &&
                    entry.timeMs > contentEntries[prevIdx].timeMs
                ) {
                    val prev = contentEntries[prevIdx]
                    contentEntries[prevIdx] = prev.copy(
                        endTimeMs = entry.timeMs,
                        singEndTimeMs = entry.timeMs
                    )
                }
            } else {
                contentEntries.add(entry)
            }
        }
        if (contentEntries.isEmpty()) return null

        // Group entries sharing identical timestamps (embedded bilingual LRC)
        val groupedMain = mutableListOf<LyricLine>()
        var i = 0
        while (i < contentEntries.size) {
            val cur = contentEntries[i]
            val inlineSplit = splitBilingualInline(cur.text)
            if (transEntries.isEmpty() &&
                inlineSplit.second.isEmpty() &&
                i + 1 < contentEntries.size &&
                abs(contentEntries[i + 1].timeMs - cur.timeMs) <= 40L &&
                contentEntries[i + 1].text != cur.text
            ) {
                groupedMain.add(
                    LyricLine(
                        timeMs = cur.timeMs,
                        endTimeMs = cur.endTimeMs,
                        main = cur.text,
                        sub = contentEntries[i + 1].text,
                        words = cur.words,
                        singEndTimeMs = cur.singEndTimeMs
                    )
                )
                i += 2
            } else {
                groupedMain.add(
                    LyricLine(
                        timeMs = cur.timeMs,
                        endTimeMs = cur.endTimeMs,
                        main = inlineSplit.first,
                        sub = inlineSplit.second,
                        words = cur.words,
                        singEndTimeMs = cur.singEndTimeMs
                    )
                )
                i += 1
            }
        }

        // Pair separate translation LRC entries within ±350ms tolerance
        val merged = if (transEntries.isNotEmpty()) {
            groupedMain.map { line ->
                if (line.sub.isNotEmpty()) {
                    line
                } else {
                    val bestTrans = findClosestTranslation(line.timeMs, transEntries)
                    if (bestTrans != null) line.copy(sub = bestTrans) else line
                }
            }
        } else {
            groupedMain
        }

        // Finalize display endTimeMs AND vocal singEndTimeMs (preventing interludes from stretching vocal scroll!)
        val finalized = merged.mapIndexed { idx, line ->
            val nextStart = merged.getOrNull(idx + 1)?.timeMs
            val naturalEnd = when {
                line.endTimeMs > line.timeMs -> {
                    if (nextStart != null && nextStart > line.timeMs) minOf(line.endTimeMs, nextStart) else line.endTimeMs
                }
                nextStart != null && nextStart > line.timeMs -> nextStart
                durationMs > line.timeMs -> minOf(durationMs, line.timeMs + 8000L)
                else -> line.timeMs + 5000L
            }.coerceAtLeast(line.timeMs + 400L)

            val computedSingEnd = when {
                // Word-by-word YRC: exact vocal end millisecond!
                line.words.isNotEmpty() -> {
                    val lastWordEnd = line.words.last().let { it.startMs + it.durationMs }
                    minOf(lastWordEnd, naturalEnd).coerceAtLeast(line.timeMs + 300L)
                }
                // Explicit empty-line end marker was present in LRC
                line.singEndTimeMs > line.timeMs -> {
                    minOf(line.singEndTimeMs, naturalEnd).coerceAtLeast(line.timeMs + 300L)
                }
                // Plain LRC without end marker: cap vocal singing duration so long instrumental gaps
                // don't stretch a short line's karaoke/scroll into slow motion!
                else -> {
                    val gapMs = naturalEnd - line.timeMs
                    val estSingMs = estimateVocalDurationMs(line.main)
                    // Leave room for sustained vowels. Only cap a gap that exceeds both the
                    // relative and absolute margin; explicit markers and words take precedence.
                    val naturalSingMs = (gapMs * 0.90f).toLong().coerceAtLeast(400L)
                    val interludeThreshold = maxOf((estSingMs * 1.6f).toLong(), estSingMs + 2800L)
                    val effectiveSingMs = if (gapMs > interludeThreshold) {
                        minOf(naturalSingMs, (estSingMs * 1.35f).toLong(), 8500L)
                    } else naturalSingMs
                    (line.timeMs + effectiveSingMs).coerceAtMost(naturalEnd)
                }
            }

            line.copy(
                endTimeMs = naturalEnd,
                singEndTimeMs = computedSingEnd.coerceAtLeast(line.timeMs + 300L)
            )
        }.filter { it.main.isNotBlank() }

        if (finalized.isEmpty()) return null
        return TimedLyricTrack(
            trackKey = trackKey,
            title = title,
            artist = artist,
            source = source,
            lines = finalized
        )
    }

    /**
     * Estimates realistic vocal singing duration in milliseconds for plain line-level LRC
     * when no word-by-word timing or explicit empty end-line marker is present.
     */
    fun estimateVocalDurationMs(text: String): Long {
        if (text.isBlank()) return 2000L
        var cjkCount = 0
        var latinWordCount = 0
        var inLatinWord = false
        for (ch in text) {
            val code = ch.code
            val isCjk = (code in 0x4E00..0x9FFF) || (code in 0x3040..0x30FF) || (code in 0xAC00..0xD7AF)
            if (isCjk) {
                cjkCount++
                inLatinWord = false
            } else if (ch.isLetterOrDigit()) {
                if (!inLatinWord) {
                    latinWordCount++
                    inLatinWord = true
                }
            } else {
                inLatinWord = false
            }
        }
        val estimated = (cjkCount * 245L) + (latinWordCount * 300L) + 450L
        return estimated.coerceIn(1200L, 6800L)
    }

    fun splitBilingualInline(raw: String): Pair<String, String> {
        val cleaned = stripInlineTimeTags(raw)
        if (cleaned.contains('\n')) {
            val parts = cleaned.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size >= 2) {
                return parts[0] to parts[1]
            }
            return (parts.firstOrNull().orEmpty()) to ""
        }
        return cleaned to ""
    }

    fun stripInlineTimeTags(raw: String): String {
        val noBracket = TIME_TAG_REGEX.replace(raw, "")
        return ENHANCED_TIME_TAG_REGEX.replace(noBracket, "").trim()
    }

    private fun parseClockTagMs(minStr: String, secStr: String, fracStr: String, offsetMs: Long): Long? {
        val min = minStr.toLongOrNull() ?: return null
        val sec = secStr.toLongOrNull() ?: return null
        val ms = when (fracStr.length) {
            0 -> 0L
            1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
            2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
            else -> (fracStr.take(3).toLongOrNull() ?: 0L)
        }
        return (min * 60_000L + sec * 1_000L + ms - offsetMs).coerceAtLeast(0L)
    }

    /**
     * Parses Enhanced LRC word tags (`<mm:ss.xxx>word<mm:ss.xxx>...`) into clean text + WordTimings,
     * stripping all `<...>` tags even if empty or out-of-order.
     */
    private fun parseEnhancedBody(
        rawBody: String,
        lineStartMs: Long,
        offsetMs: Long
    ): Pair<String, List<WordTiming>> {
        val tagMatches = ENHANCED_TIME_TAG_REGEX.findAll(rawBody).toList()
        if (tagMatches.isEmpty()) {
            return rawBody.trim() to emptyList()
        }

        val parsedTags = tagMatches.mapNotNull { m ->
            val ts = parseClockTagMs(m.groupValues[1], m.groupValues[2], m.groupValues[3], offsetMs)
            if (ts != null) m to ts else null
        }
        if (parsedTags.isEmpty()) {
            return ENHANCED_TIME_TAG_REGEX.replace(rawBody, "").trim() to emptyList()
        }

        val words = mutableListOf<WordTiming>()
        val rawConcat = StringBuilder()

        val prefix = rawBody.substring(0, parsedTags.first().first.range.first)
        if (prefix.isNotEmpty()) {
            val dur = (parsedTags.first().second - lineStartMs).coerceIn(80L, 4000L)
            words.add(WordTiming(lineStartMs, dur, prefix))
            rawConcat.append(prefix)
        }

        for (i in parsedTags.indices) {
            val (match, startTs) = parsedTags[i]
            val segStart = match.range.last + 1
            val segEnd = parsedTags.getOrNull(i + 1)?.first?.range?.first ?: rawBody.length
            if (segEnd <= segStart) continue

            val chunk = rawBody.substring(segStart, segEnd)
            if (chunk.isEmpty()) continue

            val nextTs = parsedTags.getOrNull(i + 1)?.second
            val durMs = if (nextTs != null) {
                (nextTs - startTs).coerceAtLeast(30L)
            } else {
                (chunk.length * 260L).coerceIn(220L, 1200L)
            }
            words.add(WordTiming(startTs, durMs, chunk))
            rawConcat.append(chunk)
        }

        val rawFull = rawConcat.toString()
        val cleanText = rawFull.trim()
        val alignedWords = alignWordsToTrimmedText(words, rawFull)
        return cleanText to alignedWords
    }

    private fun parseLrcEntries(rawLrc: String): List<RawEntry> {
        var offsetMs = 0L
        OFFSET_TAG_REGEX.find(rawLrc)?.let { m ->
            offsetMs = m.groupValues[1].toLongOrNull() ?: 0L
        }

        val entries = mutableListOf<RawEntry>()
        for (rawLine in rawLrc.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("{")) continue

            val matches = TIME_TAG_REGEX.findAll(line).toList()
            if (matches.isEmpty()) continue

            val rawBody = TIME_TAG_REGEX.replace(line, "").trim()
            val plainCheck = ENHANCED_TIME_TAG_REGEX.replace(rawBody, "").trim()
            val simpCheck = ChineseScriptNormalizer.toSimplified(plainCheck)
            val isMarker = plainCheck.isEmpty() ||
                plainCheck == "//" ||
                simpCheck == "纯音乐，请欣赏" ||
                simpCheck == "纯音乐,请欣赏" ||
                simpCheck == "纯音乐请欣赏"

            for (m in matches) {
                val ts = parseClockTagMs(
                    m.groupValues[1],
                    m.groupValues[2],
                    m.groupValues[3],
                    offsetMs
                ) ?: continue

                if (isMarker) {
                    entries.add(
                        RawEntry(
                            timeMs = ts,
                            text = "",
                            isExplicitEndMarker = true
                        )
                    )
                } else {
                    val (cleanText, enhancedWords) = parseEnhancedBody(rawBody, ts, offsetMs)
                    val shiftedWords = if (enhancedWords.isNotEmpty() && matches.size > 1) {
                        val baseStart = enhancedWords.first().startMs
                        if (abs(ts - baseStart) > 2000L) {
                            val delta = ts - baseStart
                            enhancedWords.map { w -> w.copy(startMs = (w.startMs + delta).coerceAtLeast(0L)) }
                        } else {
                            enhancedWords
                        }
                    } else {
                        enhancedWords
                    }
                    val singEnd = shiftedWords.lastOrNull()?.let { it.startMs + it.durationMs } ?: -1L
                    entries.add(
                        RawEntry(
                            timeMs = ts,
                            singEndTimeMs = singEnd,
                            text = cleanText,
                            words = shiftedWords,
                            isExplicitEndMarker = false
                        )
                    )
                }
            }
        }
        return entries.sortedBy { it.timeMs }
    }

    private fun parseYrcEntries(rawYrc: String): List<RawEntry> {
        val entries = mutableListOf<RawEntry>()
        for (rawLine in rawYrc.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("{")) continue
            val m = YRC_LINE_REGEX.matchEntire(line) ?: continue
            val lineStart = m.groupValues[1].toLongOrNull() ?: continue
            val lineDur = m.groupValues[2].toLongOrNull() ?: 4000L
            val body = m.groupValues[3]

            val words = mutableListOf<WordTiming>()
            val sb = StringBuilder()
            for (wm in YRC_WORD_REGEX.findAll(body)) {
                val ws = wm.groupValues[1].toLongOrNull() ?: lineStart
                val wd = wm.groupValues[2].toLongOrNull() ?: 200L
                val wt = wm.groupValues[3]
                if (wt.isNotEmpty()) {
                    words.add(WordTiming(ws, wd.coerceAtLeast(20L), wt))
                    sb.append(wt)
                }
            }
            val rawFull = sb.toString()
            val fullText = rawFull.trim()
            if (fullText.isEmpty() || fullText == "//") continue
            val alignedWords = alignWordsToTrimmedText(words, rawFull)
            val exactSingEnd = alignedWords.lastOrNull()?.let { it.startMs + it.durationMs } ?: (lineStart + lineDur)
            entries.add(
                RawEntry(
                    timeMs = lineStart,
                    endTimeMs = lineStart + lineDur,
                    singEndTimeMs = exactSingEnd,
                    text = fullText,
                    words = alignedWords
                )
            )
        }
        return entries.sortedBy { it.timeMs }
    }

    private fun alignWordsToTrimmedText(words: List<WordTiming>, rawFull: String): List<WordTiming> {
        if (words.isEmpty()) return emptyList()
        var startTrim = 0
        while (startTrim < rawFull.length && rawFull[startTrim].isWhitespace()) startTrim++
        var endTrim = rawFull.length
        while (endTrim > startTrim && rawFull[endTrim - 1].isWhitespace()) endTrim--
        if (startTrim == 0 && endTrim == rawFull.length) return words

        val out = mutableListOf<WordTiming>()
        var pos = 0
        for (w in words) {
            val wStart = pos
            val wEnd = pos + w.text.length
            pos = wEnd
            val clipStart = maxOf(wStart, startTrim)
            val clipEnd = minOf(wEnd, endTrim)
            if (clipEnd > clipStart) {
                val sub = w.text.substring(clipStart - wStart, clipEnd - wStart)
                out.add(w.copy(text = sub))
            }
        }
        return out
    }

    private fun parseKrcLanguageTranslations(b64: String, out: MutableList<String>) {
        try {
            val decodedBytes = decodeBase64Flexible(b64) ?: return
            val json = JSONObject(String(decodedBytes, Charsets.UTF_8))
            val contentArr = json.optJSONArray("content") ?: return
            for (i in 0 until contentArr.length()) {
                val item = contentArr.optJSONObject(i) ?: continue
                // type == 1 is line-level Chinese translation; type == 0 is syllable romanization
                if (item.optInt("type", -1) != 1) continue
                val linesArr = item.optJSONArray("lyricContent") ?: continue
                out.clear()
                for (j in 0 until linesArr.length()) {
                    val lineTokens = linesArr.optJSONArray(j)
                    val joined = buildString {
                        if (lineTokens != null) {
                            for (k in 0 until lineTokens.length()) {
                                append(lineTokens.optString(k))
                            }
                        }
                    }.trim()
                    out.add(joined)
                }
                return
            }
        } catch (_: Throwable) {
        }
    }

    private fun isTranslationCreditBoilerplate(s: String): Boolean {
        if (s.isEmpty()) return false
        val simp = ChineseScriptNormalizer.toSimplified(s)
        return simp.contains("翻译由") || simp.contains("大模型提供") || simp.startsWith("翻译：") || simp.startsWith("翻译:")
    }

    private fun decodeBase64Flexible(b64: String): ByteArray? {
        return try {
            java.util.Base64.getMimeDecoder().decode(b64)
        } catch (_: Throwable) {
            null
        }
    }

    private fun findClosestTranslation(targetMs: Long, trans: List<RawEntry>): String? {
        var lo = 0
        var hi = trans.lastIndex
        var bestIdx = -1
        var bestDiff = Long.MAX_VALUE
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val diff = trans[mid].timeMs - targetMs
            val absDiff = abs(diff)
            if (absDiff < bestDiff) {
                bestDiff = absDiff
                bestIdx = mid
            }
            if (diff < 0) lo = mid + 1 else hi = mid - 1
        }
        if (bestIdx >= 0 && bestDiff <= 350L) {
            return trans[bestIdx].text
        }
        return null
    }
}
