package com.hyperlyric.status.statusgrid.model

import com.hyperlyric.status.notifgrid.model.NotifGridMode
import org.json.JSONObject

/** Feature gate keeping the right-side 4-in-1 status icon implementation in place while hidden from UI/runtime. */
internal const val STATUS_ICON_GRID_VISIBLE: Boolean = false

/**
 * Independent configuration for the right-side 2x2 ("four-in-one") system status icon cluster
 * (Bluetooth, Alarm, Mute/Vibrate, NFC, VPN, Hotspot, Headset, DND, Location, etc.).
 * Reuses [NotifGridMode] so left notification icons and right system status icons share consistent styles.
 */
data class StatusIconGridConfig(
    val enabled: Boolean = false,
    val mode: NotifGridMode = NotifGridMode.CLEAN_2X2,
    val miniIconSizeDp: Float = 8.5f,
    val cellGapDp: Float = 1.5f,
    val groupGapDp: Float = 4.5f,
    val maxGroups: Int = 2,
    val compactTwoIcons: Boolean = false,
    val avoidIsland: Boolean = true
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("enabled", enabled)
        put("mode", mode.id)
        put("miniIconSizeDp", miniIconSizeDp.toDouble())
        put("cellGapDp", cellGapDp.toDouble())
        put("groupGapDp", groupGapDp.toDouble())
        put("maxGroups", maxGroups)
        put("compactTwoIcons", compactTwoIcons)
        put("avoidIsland", avoidIsland)
    }

    companion object {
        fun fromJsonObject(obj: JSONObject?): StatusIconGridConfig {
            if (obj == null) return StatusIconGridConfig()
            return StatusIconGridConfig(
                enabled = obj.optBoolean("enabled", false),
                mode = NotifGridMode.fromId(obj.optString("mode")),
                miniIconSizeDp = obj.optDouble("miniIconSizeDp", 8.5).toFloat().coerceIn(6.5f, 10.5f),
                cellGapDp = obj.optDouble("cellGapDp", 1.5).toFloat().coerceIn(1.0f, 3.5f),
                groupGapDp = obj.optDouble("groupGapDp", 4.5).toFloat().coerceIn(3.0f, 10.0f),
                maxGroups = obj.optInt("maxGroups", 2).coerceIn(1, 3),
                compactTwoIcons = obj.optBoolean("compactTwoIcons", false),
                avoidIsland = obj.optBoolean("avoidIsland", true)
            )
        }
    }
}
