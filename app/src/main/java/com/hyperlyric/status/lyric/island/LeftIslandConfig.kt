package com.hyperlyric.status.lyric.island

import org.json.JSONObject

enum class LeftIslandStyle(val id: String, val label: String) {
    PURE_BLACK("pure_black", "纯粹黑岛"),
    ALBUM_GLOW("album_glow", "取色微光黑岛"),
    FROSTED_DARK("frosted_dark", "磨砂黑玻岛");

    companion object {
        fun fromId(id: String?): LeftIslandStyle =
            entries.firstOrNull { it.id == id } ?: PURE_BLACK
    }
}

enum class LeftIslandClickAction(val id: String, val label: String) {
    OPEN_MUSIC_APP("open_music_app", "打开音乐 App"),
    OPEN_CONTROL_CENTER("open_control_center", "打开系统控制中心"),
    TOGGLE_PLAY_PAUSE("toggle_play_pause", "播放 / 暂停"),
    NONE("none", "关闭点击");

    companion object {
        fun fromId(id: String?): LeftIslandClickAction =
            entries.firstOrNull { it.id == id } ?: OPEN_MUSIC_APP
    }
}

data class LeftIslandConfig(
    val enabled: Boolean = false,
    val style: LeftIslandStyle = LeftIslandStyle.PURE_BLACK,
    val clickAction: LeftIslandClickAction = LeftIslandClickAction.OPEN_MUSIC_APP,
    val takeoverNativeMusicIsland: Boolean = true,
    val showAlbumCover: Boolean = true,
    val squareAlbumCover: Boolean = false,
    val showAudioWave: Boolean = true,
    val heightDp: Float = 28f
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("enabled", enabled)
        put("style", style.id)
        put("clickActionV2", clickAction.id)
        put("takeoverNativeMusicIsland", takeoverNativeMusicIsland)
        put("showAlbumCover", showAlbumCover)
        put("squareAlbumCoverV2", squareAlbumCover)
        put("showAudioWave", showAudioWave)
        put("heightDp", heightDp.toDouble())
    }

    companion object {
        fun fromJsonObject(obj: JSONObject?): LeftIslandConfig {
            if (obj == null) return LeftIslandConfig()
            return LeftIslandConfig(
                enabled = obj.optBoolean("enabled", false),
                style = LeftIslandStyle.fromId(obj.optString("style")),
                clickAction = LeftIslandClickAction.fromId(obj.optString("clickActionV2")),
                takeoverNativeMusicIsland = obj.optBoolean("takeoverNativeMusicIsland", true),
                showAlbumCover = obj.optBoolean("showAlbumCover", true),
                squareAlbumCover = obj.optBoolean("squareAlbumCoverV2", false),
                showAudioWave = obj.optBoolean("showAudioWave", true),
                heightDp = obj.optDouble("heightDp", 28.0).toFloat().coerceIn(24f, 34f)
            )
        }
    }
}
