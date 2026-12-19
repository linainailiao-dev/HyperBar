package com.hyperlyric.status.common.config

import com.hyperlyric.status.combinedstatus.model.CombinedStatusConfig
import com.hyperlyric.status.customclock.model.CustomClockConfig
import com.hyperlyric.status.lyric.model.LyricConfig
import com.hyperlyric.status.notifgrid.model.NotifGridConfig
import com.hyperlyric.status.statusbarorder.model.StatusBarOrderConfig
import com.hyperlyric.status.statusgrid.model.StatusIconGridConfig
import org.json.JSONException
import org.json.JSONObject

/** Keep lyric fields at the root for existing preferences and SystemUI IPC. */
data class AppConfig(
    val lyric: LyricConfig = LyricConfig(),
    val notifGrid: NotifGridConfig = NotifGridConfig(),
    val statusIconGrid: StatusIconGridConfig = StatusIconGridConfig(),
    val combinedStatus: CombinedStatusConfig = CombinedStatusConfig(),
    val statusBarOrder: StatusBarOrderConfig = StatusBarOrderConfig(),
    val customClock: CustomClockConfig = CustomClockConfig(),
    val showClockSeconds: Boolean = false
) {
    fun toJson(): String = lyric.toJsonObject()
        .put("notifGrid", notifGrid.toJsonObject())
        .put("statusIconGrid", statusIconGrid.toJsonObject())
        .put("combinedStatus", combinedStatus.toJsonObject())
        .put("statusBarOrder", statusBarOrder.toJsonObject())
        .put("customClock", customClock.toJsonObject())
        .put("showClockSeconds", showClockSeconds)
        .toString()

    /** Never expose the legacy personal style library, even before first opening the projects page. */
    fun toSystemUiJson(): String = if (customClock.savedStyles.isEmpty()) toJson()
        else copy(customClock = customClock.copy(savedStyles = emptyList())).toJson()

    companion object {
        fun fromJson(json: String?): AppConfig {
            if (json.isNullOrBlank()) return AppConfig()
            return try {
                val obj = JSONObject(json)
                AppConfig(
                    lyric = LyricConfig.fromJsonObject(obj),
                    notifGrid = NotifGridConfig.fromJsonObject(obj.optJSONObject("notifGrid")),
                    statusIconGrid = StatusIconGridConfig.fromJsonObject(obj.optJSONObject("statusIconGrid")),
                    combinedStatus = CombinedStatusConfig.fromJsonObject(obj.optJSONObject("combinedStatus")),
                    statusBarOrder = StatusBarOrderConfig.fromJsonObject(obj.optJSONObject("statusBarOrder")),
                    customClock = CustomClockConfig.fromJsonObject(obj.optJSONObject("customClock")),
                    showClockSeconds = obj.optBoolean("showClockSeconds", false)
                )
            } catch (_: JSONException) {
                AppConfig()
            }
        }
    }
}
