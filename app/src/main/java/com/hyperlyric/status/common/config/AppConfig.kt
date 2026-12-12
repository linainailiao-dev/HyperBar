package com.hyperlyric.status.common.config

import com.hyperlyric.status.combinedstatus.model.CombinedStatusConfig
import com.hyperlyric.status.lyric.model.LyricConfig
import com.hyperlyric.status.notifgrid.model.NotifGridConfig
import org.json.JSONException
import org.json.JSONObject

/** Keep lyric fields at the root for existing preferences and SystemUI IPC. */
data class AppConfig(
    val lyric: LyricConfig = LyricConfig(),
    val notifGrid: NotifGridConfig = NotifGridConfig(),
    val combinedStatus: CombinedStatusConfig = CombinedStatusConfig()
) {
    fun toJson(): String = lyric.toJsonObject()
        .put("notifGrid", notifGrid.toJsonObject())
        .put("combinedStatus", combinedStatus.toJsonObject())
        .toString()

    companion object {
        fun fromJson(json: String?): AppConfig {
            if (json.isNullOrBlank()) return AppConfig()
            return try {
                val obj = JSONObject(json)
                AppConfig(
                    lyric = LyricConfig.fromJsonObject(obj),
                    notifGrid = NotifGridConfig.fromJsonObject(obj.optJSONObject("notifGrid")),
                    combinedStatus = CombinedStatusConfig.fromJsonObject(obj.optJSONObject("combinedStatus"))
                )
            } catch (_: JSONException) {
                AppConfig()
            }
        }
    }
}
