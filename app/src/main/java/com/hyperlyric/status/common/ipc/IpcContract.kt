package com.hyperlyric.status.common.ipc

import android.net.Uri
import org.json.JSONObject

object IpcContract {
    const val MODULE_PACKAGE = "com.hyperlyric.status"
    const val SYSTEMUI_PACKAGE = "com.android.systemui"

    const val PROVIDER_AUTHORITY = "com.hyperlyric.status.provider"
    val PROVIDER_URI: Uri = Uri.parse("content://$PROVIDER_AUTHORITY")

    // ContentProvider.call methods
    const val METHOD_GET_CONFIG = "get_config"
    const val METHOD_MATCH_LYRIC = "match_lyric_async"
    const val METHOD_CANCEL_MATCH = "cancel_lyric_match"
    const val KEY_RECEIVER = "lyric_receiver"
    const val KEY_ACCEPTED = "accepted"
    const val KEY_EXPLICIT_REMATCH = "explicit_rematch"
    const val MATCH_PREVIEW = 1
    const val MATCH_COMPLETE = 2
    const val METHOD_REPORT_STATUS = "report_status"
    const val METHOD_GET_STATUS = "get_status"

    // Bundle keys
    const val KEY_CONFIG_JSON = "config_json"
    const val KEY_PROBE_ID = "probe_id"
    const val KEY_CONFIG_ID = "config_id"
    const val KEY_CLOCK_BASE = "clock_base"
    const val KEY_CLOCK_FRAME = "clock_frame"
    const val KEY_CLOCK_NODE = "clock_node"
    const val KEY_CLOCK_X = "clock_x"
    const val KEY_CLOCK_Y = "clock_y"
    const val KEY_CLOCK_REST_X = "clock_rest_x"
    const val KEY_STATUS_JSON = "status_json"
    const val KEY_RESTART_REQUEST = "restart_request"
    const val KEY_RESTART_APPROVED = "restart_approved"
    const val KEY_LYRIC_JSON = "lyric_json"
    const val KEY_TITLE = "title"
    const val KEY_ARTIST = "artist"
    const val KEY_ALBUM = "album"
    const val KEY_DURATION_MS = "duration_ms"
    const val KEY_PACKAGE_NAME = "package_name"

    // Broadcast actions
    const val ACTION_CONFIG_CHANGED = "com.hyperlyric.status.ACTION_CONFIG_CHANGED"
    const val ACTION_CLOCK_POSITION = "com.hyperlyric.status.ACTION_CLOCK_POSITION"
    const val ACTION_TEST_LYRIC = "com.hyperlyric.status.ACTION_TEST_LYRIC"
    const val ACTION_STOP_TEST = "com.hyperlyric.status.ACTION_STOP_TEST"
    const val ACTION_PING_SYSTEMUI = "com.hyperlyric.status.ACTION_PING_SYSTEMUI"
    const val ACTION_REMATCH_LYRIC = "com.hyperlyric.status.ACTION_REMATCH_LYRIC"
    const val ACTION_EXTERNAL_LYRIC = "com.hyperlyric.status.ACTION_EXTERNAL_LYRIC"

    // Common external lyric protocol broadcasts (SuperLyric / LyricGetter / StatusBarLyric compatible)
    const val ACTION_LYRIC_SERVER_COMPAT = "Lyric_Server"

    // Extras for test/external lyric broadcasts
    const val EXTRA_MAIN = "main"
    const val EXTRA_SUB = "sub"
    const val EXTRA_SOURCE = "source"
    const val EXTRA_DURATION_MS = "duration_ms"
    const val EXTRA_TRACK_JSON = "track_json"
    const val EXTRA_PLAYING = "playing"
    const val EXTRA_SONG_INDEX = "song_index"
}

data class SystemUiStatus(
    val connected: Boolean = false,
    val systemUiPid: Int = -1,
    val timestampMs: Long = 0L,
    val statusBarBound: Boolean = false,
    val clockHooked: Boolean = false,
    val darkHooked: Boolean = false,
    val islandHooked: Boolean = false,
    val notifHooked: Boolean = false,
    val notifGridHooked: Boolean = false,
    val statusGridHooked: Boolean = false,
    val mediaHooked: Boolean = false,
    val activeSource: String = "无",
    val currentTrackTitle: String = "",
    val currentMainLine: String = "",
    val currentSubLine: String = "",
    val calibrationOffsetMs: Long = 0L,
    val islandDebugInfo: String = "",
    val widthDebugInfo: String = "",
    val combinedStatusInfo: String = "",
    val notifGridDebugInfo: String = "",
    val statusGridDebugInfo: String = "",
    val syncDebugInfo: String = "",
    val frameworkInfo: String = "",
    val lastError: String = "",
    val probeId: Long = 0L,
    val appliedConfigId: Long = 0L,
    val supportsClockPosition: Boolean = false,
    val clockSecondsAttached: Boolean = false,
    val customClockAttached: Boolean = false,
    // The companion owns these two labels. Incoming reports cannot set them.
    val probeMessage: String = "",
    val deliveryMessage: String = ""
) {
    // A heartbeat can arrive while all bar features are idle or the host is being replaced.
    val isSystemUiConnected: Boolean get() = connected && systemUiPid > 0

    fun toJson(): String {
        val obj = JSONObject()
        obj.put("connected", connected)
        obj.put("systemUiPid", systemUiPid)
        obj.put("timestampMs", timestampMs)
        obj.put("statusBarBound", statusBarBound)
        obj.put("clockHooked", clockHooked)
        obj.put("darkHooked", darkHooked)
        obj.put("islandHooked", islandHooked)
        obj.put("notifHooked", notifHooked)
        obj.put("notifGridHooked", notifGridHooked)
        obj.put("statusGridHooked", statusGridHooked)
        obj.put("mediaHooked", mediaHooked)
        obj.put("activeSource", activeSource)
        obj.put("currentTrackTitle", currentTrackTitle)
        obj.put("currentMainLine", currentMainLine)
        obj.put("currentSubLine", currentSubLine)
        obj.put("calibrationOffsetMs", calibrationOffsetMs)
        obj.put("islandDebugInfo", islandDebugInfo)
        obj.put("widthDebugInfo", widthDebugInfo)
        obj.put("combinedStatusInfo", combinedStatusInfo)
        obj.put("notifGridDebugInfo", notifGridDebugInfo)
        obj.put("statusGridDebugInfo", statusGridDebugInfo)
        obj.put("syncDebugInfo", syncDebugInfo)
        obj.put("frameworkInfo", frameworkInfo)
        obj.put("lastError", lastError)
        obj.put("probeId", probeId)
        obj.put("appliedConfigId", appliedConfigId)
        obj.put("supportsClockPosition", supportsClockPosition)
        obj.put("clockSecondsAttached", clockSecondsAttached)
        obj.put("customClockAttached", customClockAttached)
        return obj.toString()
    }

    companion object {
        fun fromJson(json: String?): SystemUiStatus {
            if (json.isNullOrBlank()) return SystemUiStatus()
            return try {
                val obj = JSONObject(json)
                SystemUiStatus(
                    connected = obj.optBoolean("connected", false),
                    systemUiPid = obj.optInt("systemUiPid", -1),
                    timestampMs = obj.optLong("timestampMs", 0L),
                    statusBarBound = obj.optBoolean("statusBarBound", false),
                    clockHooked = obj.optBoolean("clockHooked", false),
                    darkHooked = obj.optBoolean("darkHooked", false),
                    islandHooked = obj.optBoolean("islandHooked", false),
                    notifHooked = obj.optBoolean("notifHooked", false),
                    notifGridHooked = obj.optBoolean("notifGridHooked", false),
                    statusGridHooked = obj.optBoolean("statusGridHooked", false),
                    mediaHooked = obj.optBoolean("mediaHooked", false),
                    activeSource = obj.optString("activeSource", "无"),
                    currentTrackTitle = obj.optString("currentTrackTitle", ""),
                    currentMainLine = obj.optString("currentMainLine", ""),
                    currentSubLine = obj.optString("currentSubLine", ""),
                    calibrationOffsetMs = obj.optLong("calibrationOffsetMs", 0L),
                    islandDebugInfo = obj.optString("islandDebugInfo", ""),
                    widthDebugInfo = obj.optString("widthDebugInfo", ""),
                    combinedStatusInfo = obj.optString("combinedStatusInfo", ""),
                    notifGridDebugInfo = obj.optString("notifGridDebugInfo", ""),
                    statusGridDebugInfo = obj.optString("statusGridDebugInfo", ""),
                    syncDebugInfo = obj.optString("syncDebugInfo", ""),
                    frameworkInfo = obj.optString("frameworkInfo", ""),
                    lastError = obj.optString("lastError", ""),
                    probeId = obj.optLong("probeId", 0L),
                    appliedConfigId = obj.optLong("appliedConfigId", 0L),
                    supportsClockPosition = obj.optBoolean("supportsClockPosition", false),
                    clockSecondsAttached = obj.optBoolean("clockSecondsAttached", false),
                    customClockAttached = obj.optBoolean("customClockAttached", false),
                )
            } catch (_: Throwable) {
                SystemUiStatus()
            }
        }
    }
}
