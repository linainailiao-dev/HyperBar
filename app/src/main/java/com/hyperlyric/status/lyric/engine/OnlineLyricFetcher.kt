package com.hyperlyric.status.lyric.engine

import com.hyperlyric.status.lyric.model.TimedLyricTrack
import com.hyperlyric.status.lyric.model.TrackMetadata
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import okhttp3.Call
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** All players race the same sources; only the choice of authoritative recording clock differs. */
class OnlineLyricFetcher(
    private val onReference: (TimedLyricTrack) -> Unit = {}
) : LyricLookup {
    // One fetcher per lookup. Connections are pooled, but cancellation never spans songs.
    @Volatile private var cancelled = false
    private val calls = ConcurrentHashMap.newKeySet<Call>()
    // Rate limits apply to this lookup and this provider only, including alternate query spellings.
    private val limitedCatalogs = ConcurrentHashMap.newKeySet<String>()

    override fun cancel() {
        cancelled = true
        calls.forEach { it.cancel() }
    }

    private fun execute(request: Request): String? {
        if (cancelled) return null
        val host = request.url.host
        val catalog = when {
            host.endsWith("music.163.com") -> "netease"
            host.endsWith(".qq.com") -> "qqmusic"
            host.endsWith(".kugou.com") -> "kugou"
            else -> host
        }
        if (catalog in limitedCatalogs) return null
        val call = client.newCall(request)
        calls.add(call)
        try {
            if (cancelled) return null
            return call.execute().use { response ->
                if (response.code == 405 || response.code == 429) limitedCatalogs.add(catalog)
                if (response.isSuccessful) response.body?.string() else null
            }
        } finally {
            calls.remove(call)
        }
    }

    private data class CandidatePick(
        val id: String,
        val accessKey: String,
        val score: Int
    )

    override fun fetchBilingualLyric(metadata: TrackMetadata): TimedLyricTrack? {
        val rawTitle = metadata.title.trim()
        if (cancelled || rawTitle.isEmpty()) return null
        val cleanedTitle = cleanSongTitle(rawTitle)
        val artist = metadata.artist.trim()
        val variants = buildQueryVariants(rawTitle, cleanedTitle, artist)
        // A failed Kugou keyword also costs a song search and a hash lookup. For lyric
        // captions try the short spelling there while QQ and NetEase try the full one.
        val kugouVariants = if (metadata.durationMs > 0L && artist.isNotBlank() && lyricCaptionBase(rawTitle) != null) {
            buildQueryVariants(cleanedTitle, rawTitle, artist)
        } else variants

        // Race providers, not spellings of the same query against one provider.
        fun search(
            fetch: (TrackMetadata, String, String) -> TimedLyricTrack?,
            queries: List<Pair<String, String>> = variants
        ): TimedLyricTrack? {
            for ((title, singer) in queries) {
                if (cancelled) return null
                fetch(metadata, title, singer)?.let { return it }
            }
            return null
        }

        val qq = { search(::fetchFromQqMusic) }
        val netease = { search(::fetchFromNetease) }
        val kugou = { search(::fetchFromKugouKrc, kugouVariants) }
        val primarySource = when {
            metadata.packageName.contains("netease", ignoreCase = true) -> netease
            metadata.packageName.contains("qqmusic", ignoreCase = true) -> qq
            metadata.packageName.contains("kugou", ignoreCase = true) -> kugou
            else -> null
        }
        return ParallelLyricSearch.find(
            sources = listOf(qq, netease, kugou),
            primarySource = primarySource,
            preview = onReference,
            cancelRemaining = ::cancel,
            fallback = {
                val baseTitle = cleanedTitle.ifEmpty { rawTitle }
                search(::fetchFromLrclib, buildQueryVariants(baseTitle, baseTitle, artist))
            }
        )
    }

    /** A quick cover or a different live cut must not win simply by responding first. */
    internal fun acceptsVersion(metadata: TrackMetadata, title: String, artist: String, duration: Long): Boolean {
        if (title.isBlank() || !isArtistMatched(metadata.artist, artist)) return false
        val knownDuration = metadata.durationMs > 0L && duration > 0L
        if (knownDuration && abs(metadata.durationMs - duration) > MAX_DURATION_DIFF_MS) return false
        if (!knownDuration && metadata.artist.isBlank()) return false
        if (LyricMatcher.normalize(metadata.title) == LyricMatcher.normalize(title)) return true
        if (hasVariantKeyword(metadata.title) || hasVariantKeyword(title)) return false
        // Dropping an unlabelled caption is weaker evidence than an exact title.
        // Only allow that extra equivalence with a matched singer AND both durations.
        val allowCaption = knownDuration && LyricMatcher.normalize(metadata.artist).isNotEmpty()
        val base = LyricMatcher.normalize(cleanSongTitle(metadata.title, allowCaption))
        return base.isNotEmpty() && base == LyricMatcher.normalize(cleanSongTitle(title, allowCaption))
    }

    /**
     * Builds deduplicated (title, artist) search variants including Traditional -> Simplified
     * conversion so Traditional Chinese / HK-TW / Japanese Kanji tracks match seamlessly across
     * mainland & international lyric APIs.
     */
    private fun buildQueryVariants(
        rawTitle: String,
        cleanedTitle: String,
        artist: String
    ): List<Pair<String, String>> {
        val variants = LinkedHashSet<Pair<String, String>>()
        if (rawTitle.isNotEmpty()) variants.add(rawTitle to artist)
        if (cleanedTitle.isNotEmpty() && cleanedTitle != rawTitle) {
            variants.add(cleanedTitle to artist)
        }
        val simpRaw = ChineseScriptNormalizer.toSimplified(rawTitle)
        val simpCleaned = ChineseScriptNormalizer.toSimplified(cleanedTitle)
        val simpArtist = ChineseScriptNormalizer.toSimplified(artist)
        if (simpRaw.isNotEmpty()) variants.add(simpRaw to simpArtist)
        if (simpCleaned.isNotEmpty()) variants.add(simpCleaned to simpArtist)
        return variants.toList()
    }

    internal fun isArtistMatched(targetArtist: String, candArtist: String): Boolean {
        val normTarget = LyricMatcher.normalize(targetArtist)
        if (normTarget.isEmpty()) return true
        val normCand = LyricMatcher.normalize(candArtist)
        if (normCand.isEmpty()) return false
        return normCand.contains(normTarget) ||
            normTarget.contains(normCand) ||
            anyArtistTokenMatches(targetArtist, candArtist)
    }

    private fun containsCjk(s: String): Boolean =
        s.any { it.code in 0x4E00..0x9FFF }

    /**
     * Scores a search candidate strictly on title, artist, duration proximity, and cover/remix mismatch.
     */
    internal fun scoreCandidate(
        targetTitle: String,
        targetArtist: String,
        targetDurMs: Long,
        candTitle: String,
        candArtist: String,
        candDurMs: Long,
        rankBonus: Int,
        targetAlbum: String = "",
        candAlbum: String = ""
    ): Int {
        val normTargetTitle = LyricMatcher.normalize(targetTitle)
        val normTargetArtist = LyricMatcher.normalize(targetArtist)
        val normCandTitle = LyricMatcher.normalize(candTitle)
        val normCandArtist = LyricMatcher.normalize(candArtist)

        var score = rankBonus
        if (targetAlbum.isNotBlank() && candAlbum.isNotBlank() &&
            LyricMatcher.normalize(targetAlbum) == LyricMatcher.normalize(candAlbum)
        ) score += 20
        if (normCandTitle == normTargetTitle) score += 70
        else if (normCandTitle.contains(normTargetTitle) || normTargetTitle.contains(normCandTitle)) score += 35
        else score -= 40

        if (normTargetArtist.isNotEmpty()) {
            val artistMatched = isArtistMatched(targetArtist, candArtist)
            if (artistMatched) {
                score += 60
            } else if (containsCjk(normTargetArtist) && containsCjk(normCandArtist)) {
                // Both target and candidate have Chinese artist names with zero overlap -> almost certainly a cover!
                score -= 90
            } else {
                // Cross-script mismatch (e.g. "Jay Chou" vs "周杰伦") or compilation
                score -= 50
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
                diff <= 300L -> score += 85
                diff <= 800L -> score += 60
                diff <= 1500L -> score += 30
                diff <= 2500L -> score += 5
                diff <= 5000L -> score -= 10
                diff <= 12000L -> score -= 25
                else -> score -= 110
            }
        }
        return score
    }

    private fun anyArtistTokenMatches(a: String, b: String): Boolean {
        val tokensA = a.split('/', ',', '，', '、', '&', ';', '；').map { LyricMatcher.normalize(it) }.filter { it.length >= 2 }
        val tokensB = b.split('/', ',', '，', '、', '&', ';', '；').map { LyricMatcher.normalize(it) }.filter { it.length >= 2 }
        for (ta in tokensA) {
            for (tb in tokensB) {
                if (ta == tb || ta.contains(tb) || tb.contains(ta)) return true
            }
        }
        return false
    }

    private fun hasVariantKeyword(title: String): Boolean {
        val lower = ChineseScriptNormalizer.toSimplified(title).lowercase()
        return lower.contains("remaster") || lower.contains("version") || lower.contains("ver.") ||
            lower.contains("live") ||
            lower.contains("dj") ||
            lower.contains("remix") ||
            lower.contains("beat") ||
            lower.contains("instrumental") ||
            lower.contains("karaoke") ||
            lower.contains("sped up") ||
            lower.contains("伴奏") ||
            lower.contains("纯音乐") ||
            lower.contains("翻唱") ||
            lower.contains("cover") ||
            lower.contains("合唱版") ||
            lower.contains("钢琴版") ||
            lower.contains("吉他版") ||
            lower.contains("慢摇") ||
            lower.contains("串烧") ||
            lower.contains("演唱会") ||
            lower.contains("现场")
    }

    private fun fetchFromKugouKrc(
        metadata: TrackMetadata,
        titleQuery: String,
        artistQuery: String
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

            // If the keyword search has no verified match, try the song hash.
            val chosen = pickBestKugouCandidate(directCandidates, titleQuery, artistQuery, metadata)
                ?: pickBestKugouCandidate(
                    fetchKugouCandidatesBySongHash(titleQuery, artistQuery, metadata.durationMs),
                    titleQuery, artistQuery, metadata
                ) ?: return null

            val dlUrl = "http://lyrics.kugou.com/download".toHttpUrl().newBuilder()
                .addQueryParameter("ver", "1")
                .addQueryParameter("client", "pc")
                .addQueryParameter("id", chosen.id)
                .addQueryParameter("accesskey", chosen.accessKey)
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
        metadata: TrackMetadata
    ): CandidatePick? {
        val targetDurMs = metadata.durationMs
        if (candidates == null || candidates.length() == 0) return null
        var bestPick: CandidatePick? = null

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
            if (!acceptsVersion(metadata, song, singer, dur)) continue

            val score = scoreCandidate(
                targetTitle = titleQuery,
                targetArtist = artistQuery,
                targetDurMs = targetDurMs,
                candTitle = song,
                candArtist = singer,
                candDurMs = dur,
                rankBonus = (kugouScore / 4).coerceAtMost(25)
            )

            if (bestPick == null || score > bestPick.score) {
                bestPick = CandidatePick(id, accessKey, score)
            }
        }
        return bestPick?.takeIf { it.score >= 20 }
    }

    private fun fetchKugouCandidatesBySongHash(
        titleQuery: String,
        artistQuery: String,
        targetDurMs: Long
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

                if (targetDurMs > 0L && sDurMs > 0L && abs(sDurMs - targetDurMs) > MAX_DURATION_DIFF_MS) {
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
                if (!acceptsVersion(metadata, sName, artistNames, sDurMs)) continue
                val score = scoreCandidate(
                    targetTitle = titleQuery,
                    targetArtist = artistQuery,
                    targetDurMs = metadata.durationMs,
                    candTitle = sName,
                    candArtist = artistNames,
                    candDurMs = sDurMs,
                    rankBonus = (8 - i) * 2,
                    targetAlbum = metadata.album,
                    candAlbum = song.optString("albumname").ifBlank { song.optJSONObject("album")?.optString("name").orEmpty() }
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

    private fun neteaseResponse(body: String): JSONObject? {
        val json = JSONObject(body)
        // The search API can return HTTP 200 with a business-level 405.
        return when (json.optInt("code")) {
            405, 429 -> { limitedCatalogs.add("netease"); null }
            else -> json
        }
    }

    private fun fetchFromNetease(
        metadata: TrackMetadata,
        titleQuery: String,
        artistQuery: String
    ): TimedLyricTrack? {
        if ("netease" in limitedCatalogs) return null
        return try {
            val keywords = if (artistQuery.isNotEmpty()) "$titleQuery $artistQuery" else titleQuery
            val searchUrl = "https://music.163.com/api/search/get/web".toHttpUrl().newBuilder()
                .addQueryParameter("s", keywords)
                .addQueryParameter("type", "1")
                .addQueryParameter("limit", "8")
                .addQueryParameter("offset", "0")
                .build()

            val searchBody = executeGet(searchUrl.toString(), referer = "https://music.163.com/") ?: return null
            val root = neteaseResponse(searchBody) ?: return null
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

                if (!acceptsVersion(metadata, sName, artistNames, sDur)) continue
                val score = scoreCandidate(
                    targetTitle = titleQuery,
                    targetArtist = artistQuery,
                    targetDurMs = metadata.durationMs,
                    candTitle = sName,
                    candArtist = artistNames,
                    candDurMs = sDur,
                    rankBonus = (8 - i) * 2,
                    targetAlbum = metadata.album,
                    candAlbum = song.optJSONObject("album")?.optString("name").orEmpty()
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
            val lyricJson = neteaseResponse(lyricBody) ?: return null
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
            if (metadata.album.isNotEmpty()) {
                val albumParam = if (titleQuery == ChineseScriptNormalizer.toSimplified(titleQuery)) {
                    ChineseScriptNormalizer.toSimplified(metadata.album)
                } else {
                    metadata.album
                }
                builder.addQueryParameter("album_name", albumParam)
            }
            if (metadata.durationMs > 0L) builder.addQueryParameter("duration", (metadata.durationMs / 1000L).toString())

            val body = executeGet(builder.build().toString())
            if (body != null) {
                val obj = JSONObject(body)
                val synced = obj.optString("syncedLyrics")
                if (synced.isNotBlank() && acceptsVersion(
                        metadata, obj.optString("trackName"), obj.optString("artistName"),
                        (obj.optDouble("duration", 0.0) * 1000.0).toLong()
                    )
                ) {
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
                val candArtist = item.optString("artistName")
                if (!acceptsVersion(metadata, item.optString("trackName"), candArtist, candDurMs)) continue
                val score = scoreCandidate(
                    targetTitle = titleQuery,
                    targetArtist = artistQuery,
                    targetDurMs = metadata.durationMs,
                    candTitle = item.optString("trackName"),
                    candArtist = candArtist,
                    candDurMs = candDurMs,
                    rankBonus = if (synced.contains('<')) 12 else 0,
                    targetAlbum = metadata.album,
                    candAlbum = item.optString("albumName")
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
        return execute(reqBuilder.build())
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
        return execute(reqBuilder.build())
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
        return execute(reqBuilder.build())
    }

    companion object {
        private const val MAX_DURATION_DIFF_MS = 2_500L

        private val client by lazy {
            OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(7, TimeUnit.SECONDS)
                .build()
        }

        private val BRACKET_SUFFIX = Regex("""\s*[\[(（【][^\]）)】]*(?:live|remaster|ver\.|version|feat\.|ft\.|伴奏|dj|remix|現場|现场|純音樂|纯音乐|主題曲|主题曲|插曲|片尾曲|片頭曲|片头曲)[^\]）)】]*[\])）】]""", RegexOption.IGNORE_CASE)
        private val FEAT_SUFFIX = Regex("""\s*[-–—]\s*(?:feat\.|ft\.|live).*$""", RegexOption.IGNORE_CASE)

        // Some catalogs append a line of lyrics to the title. Only consider a final,
        // non-nested phrase, not an arbitrary parenthesis, track number or edition.
        private val CAPTION_SUFFIX = Regex("""[(（\[【]([^()（）\[\]【】]+)[)）\]】]$""")
        private val EDITION_MARKER = Regex(
            """\d|版|加速|降速|减速|变速|慢速|升调|降调|重制|重录|混音|改编|串烧|翻唱|伴奏|现场|演唱会|纯音乐|合唱|独唱|清唱|片段|铃声|live|remix|cover|feat\.|ft\.|dj|remaster|ver\.|version""",
            RegexOption.IGNORE_CASE
        )

        private fun lyricCaptionBase(title: String): String? {
            val suffix = CAPTION_SUFFIX.find(title) ?: return null
            val caption = ChineseScriptNormalizer.toSimplified(suffix.groupValues[1])
            if (caption.count { it in '\u4E00'..'\u9FFF' } < 4 || EDITION_MARKER.containsMatchIn(caption)) return null
            return title.substring(0, suffix.range.first).trimEnd().takeIf { it.isNotBlank() }
        }

        fun cleanSongTitle(raw: String): String = cleanSongTitle(raw, allowCaption = true)

        private fun cleanSongTitle(raw: String, allowCaption: Boolean): String {
            val title = FEAT_SUFFIX.replace(BRACKET_SUFFIX.replace(raw, ""), "").trim()
            return if (allowCaption) lyricCaptionBase(title) ?: title else title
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
