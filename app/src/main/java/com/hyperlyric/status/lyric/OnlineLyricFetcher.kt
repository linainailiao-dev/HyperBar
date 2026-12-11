package com.hyperlyric.status.lyric

import com.hyperlyric.status.model.TimedLyricTrack
import com.hyperlyric.status.model.TrackMetadata
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Platform-aware multi-source bilingual & word-by-word lyric fetcher:
 * - Respects the actual playing music app (NetEase / QQ Music / Kugou) so the primary timeline
 *   matches the exact audio master (0ms platform offset).
 * - When the playing platform only returns line-level LRC, fetches Kugou KRC (strict artist & duration match)
 *   and mathematically aligns Kugou KRC onto the official platform timeline via median delta verification,
 *   rejecting any mismatched cut/cover/live version automatically.
 */
class OnlineLyricFetcher {

    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(7, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun fetchBilingualLyric(metadata: TrackMetadata): TimedLyricTrack? {
        val rawTitle = metadata.title.trim()
        if (rawTitle.isEmpty()) return null
        val cleanedTitle = cleanSongTitle(rawTitle)
        val artist = metadata.artist.trim()
        val pkg = metadata.packageName.lowercase()

        return when {
            pkg.contains("netease") -> fetchForNeteasePlayer(metadata, rawTitle, cleanedTitle, artist)
            pkg.contains("qqmusic") -> fetchForQqPlayer(metadata, rawTitle, cleanedTitle, artist)
            pkg.contains("kugou") -> fetchForKugouPlayer(metadata, rawTitle, cleanedTitle, artist)
            else -> fetchForGenericPlayer(metadata, rawTitle, cleanedTitle, artist)
        }
    }

    private fun fetchForNeteasePlayer(
        metadata: TrackMetadata,
        rawTitle: String,
        cleanedTitle: String,
        artist: String
    ): TimedLyricTrack? {
        // 1. Official NetEase timeline first (0ms mastering offset!)
        val netease = fetchFromNeteaseWithFallback(metadata, rawTitle, cleanedTitle, artist)
        if (netease != null && netease.lines.any { it.hasWordTimings }) {
            return netease
        }

        // 2. Try Kugou KRC and mathematically align onto NetEase's exact timeline.
        // When we already have NetEase's official reference track, allow up to 12s outro/intro
        // duration difference because alignWordTrackToReference() strictly verifies line-by-line tempo!
        val kugouMaxDiff = if (netease != null) 12_000L else 2500L
        val kugou = fetchFromKugouWithFallback(metadata, rawTitle, cleanedTitle, artist, maxDurationDiffMs = kugouMaxDiff)
        if (netease != null && kugou != null) {
            LyricMatcher.alignWordTrackToReference(kugou, netease)?.let { return it }
            // KRC did NOT align cleanly to NetEase's audio -> keep NetEase's exact 0ms bilingual LRC!
            return netease
        }
        if (netease != null) return netease
        if (kugou != null) return kugou

        return fetchFromQqWithFallback(metadata, rawTitle, cleanedTitle, artist)
            ?: fetchFromLrclib(metadata, cleanedTitle.ifEmpty { rawTitle }, artist)
    }

    private fun fetchForQqPlayer(
        metadata: TrackMetadata,
        rawTitle: String,
        cleanedTitle: String,
        artist: String
    ): TimedLyricTrack? {
        // 1. Official QQ Music timeline first (0ms mastering offset!)
        val qq = fetchFromQqWithFallback(metadata, rawTitle, cleanedTitle, artist)
        // 2. Try Kugou KRC and align onto QQ's exact official timeline (allow up to 12s outro silence
        // difference when QQ reference is available to mathematically verify line-by-line alignment)
        val kugouMaxDiff = if (qq != null) 12_000L else 2500L
        val kugou = fetchFromKugouWithFallback(metadata, rawTitle, cleanedTitle, artist, maxDurationDiffMs = kugouMaxDiff)
        if (qq != null && kugou != null) {
            LyricMatcher.alignWordTrackToReference(kugou, qq)?.let { return it }
            return qq
        }
        if (qq != null) return qq

        // 3. Fallback NetEase (prefer aligned KRC or NetEase YRC)
        val netease = fetchFromNeteaseWithFallback(metadata, rawTitle, cleanedTitle, artist)
        if (netease != null && kugou != null && !netease.lines.any { it.hasWordTimings }) {
            LyricMatcher.alignWordTrackToReference(kugou, netease)?.let { return it }
        }
        return chooseBestTrack(netease, kugou)
            ?: fetchFromLrclib(metadata, cleanedTitle.ifEmpty { rawTitle }, artist)
    }

    private fun fetchForKugouPlayer(
        metadata: TrackMetadata,
        rawTitle: String,
        cleanedTitle: String,
        artist: String
    ): TimedLyricTrack? {
        val kugou = fetchFromKugouWithFallback(metadata, rawTitle, cleanedTitle, artist, maxDurationDiffMs = 3000L)
        if (kugou != null) return kugou
        return fetchFromNeteaseWithFallback(metadata, rawTitle, cleanedTitle, artist)
            ?: fetchFromQqWithFallback(metadata, rawTitle, cleanedTitle, artist)
            ?: fetchFromLrclib(metadata, cleanedTitle.ifEmpty { rawTitle }, artist)
    }

    private fun fetchForGenericPlayer(
        metadata: TrackMetadata,
        rawTitle: String,
        cleanedTitle: String,
        artist: String
    ): TimedLyricTrack? {
        val netease = fetchFromNeteaseWithFallback(metadata, rawTitle, cleanedTitle, artist)
        if (netease != null && netease.lines.any { it.hasWordTimings }) {
            return netease
        }

        val kugouMaxDiff = if (netease != null) 12_000L else 2200L
        val kugou = fetchFromKugouWithFallback(metadata, rawTitle, cleanedTitle, artist, maxDurationDiffMs = kugouMaxDiff)
        if (netease != null && kugou != null) {
            LyricMatcher.alignWordTrackToReference(kugou, netease)?.let { return it }
            return netease
        }
        if (netease != null) return netease
        if (kugou != null) return kugou

        return fetchFromQqWithFallback(metadata, rawTitle, cleanedTitle, artist)
            ?: fetchFromLrclib(metadata, cleanedTitle.ifEmpty { rawTitle }, artist)
    }

    private fun fetchFromKugouWithFallback(
        metadata: TrackMetadata,
        rawTitle: String,
        cleanedTitle: String,
        artist: String,
        maxDurationDiffMs: Long
    ): TimedLyricTrack? =
        fetchFromKugouKrc(metadata, rawTitle, artist, maxDurationDiffMs)
            ?: if (cleanedTitle != rawTitle && cleanedTitle.isNotEmpty()) {
                fetchFromKugouKrc(metadata, cleanedTitle, artist, maxDurationDiffMs)
            } else {
                null
            }

    private fun fetchFromNeteaseWithFallback(
        metadata: TrackMetadata,
        rawTitle: String,
        cleanedTitle: String,
        artist: String
    ): TimedLyricTrack? =
        fetchFromNetease(metadata, rawTitle, artist)
            ?: if (cleanedTitle != rawTitle && cleanedTitle.isNotEmpty()) {
                fetchFromNetease(metadata, cleanedTitle, artist)
            } else {
                null
            }

    private fun fetchFromQqWithFallback(
        metadata: TrackMetadata,
        rawTitle: String,
        cleanedTitle: String,
        artist: String
    ): TimedLyricTrack? =
        fetchFromQqMusic(metadata, rawTitle, artist)
            ?: if (cleanedTitle != rawTitle && cleanedTitle.isNotEmpty()) {
                fetchFromQqMusic(metadata, cleanedTitle, artist)
            } else {
                null
            }

    private fun chooseBestTrack(a: TimedLyricTrack?, b: TimedLyricTrack?): TimedLyricTrack? {
        if (a == null) return b
        if (b == null) return a
        return if (scoreTrackQuality(a) >= scoreTrackQuality(b)) a else b
    }

    private fun scoreTrackQuality(track: TimedLyricTrack): Int {
        var score = 0
        if (track.lines.any { it.hasWordTimings }) score += 100
        if (track.lines.any { it.sub.isNotBlank() }) score += 60
        score += minOf(track.lines.size, 40)
        return score
    }

    /**
     * Scores a search candidate strictly on title, artist, duration proximity, and cover/remix mismatch.
     */
    private fun scoreCandidate(
        targetTitle: String,
        targetArtist: String,
        targetDurMs: Long,
        candTitle: String,
        candArtist: String,
        candDurMs: Long,
        rankBonus: Int
    ): Int {
        val normTargetTitle = LyricMatcher.normalize(targetTitle)
        val normTargetArtist = LyricMatcher.normalize(targetArtist)
        val normCandTitle = LyricMatcher.normalize(candTitle)
        val normCandArtist = LyricMatcher.normalize(candArtist)

        var score = rankBonus
        if (normCandTitle == normTargetTitle) score += 70
        else if (normCandTitle.contains(normTargetTitle) || normTargetTitle.contains(normCandTitle)) score += 35
        else score -= 40

        if (normTargetArtist.isNotEmpty()) {
            val artistMatched = normCandArtist.contains(normTargetArtist) ||
                normTargetArtist.contains(normCandArtist) ||
                anyArtistTokenMatches(targetArtist, candArtist)
            if (artistMatched) {
                score += 55
            } else {
                // Strongly penalize covers / compilations ("日韩群星", "群星", etc.)
                score -= 55
            }
        }

        // Penalize mismatched Live / DJ / Remix / 伴奏 versions if target title isn't one
        val targetVariant = hasVariantKeyword(targetTitle)
        val candVariant = hasVariantKeyword(candTitle)
        if (candVariant && !targetVariant) {
            score -= 50
        }

        if (targetDurMs > 0L && candDurMs > 0L) {
            val diff = abs(candDurMs - targetDurMs)
            when {
                diff <= 1000L -> score += 65
                diff <= 2500L -> score += 35
                diff <= 5000L -> score += 5
                diff <= 12000L -> score -= 25
                else -> score -= 110
            }
        }
        return score
    }

    private fun anyArtistTokenMatches(a: String, b: String): Boolean {
        val tokensA = a.split('/', ',', '、', '&', ';').map { LyricMatcher.normalize(it) }.filter { it.length >= 2 }
        val tokensB = b.split('/', ',', '、', '&', ';').map { LyricMatcher.normalize(it) }.filter { it.length >= 2 }
        for (ta in tokensA) {
            for (tb in tokensB) {
                if (ta == tb || ta.contains(tb) || tb.contains(ta)) return true
            }
        }
        return false
    }

    private fun hasVariantKeyword(title: String): Boolean {
        val lower = title.lowercase()
        return lower.contains("live") ||
            lower.contains("dj") ||
            lower.contains("remix") ||
            lower.contains("伴奏") ||
            lower.contains("纯音乐") ||
            lower.contains("翻唱") ||
            lower.contains("cover") ||
            lower.contains("合唱版")
    }

    private fun fetchFromKugouKrc(
        metadata: TrackMetadata,
        titleQuery: String,
        artistQuery: String,
        maxDurationDiffMs: Long
    ): TimedLyricTrack? {
        return try {
            val keyword = if (artistQuery.isNotEmpty()) "$titleQuery $artistQuery" else titleQuery
            val searchBuilder = "http://lyrics.kugou.com/search".toHttpUrl().newBuilder()
                .addQueryParameter("ver", "1")
                .addQueryParameter("man", "yes")
                .addQueryParameter("client", "mobi")
                .addQueryParameter("keyword", keyword)
            if (metadata.durationMs > 0L) {
                searchBuilder.addQueryParameter("duration", metadata.durationMs.toString())
            }

            val directCandidates = executeGet(searchBuilder.build().toString())
                ?.let { JSONObject(it).optJSONArray("candidates") }

            var bestPair = pickBestKugouCandidate(
                candidates = directCandidates,
                titleQuery = titleQuery,
                artistQuery = artistQuery,
                targetDurMs = metadata.durationMs,
                maxDurationDiffMs = maxDurationDiffMs
            )

            // Fallback when keyword-only search returns empty OR none pass the duration/artist guard:
            // resolve exact song FileHash via song_search_v2 and query candidates by hash.
            if (bestPair == null) {
                val hashCandidates = fetchKugouCandidatesBySongHash(
                    titleQuery = titleQuery,
                    artistQuery = artistQuery,
                    targetDurMs = metadata.durationMs,
                    maxDurationDiffMs = maxDurationDiffMs
                )
                bestPair = pickBestKugouCandidate(
                    candidates = hashCandidates,
                    titleQuery = titleQuery,
                    artistQuery = artistQuery,
                    targetDurMs = metadata.durationMs,
                    maxDurationDiffMs = maxDurationDiffMs
                )
            }
            val (bestId, bestKey) = bestPair ?: return null

            val dlUrl = "http://lyrics.kugou.com/download".toHttpUrl().newBuilder()
                .addQueryParameter("ver", "1")
                .addQueryParameter("client", "pc")
                .addQueryParameter("id", bestId)
                .addQueryParameter("accesskey", bestKey)
                .addQueryParameter("fmt", "krc")
                .addQueryParameter("charset", "utf8")
                .build()

            val dlBody = executeGet(dlUrl.toString()) ?: return null
            val b64 = JSONObject(dlBody).optString("content")
            if (b64.isBlank()) return null

            val krcText = LrcParser.decryptKrcBase64(b64) ?: return null
            LrcParser.parseKrc(
                trackKey = metadata.stableKey,
                title = metadata.title,
                artist = metadata.artist,
                rawKrc = krcText,
                durationMs = metadata.durationMs
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun pickBestKugouCandidate(
        candidates: JSONArray?,
        titleQuery: String,
        artistQuery: String,
        targetDurMs: Long,
        maxDurationDiffMs: Long
    ): Pair<String, String>? {
        if (candidates == null || candidates.length() == 0) return null
        var bestId = ""
        var bestKey = ""
        var bestScore = Int.MIN_VALUE

        val maxCheck = minOf(candidates.length(), 10)
        for (i in 0 until maxCheck) {
            val cand = candidates.optJSONObject(i) ?: continue
            val id = cand.optString("id")
            val accessKey = cand.optString("accesskey")
            if (id.isBlank() || accessKey.isBlank()) continue

            val song = cand.optString("song")
            val singer = cand.optString("singer")
            val dur = cand.optLong("duration", 0L)
            val kugouScore = cand.optInt("score", 0)

            // Hard duration guard when player reported real song duration
            if (targetDurMs > 0L && dur > 0L && abs(dur - targetDurMs) > maxDurationDiffMs) {
                continue
            }

            val score = scoreCandidate(
                targetTitle = titleQuery,
                targetArtist = artistQuery,
                targetDurMs = targetDurMs,
                candTitle = song,
                candArtist = singer,
                candDurMs = dur,
                rankBonus = (kugouScore / 4)
            )

            if (score > bestScore) {
                bestScore = score
                bestId = id
                bestKey = accessKey
            }
        }
        return if (bestId.isNotBlank() && bestScore >= 20) bestId to bestKey else null
    }

    private fun fetchKugouCandidatesBySongHash(
        titleQuery: String,
        artistQuery: String,
        targetDurMs: Long,
        maxDurationDiffMs: Long
    ): JSONArray? {
        return try {
            val keyword = if (artistQuery.isNotEmpty()) "$titleQuery $artistQuery" else titleQuery
            val songSearchUrl = "https://songsearch.kugou.com/song_search_v2".toHttpUrl().newBuilder()
                .addQueryParameter("keyword", keyword)
                .addQueryParameter("page", "1")
                .addQueryParameter("pagesize", "8")
                .addQueryParameter("platform", "WebFilter")
                .build()
            val body = executeGet(songSearchUrl.toString()) ?: return null
            val lists = JSONObject(body).optJSONObject("data")?.optJSONArray("lists") ?: return null

            var bestHash = ""
            var bestDurMs = 0L
            var bestScore = Int.MIN_VALUE

            for (i in 0 until minOf(lists.length(), 8)) {
                val item = lists.optJSONObject(i) ?: continue
                val hash = item.optString("FileHash").ifBlank { item.optString("HQFileHash") }
                if (hash.isBlank()) continue
                val sName = item.optString("SongName")
                val sArtist = item.optString("SingerName")
                val sDurMs = item.optLong("Duration", 0L) * 1000L

                if (targetDurMs > 0L && sDurMs > 0L && abs(sDurMs - targetDurMs) > maxDurationDiffMs) {
                    continue
                }

                val score = scoreCandidate(
                    targetTitle = titleQuery,
                    targetArtist = artistQuery,
                    targetDurMs = targetDurMs,
                    candTitle = sName,
                    candArtist = sArtist,
                    candDurMs = sDurMs,
                    rankBonus = (8 - i) * 2
                )
                if (score > bestScore) {
                    bestScore = score
                    bestHash = hash
                    bestDurMs = sDurMs
                }
            }

            if (bestHash.isBlank() || bestScore < 10) return null

            val hashUrl = "http://lyrics.kugou.com/search".toHttpUrl().newBuilder()
                .addQueryParameter("ver", "1")
                .addQueryParameter("man", "yes")
                .addQueryParameter("client", "mobi")
                .addQueryParameter("hash", bestHash)
            if (bestDurMs > 0L) {
                hashUrl.addQueryParameter("duration", bestDurMs.toString())
            }
            val resBody = executeGet(hashUrl.build().toString()) ?: return null
            JSONObject(resBody).optJSONArray("candidates")
        } catch (_: Throwable) {
            null
        }
    }

    private fun fetchFromQqMusic(
        metadata: TrackMetadata,
        titleQuery: String,
        artistQuery: String
    ): TimedLyricTrack? {
        return try {
            val query = if (artistQuery.isNotEmpty()) "$titleQuery $artistQuery" else titleQuery
            val list = searchQqViaClientCp(query)?.takeIf { it.length() > 0 }
                ?: searchQqViaMusicu(query)
                ?: return null
            if (list.length() == 0) return null

            var bestMid = ""
            var bestScore = Int.MIN_VALUE

            for (i in 0 until list.length()) {
                val song = list.optJSONObject(i) ?: continue
                val mid = song.optString("songmid").ifBlank { song.optString("mid") }
                if (mid.isBlank()) continue
                val sName = song.optString("songname").ifBlank { song.optString("name") }
                val sDurMs = song.optLong("interval", 0L) * 1000L
                val singers = song.optJSONArray("singer")
                val artistNames = buildString {
                    if (singers != null) {
                        for (j in 0 until singers.length()) {
                            append(singers.optJSONObject(j)?.optString("name").orEmpty())
                            append(' ')
                        }
                    }
                }
                val score = scoreCandidate(
                    targetTitle = titleQuery,
                    targetArtist = artistQuery,
                    targetDurMs = metadata.durationMs,
                    candTitle = sName,
                    candArtist = artistNames,
                    candDurMs = sDurMs,
                    rankBonus = (8 - i) * 2
                )
                if (score > bestScore) {
                    bestScore = score
                    bestMid = mid
                }
            }

            if (bestMid.isBlank() || bestScore < 10) return null

            val lyricReq = JSONObject().apply {
                put("comm", JSONObject().apply {
                    put("ct", "19")
                    put("cv", "1859")
                    put("uin", "0")
                })
                put("req", JSONObject().apply {
                    put("module", "music.musichallSong.PlayLyricInfo")
                    put("method", "GetPlayLyricInfo")
                    put("param", JSONObject().apply {
                        put("songMID", bestMid)
                        put("trans", 1)
                        put("roma", 0)
                        put("qrc", 0)
                    })
                })
            }

            val lyricBody = executePostJson(
                "https://u.y.qq.com/cgi-bin/musicu.fcg",
                lyricReq.toString(),
                referer = "https://y.qq.com/"
            ) ?: return null

            val data = JSONObject(lyricBody).optJSONObject("req")?.optJSONObject("data") ?: return null
            val lrcB64 = data.optString("lyric")
            if (lrcB64.isBlank()) return null
            val lrc = unescapeCommonHtmlEntities(String(Base64.getMimeDecoder().decode(lrcB64), Charsets.UTF_8))
            val transB64 = data.optString("trans")
            val trans = if (transB64.isNotBlank()) {
                unescapeCommonHtmlEntities(String(Base64.getMimeDecoder().decode(transB64), Charsets.UTF_8))
            } else {
                null
            }

            val sourceLabel = if (!trans.isNullOrBlank()) "QQ官方双语词库" else "QQ官方词库"
            LrcParser.parseCombined(
                trackKey = metadata.stableKey,
                title = metadata.title,
                artist = metadata.artist,
                source = sourceLabel,
                mainLrc = lrc,
                transLrc = trans,
                durationMs = metadata.durationMs
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun searchQqViaClientCp(query: String): JSONArray? {
        return try {
            val url = "https://c.y.qq.com/soso/fcgi-bin/client_search_cp".toHttpUrl().newBuilder()
                .addQueryParameter("format", "json")
                .addQueryParameter("p", "1")
                .addQueryParameter("n", "8")
                .addQueryParameter("w", query)
                .addQueryParameter("cr", "1")
                .addQueryParameter("g_tk", "5381")
                .build()
            val raw = executeGet(url.toString(), referer = "https://y.qq.com/") ?: return null
            val jsonStr = unwrapJsonp(raw)
            JSONObject(jsonStr)
                .optJSONObject("data")
                ?.optJSONObject("song")
                ?.optJSONArray("list")
        } catch (_: Throwable) {
            null
        }
    }

    private fun searchQqViaMusicu(query: String): JSONArray? {
        return try {
            val searchReq = JSONObject().apply {
                put("comm", JSONObject().apply {
                    put("ct", "19")
                    put("cv", "1859")
                    put("uin", "0")
                })
                put("req", JSONObject().apply {
                    put("method", "DoSearchForQQMusicDesktop")
                    put("module", "music.search.SearchCgiService")
                    put("param", JSONObject().apply {
                        put("grp", 1)
                        put("num_per_page", 8)
                        put("page_num", 1)
                        put("query", query)
                        put("search_type", 0)
                    })
                })
            }
            val searchBody = executePostJson(
                "https://u.y.qq.com/cgi-bin/musicu.fcg",
                searchReq.toString(),
                referer = "https://y.qq.com/"
            ) ?: return null
            JSONObject(searchBody)
                .optJSONObject("req")
                ?.optJSONObject("data")
                ?.optJSONObject("body")
                ?.optJSONObject("song")
                ?.optJSONArray("list")
        } catch (_: Throwable) {
            null
        }
    }

    private fun unwrapJsonp(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("{")) return trimmed
        val firstBrace = trimmed.indexOf('{')
        val lastBrace = trimmed.lastIndexOf('}')
        return if (firstBrace >= 0 && lastBrace > firstBrace) {
            trimmed.substring(firstBrace, lastBrace + 1)
        } else {
            trimmed
        }
    }

    private fun fetchFromNetease(
        metadata: TrackMetadata,
        titleQuery: String,
        artistQuery: String
    ): TimedLyricTrack? {
        return try {
            val keywords = if (artistQuery.isNotEmpty()) "$titleQuery $artistQuery" else titleQuery
            val searchUrl = "https://music.163.com/api/search/get/web".toHttpUrl().newBuilder()
                .addQueryParameter("s", keywords)
                .addQueryParameter("type", "1")
                .addQueryParameter("limit", "8")
                .addQueryParameter("offset", "0")
                .build()

            val searchBody = executeGet(searchUrl.toString(), referer = "https://music.163.com/") ?: return null
            val root = JSONObject(searchBody)
            val songs = root.optJSONObject("result")?.optJSONArray("songs") ?: return null
            if (songs.length() == 0) return null

            var bestSongId = -1L
            var bestScore = Int.MIN_VALUE

            for (i in 0 until songs.length()) {
                val song = songs.optJSONObject(i) ?: continue
                val id = song.optLong("id", -1L)
                if (id <= 0L) continue

                val sName = song.optString("name")
                val sDur = song.optLong("duration", 0L)
                val artistsArr = song.optJSONArray("artists")
                val artistNames = buildString {
                    if (artistsArr != null) {
                        for (j in 0 until artistsArr.length()) {
                            append(artistsArr.optJSONObject(j)?.optString("name").orEmpty())
                            append(' ')
                        }
                    }
                }

                val score = scoreCandidate(
                    targetTitle = titleQuery,
                    targetArtist = artistQuery,
                    targetDurMs = metadata.durationMs,
                    candTitle = sName,
                    candArtist = artistNames,
                    candDurMs = sDur,
                    rankBonus = (8 - i) * 2
                )

                if (score > bestScore) {
                    bestScore = score
                    bestSongId = id
                }
            }

            if (bestSongId <= 0L || bestScore < 10) return null

            val form = FormBody.Builder()
                .add("id", bestSongId.toString())
                .add("cp", "false")
                .add("tv", "0")
                .add("lv", "0")
                .add("rv", "0")
                .add("kv", "0")
                .add("yv", "0")
                .add("ytv", "0")
                .add("yrv", "0")
                .build()

            val lyricBody = executePost("https://interface3.music.163.com/api/song/lyric", form, referer = "https://music.163.com/")
                ?: return null
            val lyricJson = JSONObject(lyricBody)
            val lrc = lyricJson.optJSONObject("lrc")?.optString("lyric").orEmpty()
            val yrc = lyricJson.optJSONObject("yrc")?.optString("lyric").orEmpty()
            val ytlrc = lyricJson.optJSONObject("ytlrc")?.optString("lyric").orEmpty()
            val tlyric = lyricJson.optJSONObject("tlyric")?.optString("lyric").orEmpty()

            if (lrc.isBlank() && yrc.isBlank()) return null

            val chosenTrans = when {
                yrc.isNotBlank() && ytlrc.isNotBlank() -> ytlrc
                tlyric.isNotBlank() -> tlyric
                ytlrc.isNotBlank() -> ytlrc
                else -> null
            }

            val sourceLabel = when {
                yrc.isNotBlank() && !chosenTrans.isNullOrBlank() -> "网易云官方逐字双语 (YRC)"
                !chosenTrans.isNullOrBlank() -> "网易云官方双语词库"
                yrc.isNotBlank() -> "网易云官方逐字 (YRC)"
                else -> "网易云官方词库"
            }

            LrcParser.parseCombined(
                trackKey = metadata.stableKey,
                title = metadata.title,
                artist = metadata.artist,
                source = sourceLabel,
                mainLrc = lrc,
                transLrc = chosenTrans,
                yrcLrc = yrc.takeIf { it.isNotBlank() },
                durationMs = metadata.durationMs
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun fetchFromLrclib(
        metadata: TrackMetadata,
        titleQuery: String,
        artistQuery: String
    ): TimedLyricTrack? {
        return try {
            val builder = "https://lrclib.net/api/get".toHttpUrl().newBuilder()
                .addQueryParameter("track_name", titleQuery)
            if (artistQuery.isNotEmpty()) builder.addQueryParameter("artist_name", artistQuery)
            if (metadata.album.isNotEmpty()) builder.addQueryParameter("album_name", metadata.album)
            if (metadata.durationMs > 0L) builder.addQueryParameter("duration", (metadata.durationMs / 1000L).toString())

            val body = executeGet(builder.build().toString())
            if (body != null) {
                val obj = JSONObject(body)
                val synced = obj.optString("syncedLyrics")
                if (synced.isNotBlank()) {
                    parseLrclibTrack(metadata, synced)?.let { return it }
                }
            }

            val searchUrl = "https://lrclib.net/api/search".toHttpUrl().newBuilder()
                .addQueryParameter("track_name", titleQuery)
                .apply {
                    if (artistQuery.isNotEmpty()) addQueryParameter("artist_name", artistQuery)
                }
                .build()
            val searchBody = executeGet(searchUrl.toString()) ?: return null
            val arr = JSONArray(searchBody)
            var bestSynced = ""
            var bestScore = Int.MIN_VALUE

            for (i in 0 until minOf(arr.length(), 15)) {
                val item = arr.optJSONObject(i) ?: continue
                val synced = item.optString("syncedLyrics")
                if (synced.isBlank()) continue
                val candDurMs = (item.optDouble("duration", 0.0) * 1000.0).toLong()
                if (metadata.durationMs > 0L && candDurMs > 0L && abs(candDurMs - metadata.durationMs) > 6000L) {
                    continue
                }
                val score = scoreCandidate(
                    targetTitle = titleQuery,
                    targetArtist = artistQuery,
                    targetDurMs = metadata.durationMs,
                    candTitle = item.optString("trackName"),
                    candArtist = item.optString("artistName"),
                    candDurMs = candDurMs,
                    rankBonus = if (synced.contains('<')) 12 else 0
                )
                if (score > bestScore) {
                    bestScore = score
                    bestSynced = synced
                }
            }
            if (bestSynced.isNotBlank() && bestScore >= 10) {
                parseLrclibTrack(metadata, bestSynced)
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseLrclibTrack(metadata: TrackMetadata, synced: String): TimedLyricTrack? {
        val track = LrcParser.parseCombined(
            trackKey = metadata.stableKey,
            title = metadata.title,
            artist = metadata.artist,
            source = "LRCLIB 同步词库",
            mainLrc = synced,
            durationMs = metadata.durationMs
        ) ?: return null
        return if (track.lines.any { it.hasWordTimings }) {
            track.copy(source = "LRCLIB 逐字词库")
        } else {
            track
        }
    }

    private fun executeGet(url: String, referer: String? = null): String? {
        val reqBuilder = Request.Builder()
            .url(url)
            .header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
            )
            .header("Accept", "application/json, text/plain, */*")
        if (referer != null) reqBuilder.header("Referer", referer)
        client.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) return null
            return resp.body?.string()
        }
    }

    private fun executePost(url: String, formBody: FormBody, referer: String? = null): String? {
        val reqBuilder = Request.Builder()
            .url(url)
            .post(formBody)
            .header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
            )
            .header("Accept", "application/json, text/plain, */*")
        if (referer != null) reqBuilder.header("Referer", referer)
        client.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) return null
            return resp.body?.string()
        }
    }

    private fun executePostJson(url: String, jsonBody: String, referer: String? = null): String? {
        val reqBuilder = Request.Builder()
            .url(url)
            .post(jsonBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
            )
            .header("Accept", "application/json, text/plain, */*")
        if (referer != null) reqBuilder.header("Referer", referer)
        client.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) return null
            return resp.body?.string()
        }
    }

    companion object {
        private val BRACKET_SUFFIX = Regex("""\s*[\[(（【][^\]）)】]*(?:live|remaster|ver\.|version|feat\.|ft\.|伴奏|dj|remix)[^\]）)】]*[\])）】]""", RegexOption.IGNORE_CASE)
        private val FEAT_SUFFIX = Regex("""\s*[-–—]\s*(?:feat\.|ft\.|live).*$""", RegexOption.IGNORE_CASE)

        fun cleanSongTitle(raw: String): String {
            var s = BRACKET_SUFFIX.replace(raw, "")
            s = FEAT_SUFFIX.replace(s, "")
            return s.trim()
        }

        private fun unescapeCommonHtmlEntities(raw: String): String {
            if (!raw.contains('&')) return raw
            return raw
                .replace("&apos;", "'")
                .replace("&#39;", "'")
                .replace("&#x27;", "'")
                .replace("&quot;", "\"")
                .replace("&amp;", "&")
                .replace("&nbsp;", " ")
        }
    }
}
