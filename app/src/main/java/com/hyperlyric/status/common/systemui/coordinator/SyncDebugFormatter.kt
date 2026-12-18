package com.hyperlyric.status.common.systemui.coordinator

import com.hyperlyric.status.lyric.model.TimedLyricTrack

/** Formats the single-line lyric sync diagnostic summary shown in the companion app. */
internal object SyncDebugFormatter {
    fun format(
        packageName: String,
        isTestMode: Boolean,
        isExternal: Boolean,
        track: TimedLyricTrack?,
        lineIndex: Int,
        activeSourceLabel: String,
        lookupTag: String,
        positionMs: Long,
        lyricOffsetMs: Long
    ): String {
        val playerLabel = when {
            packageName.contains("netease") -> "网易云"
            packageName.contains("qqmusic") -> "QQ音乐"
            packageName.contains("kugou") -> "酷狗"
            packageName.contains("apple") -> "AppleMusic"
            packageName.contains("luna") -> "汽水音乐"
            packageName == "com.miui.player" -> "小米音乐"
            packageName.isNotBlank() -> packageName.substringAfterLast('.')
            else -> "无播放器"
        }
        val curLine = track?.lines?.getOrNull(lineIndex)
        val mode = when {
            track == null -> "无时间轴"
            curLine?.hasWordTimings ?: track.lines.any { it.hasWordTimings } -> "逐字"
            else -> "逐行"
        }
        val source = track?.source ?: activeSourceLabel
        val status = if (isTestMode || isExternal) "" else lookupTag
        val lineTs = if (curLine != null) formatMs(curLine.timeMs) else "--:--"
        val manual = if (lyricOffsetMs > 0L) "+$lyricOffsetMs" else lyricOffsetMs.toString()
        val player = if (isTestMode) "演示" else playerLabel
        // source includes both catalogues and 同轴校验 / 对齐±Nms when a word track was verified.
        return "$player · $source$status · $mode · 播放 ${formatMs(positionMs)} / 词行 $lineTs · 手动${manual}ms"
    }

    fun formatMs(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val sec = clamped / 1000L
        val m = sec / 60L
        val s = sec % 60L
        return "%02d:%02d.%03d".format(m, s, clamped % 1000L)
    }
}
