package com.hyperlyric.status.common.systemui.coordinator

import com.hyperlyric.status.lyric.model.LyricConfig

/** One live line has exactly one producer. UI labels are not identifiers. */
internal enum class LiveSource(val label: String) {
    NOTIFICATION("系统通知歌词"), CAR("车载蓝牙歌词");

    fun enabledIn(config: LyricConfig): Boolean = config.enabled && when (this) {
        NOTIFICATION -> config.enableNotificationLyric
        CAR -> config.enableCarLyric
    }
}

internal data class LiveLyric(
    val source: LiveSource,
    val packageName: String,
    val main: String,
    val sub: String,
    val notificationKey: String? = null
)

/** Keep only the most recent sentence per source for the current song and session, in arrival order. */
internal class LiveLyrics {
    private val candidates = LinkedHashMap<LiveSource, LiveLyric>()
    val latest: LiveLyric? get() = candidates.values.lastOrNull()

    // Notification callbacks can already be queued when the player changes, even for the same package.
    @Volatile var generation: Long = 0L
        private set

    fun clear() {
        generation++
        candidates.clear()
    }

    fun accept(line: LiveLyric) {
        candidates.remove(line.source)
        candidates[line.source] = line
    }

    fun removeNotification(pkg: String, key: String): Boolean {
        val line = candidates[LiveSource.NOTIFICATION] ?: return false
        if (line.packageName != pkg || line.notificationKey != key) return false
        val wasLatest = latest === line
        candidates.remove(LiveSource.NOTIFICATION)
        return wasLatest
    }

    fun discardDisabled(config: LyricConfig): Boolean {
        val previous = latest
        candidates.keys.removeAll { !it.enabledIn(config) }
        return previous !== latest
    }
}

internal const val EMBEDDED_LYRIC_SOURCE = "媒体元数据 LRC"
internal const val EXTERNAL_LABEL = "外部协议 (SuperLyric/广播)"

internal data class ExternalLyric(val main: String, val sub: String, val receivedAt: Long, val durationMs: Long = 4000L) {
    fun isActive(config: LyricConfig, now: Long) = config.enabled && config.enableExternalProtocol &&
        now - receivedAt in 0L until TIMEOUT_MS

    companion object {
        const val TIMEOUT_MS = 15_000L
    }
}
