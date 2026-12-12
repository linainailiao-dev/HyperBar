package com.hyperlyric.status.combinedstatus.model

import org.json.JSONObject

enum class CombinedStyle(val id: String, val label: String) {
    RING("ring", "圆环"), CAPSULE("capsule", "胶囊"), CRESCENT("crescent", "月弧")
}

enum class SimMode(val id: String, val label: String) {
    NONE("none", "隐藏"), DATA("data", "数据卡"), BOTH("both", "双卡")
}

data class CombinedStatusConfig(
    val enabled: Boolean = false,
    val style: CombinedStyle = CombinedStyle.CAPSULE,
    private val profiles: Map<CombinedStyle, StyleSettings> = CombinedStyle.entries.associateWith { StyleSettings() }
) {
    val active: StyleSettings get() = profiles.getValue(style)
    val showTime: Boolean get() = style == CombinedStyle.CAPSULE && active.clock
    val showSeconds: Boolean get() = showTime && active.seconds
    val batteryInside: Boolean get() = style == CombinedStyle.CAPSULE && !showTime && active.numbers
    val aspect: Float get() = when {
        style != CombinedStyle.CAPSULE -> 1f
        showSeconds -> 2.12f
        showTime || batteryInside -> 1.88f
        else -> 1.28f
    }

    // Capture the edited style, not the currently selected tab when a delayed callback runs.
    fun edit(target: CombinedStyle, transform: (StyleSettings) -> StyleSettings): CombinedStatusConfig =
        copy(profiles = profiles + (target to transform(profiles.getValue(target))))

    fun reset(target: CombinedStyle) = edit(target) { StyleSettings() }

    fun toJsonObject() = JSONObject().apply {
        put("enabled", enabled)
        put("style", style.id)
        put("profiles", JSONObject().apply {
            profiles.forEach { (key, value) -> put(key.id, value.toJsonObject()) }
        })
    }

    companion object {
        fun fromJsonObject(o: JSONObject?): CombinedStatusConfig {
            if (o == null) return CombinedStatusConfig()
            val saved = o.optJSONObject("profiles")
            return CombinedStatusConfig(
                enabled = o.optBoolean("enabled", false),
                style = CombinedStyle.entries.firstOrNull { it.id == o.optString("style") } ?: CombinedStyle.CAPSULE,
                profiles = CombinedStyle.entries.associateWith { key ->
                    // Old releases stored one shared set of fields directly under combinedStatus.
                    StyleSettings.fromJsonObject(if (saved == null) o else saved.optJSONObject(key.id))
                }
            )
        }
    }
}

data class StyleSettings(
    val clock: Boolean = true,
    val seconds: Boolean = false,
    val sim: SimMode = SimMode.BOTH,
    val heightDp: Int = 19,
    val stroke: Int = 100,
    val wifiScale: Int = 100,
    val textScale: Int = 100,
    val numbers: Boolean = true,
    val bolt: Boolean = true,
    val swap: Boolean = false,
    val statusColors: Boolean = true,
    val chargingColor: Int = 0xFF18C981.toInt(),
    val lowColor: Int = 0xFFFF4B55.toInt(),
    val saverColor: Int = 0xFFFFB51B.toInt(),
    val lowThreshold: Int = 15,
    val inShade: Boolean = true,
    val onLock: Boolean = true,
    val onAod: Boolean = false
) {
    fun toJsonObject() = JSONObject().apply {
        put("clock", clock)
        put("seconds", seconds)
        put("sim", sim.id)
        put("heightDp", heightDp)
        put("stroke", stroke)
        put("wifiScale", wifiScale)
        put("textScale", textScale)
        put("numbers", numbers)
        put("bolt", bolt)
        put("swap", swap)
        put("statusColors", statusColors)
        put("chargingColor", chargingColor)
        put("lowColor", lowColor)
        put("saverColor", saverColor)
        put("lowThreshold", lowThreshold)
        put("inShade", inShade)
        put("onLock", onLock)
        put("onAod", onAod)
    }

    companion object {
        fun fromJsonObject(o: JSONObject?): StyleSettings {
            val d = StyleSettings()
            if (o == null) return d
            return StyleSettings(
                clock = o.optBoolean("clock", d.clock),
                seconds = o.optBoolean("seconds", d.seconds),
                sim = SimMode.entries.firstOrNull { it.id == o.optString("sim") } ?: d.sim,
                heightDp = o.optInt("heightDp", d.heightDp).coerceIn(14, 26),
                stroke = o.optInt("stroke", d.stroke).coerceIn(70, 125),
                wifiScale = o.optInt("wifiScale", d.wifiScale).coerceIn(80, 115),
                textScale = o.optInt("textScale", d.textScale).coerceIn(80, 110),
                numbers = o.optBoolean("numbers", d.numbers),
                bolt = o.optBoolean("bolt", d.bolt),
                swap = o.optBoolean("swap", d.swap),
                statusColors = o.optBoolean("statusColors", d.statusColors),
                chargingColor = o.optInt("chargingColor", d.chargingColor) or 0xFF000000.toInt(),
                lowColor = o.optInt("lowColor", d.lowColor) or 0xFF000000.toInt(),
                saverColor = o.optInt("saverColor", d.saverColor) or 0xFF000000.toInt(),
                lowThreshold = o.optInt("lowThreshold", d.lowThreshold).coerceIn(5, 30),
                inShade = o.optBoolean("inShade", d.inShade),
                onLock = o.optBoolean("onLock", d.onLock),
                onAod = o.optBoolean("onAod", d.onAod)
            )
        }
    }
}
