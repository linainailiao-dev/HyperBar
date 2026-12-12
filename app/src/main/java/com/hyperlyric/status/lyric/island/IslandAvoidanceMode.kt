package com.hyperlyric.status.lyric.island

enum class IslandAvoidanceMode(
    val id: String,
    val label: String,
    val description: String
) {
    SHRINK("shrink", "自动缩窄避让", "超级岛显示时自动缩窄歌词最大宽度"),
    HIDE("hide", "显示岛时暂隐", "超级岛激活时临时隐藏歌词并恢复时钟"),
    NONE("none", "不避让", "保持当前歌词宽度与显隐状态");

    companion object {
        fun fromId(id: String?): IslandAvoidanceMode =
            entries.firstOrNull { it.id == id } ?: SHRINK
    }
}
