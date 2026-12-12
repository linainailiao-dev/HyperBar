package com.hyperlyric.status.home.theme

import org.json.JSONObject

enum class AppThemeMode(val id: String, val label: String) {
    SYSTEM("system", "跟随系统"),
    LIGHT("light", "浅色"),
    DARK("dark", "深色");

    companion object {
        fun fromId(id: String?): AppThemeMode =
            entries.firstOrNull { it.id == id } ?: SYSTEM
    }
}

enum class AppColorSeed(val id: String, val label: String, val previewHex: Long) {
    HYPER_BLUE("hyper_blue", "澎湃蓝", 0xFF3A7AFE),
    MINT_TEAL("mint_teal", "青翠绿", 0xFF0E9F6E),
    IRIS_VIOLET("iris_violet", "鸢尾紫", 0xFF7C5CFF),
    SUNSET_CORAL("sunset_coral", "暖橘红", 0xFFE86A33);

    companion object {
        fun fromId(id: String?): AppColorSeed =
            entries.firstOrNull { it.id == id } ?: HYPER_BLUE
    }
}

data class AppThemeConfig(
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val colorSeed: AppColorSeed = AppColorSeed.HYPER_BLUE
) {
    fun toJson(): String = JSONObject().apply {
        put("themeMode", themeMode.id)
        put("dynamicColor", dynamicColor)
        put("colorSeed", colorSeed.id)
    }.toString()

    companion object {
        fun fromJson(json: String?): AppThemeConfig {
            if (json.isNullOrBlank()) return AppThemeConfig()
            return try {
                val obj = JSONObject(json)
                AppThemeConfig(
                    themeMode = AppThemeMode.fromId(obj.optString("themeMode")),
                    dynamicColor = obj.optBoolean("dynamicColor", true),
                    colorSeed = AppColorSeed.fromId(obj.optString("colorSeed"))
                )
            } catch (_: Throwable) {
                AppThemeConfig()
            }
        }
    }
}
