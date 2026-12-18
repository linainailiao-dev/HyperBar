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

internal data class LiveLyric(val source: LiveSource, val packageName: String, val main: String, val sub: String)

internal const val EMBEDDED_LYRIC_SOURCE = "媒体元数据 LRC"
internal const val EXTERNAL_LABEL = "外部协议 (SuperLyric/广播)"

internal data class ExternalLyric(val main: String, val sub: String, val receivedAt: Long) {
    fun isActive(config: LyricConfig, now: Long) = config.enabled && config.enableExternalProtocol &&
        now - receivedAt in 0L until TIMEOUT_MS

    companion object {
        const val TIMEOUT_MS = 15_000L
    }
}
