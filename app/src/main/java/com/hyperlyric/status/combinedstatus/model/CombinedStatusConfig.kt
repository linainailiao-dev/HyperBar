package com.hyperlyric.status.combinedstatus.model

import org.json.JSONObject

enum class CombinedStyle(val id: String, val label: String) {
    RING("ring", "圆环"),
    CAPSULE("capsule", "胶囊"),
    CRESCENT("crescent", "月弧"),
    IOS26("ios26", "iOS 26")
}

enum class SimMode(val id: String, val label: String) {
    NONE("none", "隐藏"), DATA("data", "数据卡"), BOTH("both", "双卡")
}

internal object Ios26Metrics {
    const val SCALE = 100f / 96f
    const val SIGNAL_W = 138f * SCALE
    const val NET_W = 128f * SCALE
    const val BATTERY_W = 200f * SCALE
    // Calibrated to HyperOS 4 native status bar icons (20dp boxes with ~2.1-2.5dp built-in side pad,
    // yielding ~4.3-4.5dp ink-to-ink gaps at 13dp icon height).
    const val PAD_LEFT = 16.5f
    const val PAD_RIGHT = 15.0f
    const val GAP = 33.0f

    fun totalWidth(sim: SimMode, iconGapPct: Int): Float {
        val g = iconGapPct / 100f
        val padL = PAD_LEFT * g
        val gap = GAP * g
        val sig = if (sim == SimMode.NONE) 0f else SIGNAL_W + gap
        return padL + sig + NET_W + gap + BATTERY_W + PAD_RIGHT
    }
}

data class CombinedStatusConfig(
    val enabled: Boolean = false,
    val style: CombinedStyle = CombinedStyle.CAPSULE,
    private val profiles: Map<CombinedStyle, StyleSettings> = CombinedStyle.entries.associateWith {
        StyleSettings.defaultsFor(it)
    }
) {
    val active: StyleSettings get() = profiles.getValue(style)
    val showTime: Boolean get() = style == CombinedStyle.CAPSULE && active.clock
    val showSeconds: Boolean get() = showTime && active.seconds
    val batteryInside: Boolean get() = style == CombinedStyle.CAPSULE && !showTime && active.numbers
    val aspect: Float get() = when {
        style == CombinedStyle.IOS26 -> Ios26Metrics.totalWidth(active.sim, active.iconGap) / 100f
        style != CombinedStyle.CAPSULE -> 1f
        showSeconds -> 2.12f
        showTime || batteryInside -> 1.88f
        else -> 1.28f
    }

    // Capture the edited style, not the currently selected tab when a delayed callback runs.
    fun edit(target: CombinedStyle, transform: (StyleSettings) -> StyleSettings): CombinedStatusConfig =
        copy(profiles = profiles + (target to transform(profiles.getValue(target))))

    fun reset(target: CombinedStyle) = edit(target) { StyleSettings.defaultsFor(target) }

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
                    val defaults = StyleSettings.defaultsFor(key)
                    // Old releases stored one shared set of fields directly under combinedStatus.
                    // For newly added styles like IOS26, ignore legacy root fields so they keep their own defaults.
                    val source = if (saved == null) {
                        if (key == CombinedStyle.IOS26) null else o
                    } else {
                        saved.optJSONObject(key.id)
                    }
                    StyleSettings.fromJsonObject(source, defaults)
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
    val iconGap: Int = 100,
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
        put("iconGap", iconGap)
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
        fun defaultsFor(style: CombinedStyle): StyleSettings = when (style) {
            CombinedStyle.IOS26 -> StyleSettings(
                heightDp = 13,
                chargingColor = 0xFF34C759.toInt(),
                lowColor = 0xFFFF3B30.toInt(),
                saverColor = 0xFFFFCC00.toInt(),
                lowThreshold = 20
            )
            else -> StyleSettings()
        }

        fun fromJsonObject(o: JSONObject?, defaults: StyleSettings = StyleSettings()): StyleSettings {
            val d = defaults
            if (o == null) return d
            return StyleSettings(
                clock = o.optBoolean("clock", d.clock),
                seconds = o.optBoolean("seconds", d.seconds),
                sim = SimMode.entries.firstOrNull { it.id == o.optString("sim") } ?: d.sim,
                heightDp = o.optInt("heightDp", d.heightDp).coerceIn(10, 26),
                iconGap = o.optInt("iconGap", d.iconGap).coerceIn(50, 150),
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
