package com.hyperlyric.status.home.update

import com.hyperlyric.status.BuildConfig
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

data class ReleaseUpdateInfo(
    val tagName: String,
    val versionName: String,
    val title: String,
    val changelog: String,
    val releasePageUrl: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long,
    val publishedDate: String
) {
    fun formattedSize(): String {
        if (apkSizeBytes <= 0L) return ""
        val mb = apkSizeBytes / (1024.0 * 1024.0)
        return "%.2f MB".format(mb)
    }
}

sealed interface UpdateCheckResult {
    data class UpdateAvailable(val info: ReleaseUpdateInfo) : UpdateCheckResult
    data class UpToDate(val currentVersion: String, val latestVersion: String) : UpdateCheckResult
    data class Error(val message: String) : UpdateCheckResult
}

object UpdateChecker {

    const val REPO_OWNER = "linainailiao-dev"
    const val REPO_NAME = "HyperBar"
    private const val LATEST_RELEASE_API = "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"

    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun checkLatestRelease(
        currentVersion: String = BuildConfig.VERSION_NAME
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url(LATEST_RELEASE_API)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "HyperBar/$currentVersion")
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext UpdateCheckResult.Error("GitHub 返回 HTTP ${resp.code}")
                }
                val body = resp.body?.string().orEmpty()
                val parsed = parseReleaseJson(body)
                    ?: return@withContext UpdateCheckResult.Error("未解析到有效的版本信息")

                if (isNewerVersion(remote = parsed.tagName, current = currentVersion)) {
                    UpdateCheckResult.UpdateAvailable(parsed)
                } else {
                    UpdateCheckResult.UpToDate(
                        currentVersion = normalizeVersion(currentVersion),
                        latestVersion = parsed.versionName
                    )
                }
            }
        } catch (t: Throwable) {
            UpdateCheckResult.Error(t.message ?: "网络连接失败")
        }
    }

    internal fun parseReleaseJson(json: String): ReleaseUpdateInfo? {
        if (json.isBlank()) return null
        return try {
            val root = JSONObject(json)
            val tagName = root.optString("tag_name").trim()
            if (tagName.isEmpty()) return null
            val versionName = normalizeVersion(tagName)
            val title = root.optString("name").trim().ifEmpty { tagName }
            val changelog = root.optString("body").trim().ifEmpty { "暂无更新说明，点击查看 GitHub Release 详情。" }
            val htmlUrl = root.optString("html_url").trim()
                .ifEmpty { "https://github.com/$REPO_OWNER/$REPO_NAME/releases/tag/$tagName" }
            val publishedDate = root.optString("published_at").trim().take(10)

            var apkUrl = ""
            var apkSize = 0L
            val assets = root.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name")
                    val dlUrl = asset.optString("browser_download_url")
                    if (name.endsWith(".apk", ignoreCase = true) && dlUrl.isNotBlank()) {
                        apkUrl = dlUrl
                        apkSize = asset.optLong("size", 0L)
                        break
                    }
                }
            }

            ReleaseUpdateInfo(
                tagName = tagName,
                versionName = versionName,
                title = title,
                changelog = changelog,
                releasePageUrl = htmlUrl,
                apkDownloadUrl = apkUrl.ifEmpty { htmlUrl },
                apkSizeBytes = apkSize,
                publishedDate = publishedDate
            )
        } catch (_: Throwable) {
            null
        }
    }

    fun normalizeVersion(raw: String): String {
        val trimmed = raw.trim().removePrefix("v").removePrefix("V")
        return trimmed.substringBefore('-').substringBefore('+').trim()
    }

    /**
     * Compares dotted numeric semantic versions (e.g. "v1.10.0" > "1.2.1", "1.2.1" > "1.2.0").
     */
    fun isNewerVersion(remote: String, current: String): Boolean {
        val rParts = parseNumericSegments(normalizeVersion(remote))
        val cParts = parseNumericSegments(normalizeVersion(current))
        if (rParts.isEmpty() || cParts.isEmpty()) return false
        val maxLen = maxOf(rParts.size, cParts.size)
        for (i in 0 until maxLen) {
            val rv = rParts.getOrElse(i) { 0 }
            val cv = cParts.getOrElse(i) { 0 }
            if (rv != cv) return rv > cv
        }
        val (rRank, rNum) = parsePrerelease(remote)
        val (cRank, cNum) = parsePrerelease(current)
        if (rRank != cRank) return rRank > cRank
        return rNum > cNum
    }

    private fun parseNumericSegments(version: String): List<Int> {
        if (version.isBlank()) return emptyList()
        return version.split('.').mapNotNull { seg ->
            seg.takeWhile { it.isDigit() }.toIntOrNull()
        }
    }

    private val versionCoreRegex = Regex("""^\d+(?:\.\d+)*(.*)$""")
    private val digitsRegex = Regex("""(\d+)""")

    private fun parsePrerelease(raw: String): Pair<Int, Int> {
        val core = raw.trim().removePrefix("v").removePrefix("V").substringBefore('+').trim()
        val match = versionCoreRegex.matchEntire(core) ?: return Int.MAX_VALUE to 0
        val suffix = match.groupValues[1].trimStart('-', '.', '_', ' ').lowercase()
        if (suffix.isEmpty()) return Int.MAX_VALUE to 0
        val rank = when {
            suffix.startsWith("rc") -> 3
            suffix.startsWith("beta") || (suffix.startsWith("b") && suffix.drop(1).all { it.isDigit() }) -> 2
            suffix.startsWith("alpha") || (suffix.startsWith("a") && suffix.drop(1).all { it.isDigit() }) -> 1
            else -> 0
        }
        val num = digitsRegex.find(suffix)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        return rank to num
    }
}
