package com.hyperlyric.status.lyric.model

import org.json.JSONObject

/** Null channels keep their system or motion-specific tint. */
data class LyricColors(
    val main: Int? = null,
    val unsung: Int? = null,
    val translation: Int? = null
) {
    fun toJsonObject() = JSONObject().apply {
        main?.let { put("main", it) }
        unsung?.let { put("unsung", it) }
        translation?.let { put("translation", it) }
    }

    companion object {
        fun fromJsonObject(obj: JSONObject?): LyricColors {
            fun read(key: String) = (obj?.opt(key) as? Number)?.toInt()?.or(0xFF000000.toInt())
            return LyricColors(read("main"), read("unsung"), read("translation"))
        }
    }
}
