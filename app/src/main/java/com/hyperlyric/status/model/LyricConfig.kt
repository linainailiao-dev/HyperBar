package com.hyperlyric.status.model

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

data class LyricConfig(
    val enabled: Boolean = true,
    val hideClock: Boolean = true,
    val animateClockSwitch: Boolean = true,
    val hideNotificationIcons: Boolean = true,
    val islandAvoidanceMode: IslandAvoidanceMode = IslandAvoidanceMode.SHRINK,
    val animationMode: AnimationMode = AnimationMode.SLIDE_UP,
    val swapDurationMs: Int = 320,
    val scrollSpeedDpPerSec: Float = 42f,
    val infiniteMarquee: Boolean = true,
    val syncScrollToLyric: Boolean = true,
    val karaokeEnabled: Boolean = true,
    val glassPillEnabled: Boolean = false,
    val showTranslation: Boolean = true,
    val mainTextSizeSp: Float = 11.5f,
    val subTextSizeSp: Float = 9.0f,
    val lineGapDp: Float = 1.5f,
    val maxWidthDp: Int = 152,
    val subOpacity: Float = 0.78f,
    val enableOnlineLookup: Boolean = true,
    val enableNotificationLyric: Boolean = true,
    val enableCarLyric: Boolean = true,
    val enableExternalProtocol: Boolean = true,
    val enableAutoCalibration: Boolean = true,
    val lyricOffsetMs: Int = 0,
    val hideWhenPausedDelayMs: Int = 600,
    val notifGrid: NotifGridConfig = NotifGridConfig(),
    val leftIsland: LeftIslandConfig = LeftIslandConfig()
) {
    fun toJson(): String {
        val obj = JSONObject()
        obj.put("enabled", enabled)
        obj.put("hideClock", hideClock)
        obj.put("animateClockSwitch", animateClockSwitch)
        obj.put("hideNotificationIcons", hideNotificationIcons)
        obj.put("islandAvoidanceMode", islandAvoidanceMode.id)
        obj.put("animationMode", animationMode.id)
        obj.put("swapDurationMs", swapDurationMs)
        obj.put("scrollSpeedDpPerSec", scrollSpeedDpPerSec.toDouble())
        obj.put("infiniteMarquee", infiniteMarquee)
        obj.put("syncScrollToLyric", syncScrollToLyric)
        obj.put("karaokeEnabled", karaokeEnabled)
        obj.put("glassPillEnabled", glassPillEnabled)
        obj.put("showTranslation", showTranslation)
        obj.put("mainTextSizeSp", mainTextSizeSp.toDouble())
        obj.put("subTextSizeSp", subTextSizeSp.toDouble())
        obj.put("lineGapDp", lineGapDp.toDouble())
        obj.put("maxWidthDp", maxWidthDp)
        obj.put("subOpacity", subOpacity.toDouble())
        obj.put("enableOnlineLookup", enableOnlineLookup)
        obj.put("enableNotificationLyric", enableNotificationLyric)
        obj.put("enableCarLyric", enableCarLyric)
        obj.put("enableExternalProtocol", enableExternalProtocol)
        obj.put("enableAutoCalibration", enableAutoCalibration)
        obj.put("lyricOffsetMs", lyricOffsetMs)
        obj.put("hideWhenPausedDelayMs", hideWhenPausedDelayMs)
        obj.put("notifGrid", notifGrid.toJsonObject())
        obj.put("leftIsland", leftIsland.toJsonObject())
        return obj.toString()
    }

    companion object {
        fun fromJson(json: String?): LyricConfig {
            if (json.isNullOrBlank()) return LyricConfig()
            return try {
                val obj = JSONObject(json)
                LyricConfig(
                    enabled = obj.optBoolean("enabled", true),
                    hideClock = obj.optBoolean("hideClock", true),
                    animateClockSwitch = obj.optBoolean("animateClockSwitch", true),
                    hideNotificationIcons = obj.optBoolean("hideNotificationIcons", true),
                    islandAvoidanceMode = IslandAvoidanceMode.fromId(obj.optString("islandAvoidanceMode")),
                    animationMode = AnimationMode.fromId(obj.optString("animationMode")),
                    swapDurationMs = obj.optInt("swapDurationMs", 320).coerceIn(180, 600),
                    scrollSpeedDpPerSec = obj.optDouble("scrollSpeedDpPerSec", 42.0).toFloat().coerceIn(20f, 90f),
                    infiniteMarquee = obj.optBoolean("infiniteMarquee", true),
                    syncScrollToLyric = obj.optBoolean("syncScrollToLyric", true),
                    karaokeEnabled = obj.optBoolean("karaokeEnabled", true),
                    glassPillEnabled = obj.optBoolean("glassPillEnabled", false),
                    showTranslation = obj.optBoolean("showTranslation", true),
                    mainTextSizeSp = obj.optDouble("mainTextSizeSp", 11.5).toFloat().coerceIn(9.5f, 14.0f),
                    subTextSizeSp = obj.optDouble("subTextSizeSp", 9.0).toFloat().coerceIn(7.5f, 12.0f),
                    lineGapDp = obj.optDouble("lineGapDp", 1.5).toFloat().coerceIn(0f, 4.0f),
                    maxWidthDp = obj.optInt("maxWidthDp", 152).coerceIn(88, 220),
                    subOpacity = obj.optDouble("subOpacity", 0.78).toFloat().coerceIn(0.45f, 1.0f),
                    enableOnlineLookup = obj.optBoolean("enableOnlineLookup", true),
                    enableNotificationLyric = obj.optBoolean("enableNotificationLyric", true),
                    enableCarLyric = obj.optBoolean("enableCarLyric", true),
                    enableExternalProtocol = obj.optBoolean("enableExternalProtocol", true),
                    enableAutoCalibration = obj.optBoolean("enableAutoCalibration", true),
                    lyricOffsetMs = obj.optInt("lyricOffsetMs", 0).coerceIn(-3000, 3000),
                    hideWhenPausedDelayMs = obj.optInt("hideWhenPausedDelayMs", 600).coerceIn(0, 5000),
                    notifGrid = NotifGridConfig.fromJsonObject(obj.optJSONObject("notifGrid")),
                    leftIsland = LeftIslandConfig.fromJsonObject(obj.optJSONObject("leftIsland"))
                )
            } catch (_: Throwable) {
                LyricConfig()
            }
        }
    }
}
