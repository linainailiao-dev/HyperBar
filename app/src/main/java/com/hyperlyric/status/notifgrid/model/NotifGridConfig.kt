package com.hyperlyric.status.notifgrid.model

import com.hyperlyric.status.common.model.NotifGridMode
import org.json.JSONObject

data class NotifGridConfig(
    val enabled: Boolean = false,
    val mode: NotifGridMode = NotifGridMode.CLEAN_2X2,
    val miniIconSizeDp: Float = 9.0f,
    val cellGapDp: Float = 1.5f,
    val groupGapDp: Float = 5.0f,
    val maxGroups: Int = 2,
    val compactTwoIcons: Boolean = false
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("enabled", enabled)
        put("mode", mode.id)
        put("miniIconSizeDp", miniIconSizeDp.toDouble())
        put("cellGapDp", cellGapDp.toDouble())
        put("groupGapDp", groupGapDp.toDouble())
        put("maxGroups", maxGroups)
        put("compactTwoIcons", compactTwoIcons)
    }

    companion object {
        fun fromJsonObject(obj: JSONObject?): NotifGridConfig {
            if (obj == null) return NotifGridConfig()
            return NotifGridConfig(
                enabled = obj.optBoolean("enabled", false),
                mode = NotifGridMode.fromId(obj.optString("mode")),
                miniIconSizeDp = obj.optDouble("miniIconSizeDp", 9.0).toFloat().coerceIn(7.0f, 11.0f),
                cellGapDp = obj.optDouble("cellGapDp", 1.5).toFloat().coerceIn(1.0f, 3.5f),
                groupGapDp = obj.optDouble("groupGapDp", 5.0).toFloat().coerceIn(3.0f, 10.0f),
                maxGroups = obj.optInt("maxGroups", 2).coerceIn(1, 3),
                compactTwoIcons = obj.optBoolean("compactTwoIcons", false)
            )
        }
    }
}
