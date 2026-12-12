package com.hyperlyric.status.lyric.engine

import com.hyperlyric.status.lyric.model.TimedLyricTrack
import com.hyperlyric.status.lyric.model.TrackMetadata
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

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

    private data class ScoredTrack(
        val track: TimedLyricTrack,
        val artistMatched: Boolean,
        val score: Int
    )

    private data class CandidatePick(
        val id: String,
        val accessKey: String = "",
        val artistMatched: Boolean,
        val score: Int
    )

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
        val fallbacks = mutableListOf<ScoredTrack>()

        // 1. Official NetEase timeline first — ONLY short-circuit when artist actually matches!
        //    (Prevents copyright-missing artists like Jay Chou on NetEase from returning covers like 郑冰冰!)
        val netease = fetchFromNeteaseWithFallback(metadata, rawTitle, cleanedTitle, artist)
        if (netease != null && netease.artistMatched) {
            if (netease.track.lines.any { it.hasWordTimings }) return netease.track
            val kugou = fetchFromKugouWithFallback(metadata, rawTitle, cleanedTitle, artist, maxDurationDiffMs = 12_000L)
            if (kugou != null && kugou.artistMatched) {
                LyricMatcher.alignWordTrackToReference(kugou.track, netease.track)?.let { return it }
            }
            return netease.track
        }
        if (netease != null) fallbacks.add(netease)

        // 2. NetEase lacked an original artist match -> query QQ Official & Kugou KRC for the real artist!
        val qq = fetchFromQqWithFallback(metadata, rawTitle, cleanedTitle, artist)
        val kugouMaxDiff = if (qq != null && qq.artistMatched) 12_000L else 2500L
        val kugou = fetchFromKugouWithFallback(metadata, rawTitle, cleanedTitle, artist, maxDurationDiffMs = kugouMaxDiff)
        resolveVerifiedPair(qq, kugou)?.let { return it }
        if (qq != null) fallbacks.add(qq)
        if (kugou != null) fallbacks.add(kugou)

        // 3. LRCLIB fallback
        val lrclib = fetchFromLrclibWithFallback(metadata, rawTitle, cleanedTitle, artist)
        if (lrclib != null && lrclib.artistMatched) return lrclib.track
        if (lrclib != null) fallbacks.add(lrclib)

        return pickBestFallback(fallbacks)
    }

    private fun fetchForQqPlayer(
        metadata: TrackMetadata,
        rawTitle: String,
        cleanedTitle: String,
        artist: String
    ): TimedLyricTrack? {
        val fallbacks = mutableListOf<ScoredTrack>()

        // 1. Official QQ Music timeline first — only trust as primary if artist matches
        val qq = fetchFromQqWithFallback(metadata, rawTitle, cleanedTitle, artist)
        val kugouMaxDiff = if (qq != null && qq.artistMatched) 12_000L else 2500L
        val kugou = fetchFromKugouWithFallback(metadata, rawTitle, cleanedTitle, artist, maxDurationDiffMs = kugouMaxDiff)
        resolveVerifiedPair(qq, kugou)?.let { return it }
        if (qq != null) fallbacks.add(qq)
        if (kugou != null) fallbacks.add(kugou)

        // 2. QQ & Kugou lacked a verified artist match -> query NetEase (e.g. NetEase-exclusive artists)
        val netease = fetchFromNeteaseWithFallback(metadata, rawTitle, cleanedTitle, artist)
        if (netease != null && netease.artistMatched) {
            if (kugou != null && kugou.artistMatched && !netease.track.lines.any { it.hasWordTimings }) {
                LyricMatcher.alignWordTrackToReference(kugou.track, netease.track)?.let { return it }
            }
            return netease.track
        }
        if (netease != null) fallbacks.add(netease)

        val lrclib = fetchFromLrclibWithFallback(metadata, rawTitle, cleanedTitle, artist)
        if (lrclib != null && lrclib.artistMatched) return lrclib.track
        if (lrclib != null) fallbacks.add(lrclib)

        return pickBestFallback(fallbacks)
    }

    private fun fetchForKugouPlayer(
        metadata: TrackMetadata,
        rawTitle: String,
        cleanedTitle: String,
        artist: String
    ): TimedLyricTrack? {
        val fallbacks = mutableListOf<ScoredTrack>()

        val kugou = fetchFromKugouWithFallback(metadata, rawTitle, cleanedTitle, artist, maxDurationDiffMs = 3000L)
        if (kugou != null && kugou.artistMatched) return kugou.track
        if (kugou != null) fallbacks.add(kugou)

        val netease = fetchFromNeteaseWithFallback(metadata, rawTitle, cleanedTitle, artist)
        if (netease != null && netease.artistMatched) return netease.track
        if (netease != null) fallbacks.add(netease)

        val qq = fetchFromQqWithFallback(metadata, rawTitle, cleanedTitle, artist)
        if (qq != null && qq.artistMatched) return qq.track
        if (qq != null) fallbacks.add(qq)

        val lrclib = fetchFromLrclibWithFallback(metadata, rawTitle, cleanedTitle, artist)
        if (lrclib != null && lrclib.artistMatched) return lrclib.track
        if (lrclib != null) fallbacks.add(lrclib)

        return pickBestFallback(fallbacks)
    }

    private fun fetchForGenericPlayer(
        metadata: TrackMetadata,
        rawTitle: String,
        cleanedTitle: String,
        artist: String
    ): TimedLyricTrack? {
        val fallbacks = mutableListOf<ScoredTrack>()

        // 1. Try NetEase first, but NEVER short-circuit on a cover singer when artist didn't match!
        val netease = fetchFromNeteaseWithFallback(metadata, rawTitle, cleanedTitle, artist)
        if (netease != null && netease.artistMatched) {
            if (netease.track.lines.any { it.hasWordTimings }) return netease.track
            val kugou = fetchFromKugouWithFallback(metadata, rawTitle, cleanedTitle, artist, maxDurationDiffMs = 12_000L)
            if (kugou != null && kugou.artistMatched) {
                LyricMatcher.alignWordTrackToReference(kugou.track, netease.track)?.let { return it }
            }
            return netease.track
        }
        if (netease != null) fallbacks.add(netease)

        // 2. Try QQ Official & Kugou KRC (covers Jay Chou & Tencent-exclusive artists cleanly!)
        val qq = fetchFromQqWithFallback(metadata, rawTitle, cleanedTitle, artist)
        val kugouMaxDiff = if (qq != null && qq.artistMatched) 12_000L else 2500L
        val kugou = fetchFromKugouWithFallback(metadata, rawTitle, cleanedTitle, artist, maxDurationDiffMs = kugouMaxDiff)
        resolveVerifiedPair(qq, kugou)?.let { return it }
        if (qq != null) fallbacks.add(qq)
        if (kugou != null) fallbacks.add(kugou)

        // 3. LRCLIB fallback
        val lrclib = fetchFromLrclibWithFallback(metadata, rawTitle, cleanedTitle, artist)
        if (lrclib != null && lrclib.artistMatched) return lrclib.track
        if (lrclib != null) fallbacks.add(lrclib)

        return pickBestFallback(fallbacks)
    }

    private fun resolveVerifiedPair(official: ScoredTrack?, kugou: ScoredTrack?): TimedLyricTrack? {
        val officialOk = official != null && official.artistMatched
        val kugouOk = kugou != null && kugou.artistMatched
        if (officialOk && kugouOk) {
            LyricMatcher.alignWordTrackToReference(kugou!!.track, official!!.track)?.let { return it }
            return official.track
        }
        if (officialOk) return official!!.track
        if (kugouOk) return kugou!!.track
        return null
    }

    private fun pickBestFallback(fallbacks: List<ScoredTrack>): TimedLyricTrack? {
        if (fallbacks.isEmpty()) return null
        return fallbacks.maxByOrNull { (if (it.artistMatched) 1000 else 0) + it.score + scoreTrackQuality(it.track) }?.track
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

    private fun fetchFromKugouWithFallback(
        metadata: TrackMetadata,
        rawTitle: String,
        cleanedTitle: String,
        artist: String,
        maxDurationDiffMs: Long
    ): ScoredTrack? {
        var bestFallback: ScoredTrack? = null
        for ((qTitle, qArtist) in buildQueryVariants(rawTitle, cleanedTitle, artist)) {
            val res = fetchFromKugouKrc(metadata, qTitle, qArtist, maxDurationDiffMs) ?: continue
            if (res.artistMatched) return res
            if (bestFallback == null || res.score > bestFallback.score) bestFallback = res
        }
        return bestFallback
    }

    private fun fetchFromNeteaseWithFallback(
        metadata: TrackMetadata,
        rawTitle: String,
        cleanedTitle: String,
        artist: String
    ): ScoredTrack? {
        var bestFallback: ScoredTrack? = null
        for ((qTitle, qArtist) in buildQueryVariants(rawTitle, cleanedTitle, artist)) {
            val res = fetchFromNetease(metadata, qTitle, qArtist) ?: continue
            if (res.artistMatched) return res
            if (bestFallback == null || res.score > bestFallback.score) bestFallback = res
        }
        return bestFallback
    }

    private fun fetchFromQqWithFallback(
        metadata: TrackMetadata,
        rawTitle: String,
        cleanedTitle: String,
        artist: String
    ): ScoredTrack? {
        var bestFallback: ScoredTrack? = null
        for ((qTitle, qArtist) in buildQueryVariants(rawTitle, cleanedTitle, artist)) {
            val res = fetchFromQqMusic(metadata, qTitle, qArtist) ?: continue
            if (res.artistMatched) return res
            if (bestFallback == null || res.score > bestFallback.score) bestFallback = res
        }
        return bestFallback
    }

    private fun fetchFromLrclibWithFallback(
        metadata: TrackMetadata,
        rawTitle: String,
        cleanedTitle: String,
        artist: String
    ): ScoredTrack? {
        val baseTitle = cleanedTitle.ifEmpty { rawTitle }
        var bestFallback: ScoredTrack? = null
        for ((qTitle, qArtist) in buildQueryVariants(baseTitle, baseTitle, artist)) {
            val res = fetchFromLrclib(metadata, qTitle, qArtist) ?: continue
            if (res.artistMatched) return res
            if (bestFallback == null || res.score > bestFallback.score) bestFallback = res
        }
        return bestFallback
    }

    private fun scoreTrackQuality(track: TimedLyricTrack): Int {
        var score = 0
        if (track.lines.any { it.hasWordTimings }) score += 100
        if (track.lines.any { it.sub.isNotBlank() }) score += 60
        score += minOf(track.lines.size, 40)
        return score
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
        return lower.contains("live") ||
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
        artistQuery: String,
        maxDurationDiffMs: Long
    ): ScoredTrack? {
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

            var bestPick = pickBestKugouCandidate(
                candidates = directCandidates,
                titleQuery = titleQuery,
                artistQuery = artistQuery,
                targetDurMs = metadata.durationMs,
                maxDurationDiffMs = maxDurationDiffMs
            )

            // Fallback when keyword-only search returns empty, fails duration guard, OR only finds a cover:
            // resolve exact song FileHash via song_search_v2 and query candidates by hash.
            if (bestPick == null || !bestPick.artistMatched) {
                val hashCandidates = fetchKugouCandidatesBySongHash(
                    titleQuery = titleQuery,
                    artistQuery = artistQuery,
                    targetDurMs = metadata.durationMs,
                    maxDurationDiffMs = maxDurationDiffMs
                )
                val hashPick = pickBestKugouCandidate(
                    candidates = hashCandidates,
                    titleQuery = titleQuery,
                    artistQuery = artistQuery,
                    targetDurMs = metadata.durationMs,
                    maxDurationDiffMs = maxDurationDiffMs
                )
                if (hashPick != null && (bestPick == null || hashPick.artistMatched || hashPick.score > bestPick.score)) {
                    bestPick = hashPick
                }
            }
            val chosen = bestPick ?: return null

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
            val parsed = LrcParser.parseKrc(
                trackKey = metadata.stableKey,
                title = metadata.title,
                artist = metadata.artist,
                rawKrc = krcText,
                durationMs = metadata.durationMs
            ) ?: return null
            ScoredTrack(parsed, chosen.artistMatched, chosen.score)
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
    ): CandidatePick? {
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

            // Hard duration guard when player reported real song duration
            if (targetDurMs > 0L && dur > 0L && abs(dur - targetDurMs) > maxDurationDiffMs) {
                continue
            }

            val artistOk = isArtistMatched(artistQuery, singer)
            val score = scoreCandidate(
                targetTitle = titleQuery,
                targetArtist = artistQuery,
                targetDurMs = targetDurMs,
                candTitle = song,
                candArtist = singer,
                candDurMs = dur,
                rankBonus = (kugouScore / 4)
            )

            if (bestPick == null || score > bestPick.score) {
                bestPick = CandidatePick(id = id, accessKey = accessKey, artistMatched = artistOk, score = score)
            }
        }
        return bestPick?.takeIf { it.score >= 20 }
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
    ): ScoredTrack? {
        return try {
            val query = if (artistQuery.isNotEmpty()) "$titleQuery $artistQuery" else titleQuery
            val list = searchQqViaClientCp(query)?.takeIf { it.length() > 0 }
                ?: searchQqViaMusicu(query)
                ?: return null
            if (list.length() == 0) return null

            var bestMid = ""
            var bestArtistMatched = false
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
                val artistOk = isArtistMatched(artistQuery, artistNames)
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
                    bestArtistMatched = artistOk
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
            val parsed = LrcParser.parseCombined(
                trackKey = metadata.stableKey,
                title = metadata.title,
                artist = metadata.artist,
                source = sourceLabel,
                mainLrc = lrc,
                transLrc = trans,
                durationMs = metadata.durationMs
            ) ?: return null
            ScoredTrack(parsed, bestArtistMatched, bestScore)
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
    ): ScoredTrack? {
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
            var bestArtistMatched = false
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

                val artistOk = isArtistMatched(artistQuery, artistNames)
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
                    bestArtistMatched = artistOk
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

            val parsed = LrcParser.parseCombined(
                trackKey = metadata.stableKey,
                title = metadata.title,
                artist = metadata.artist,
                source = sourceLabel,
                mainLrc = lrc,
                transLrc = chosenTrans,
                yrcLrc = yrc.takeIf { it.isNotBlank() },
                durationMs = metadata.durationMs
            ) ?: return null
            ScoredTrack(parsed, bestArtistMatched, bestScore)
        } catch (_: Throwable) {
            null
        }
    }

    private fun fetchFromLrclib(
        metadata: TrackMetadata,
        titleQuery: String,
        artistQuery: String
    ): ScoredTrack? {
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
                if (synced.isNotBlank()) {
                    val artistOk = isArtistMatched(artistQuery, obj.optString("artistName"))
                    parseLrclibTrack(metadata, synced)?.let {
                        return ScoredTrack(it, artistOk, if (artistOk) 150 else 30)
                    }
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
            var bestArtistMatched = false
            var bestScore = Int.MIN_VALUE

            for (i in 0 until minOf(arr.length(), 15)) {
                val item = arr.optJSONObject(i) ?: continue
                val synced = item.optString("syncedLyrics")
                if (synced.isBlank()) continue
                val candDurMs = (item.optDouble("duration", 0.0) * 1000.0).toLong()
                if (metadata.durationMs > 0L && candDurMs > 0L && abs(candDurMs - metadata.durationMs) > 6000L) {
                    continue
                }
                val candArtist = item.optString("artistName")
                val artistOk = isArtistMatched(artistQuery, candArtist)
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
                    bestArtistMatched = artistOk
                }
            }
            if (bestSynced.isNotBlank() && bestScore >= 10) {
                parseLrclibTrack(metadata, bestSynced)?.let { ScoredTrack(it, bestArtistMatched, bestScore) }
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
        private val BRACKET_SUFFIX = Regex("""\s*[\[(（【][^\]）)】]*(?:live|remaster|ver\.|version|feat\.|ft\.|伴奏|dj|remix|現場|现场|純音樂|纯音乐|主題曲|主题曲|插曲|片尾曲|片頭曲|片头曲)[^\]）)】]*[\])）】]""", RegexOption.IGNORE_CASE)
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
