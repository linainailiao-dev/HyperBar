package com.hyperlyric.status.lyric.model

import com.hyperlyric.status.lyric.island.IslandAvoidanceMode
import com.hyperlyric.status.lyric.island.LeftIslandConfig
import org.json.JSONObject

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
    val mainFontWeight: Int = 700,
    val subFontWeight: Int = 400,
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
    val leftIsland: LeftIslandConfig = LeftIslandConfig(),
    val lyricColors: LyricColors = LyricColors()
) {
    fun toJsonObject(): JSONObject {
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
        obj.put("mainFontWeight", mainFontWeight)
        obj.put("subFontWeight", subFontWeight)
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
        obj.put("leftIsland", leftIsland.toJsonObject())
        obj.put("lyricColors", lyricColors.toJsonObject())
        return obj
    }

    companion object {
        const val MIN_FONT_WEIGHT = 300
        const val MAX_FONT_WEIGHT = 900

        fun normalizeFontWeight(weight: Int): Int = weight.coerceIn(MIN_FONT_WEIGHT, MAX_FONT_WEIGHT)

        fun fromJsonObject(obj: JSONObject): LyricConfig = LyricConfig(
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
            mainFontWeight = normalizeFontWeight(obj.optInt("mainFontWeight", 700)),
            subFontWeight = normalizeFontWeight(obj.optInt("subFontWeight", 400)),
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
            leftIsland = LeftIslandConfig.fromJsonObject(obj.optJSONObject("leftIsland")),
            lyricColors = LyricColors.fromJsonObject(obj.optJSONObject("lyricColors"))
        )
    }
}
