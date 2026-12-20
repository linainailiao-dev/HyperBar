package com.hyperlyric.status.combinedstatus.model

import org.json.JSONObject

enum class CombinedStyle(val id: String, val label: String) {
    RING("ring", "圆环"),
    CAPSULE("capsule", "胶囊"),
    CRESCENT("crescent", "月弧"),
    IOS26("ios26", "iOS 26")
}

enum class RingStyle(val id: String, val label: String) {
    CLASSIC("classic", "经典"), APPLE_DUO("apple_duo", "iPhone Duo")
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

    fun signalWidth(signalScalePct: Int): Float = SIGNAL_W * (signalScalePct / 100f)

    fun networkSlotWidth(wifiScalePct: Int, networkScalePct: Int): Float =
        NET_W * (maxOf(wifiScalePct, networkScalePct) / 100f)

    fun batteryWidth(batteryScalePct: Int): Float = BATTERY_W * (batteryScalePct / 100f)

    fun totalWidth(
        sim: SimMode,
        iconGapPct: Int,
        showNetwork: Boolean = true,
        signalScalePct: Int = 100,
        wifiScalePct: Int = 100,
        networkScalePct: Int = 100,
        batteryScalePct: Int = 100,
        networkSlotWidthOverride: Float? = null
    ): Float {
        val g = iconGapPct / 100f
        val padL = PAD_LEFT * g
        val gap = GAP * g
        val sig = if (sim == SimMode.NONE) 0f else signalWidth(signalScalePct) + gap
        val netWidth = networkSlotWidthOverride ?: networkSlotWidth(wifiScalePct, networkScalePct)
        val net = if (showNetwork) netWidth + gap else 0f
        val bat = batteryWidth(batteryScalePct)
        return padL + sig + net + bat + PAD_RIGHT
    }
}

data class CombinedStatusConfig(
    val enabled: Boolean = false,
    val style: CombinedStyle = CombinedStyle.CAPSULE,
    val avoidIsland: Boolean = true,
    private val profiles: Map<CombinedStyle, StyleSettings> = CombinedStyle.entries.associateWith {
        StyleSettings.defaultsFor(it)
    },
    val ringStyle: RingStyle = RingStyle.CLASSIC,
    private val duoProfile: StyleSettings = StyleSettings.duoDefaults()
) {
    val isDuo: Boolean get() = style == CombinedStyle.RING && ringStyle == RingStyle.APPLE_DUO
    val active: StyleSettings get() = if (isDuo) duoProfile else profiles.getValue(style)
    val showTime: Boolean get() = style == CombinedStyle.CAPSULE && active.clock
    val showSeconds: Boolean get() = showTime && active.seconds
    val batteryInside: Boolean get() = style == CombinedStyle.CAPSULE && !showTime && active.numbers

    // The capsule and Duo are mutually exclusive, so each host needs only one animator.
    internal val collapseTarget: Boolean?
        get() = when {
            isDuo -> !active.showNetworkLabel
            style == CombinedStyle.CAPSULE && active.numbers -> batteryInside
            else -> null
        }

    val maxVerticalScale: Float
        get() = if (style == CombinedStyle.IOS26) {
            val sig = if (active.sim == SimMode.NONE) 100 else active.signalScale
            val net = if (active.showNetworkLabel) active.networkScale else 100
            maxOf(100, sig, active.wifiScale, net, active.batteryScale) / 100f
        } else {
            1f
        }

    fun showsNetworkSlot(hasWifi: Boolean, hideNetworkByIsland: Boolean = false): Boolean =
        !hideNetworkByIsland && (hasWifi || active.showNetworkLabel)

    fun aspect(showNetwork: Boolean = true, networkSlotWidthOverride: Float? = null): Float = when {
        style == CombinedStyle.IOS26 -> Ios26Metrics.totalWidth(
            sim = active.sim,
            iconGapPct = active.iconGap,
            showNetwork = showNetwork,
            signalScalePct = active.signalScale,
            wifiScalePct = active.wifiScale,
            networkScalePct = if (active.showNetworkLabel) active.networkScale else active.wifiScale,
            batteryScalePct = active.batteryScale,
            networkSlotWidthOverride = networkSlotWidthOverride
        ) / 100f
        style != CombinedStyle.CAPSULE -> 1f
        showSeconds -> 2.12f
        showTime || batteryInside -> 1.88f
        else -> 1.28f
    }
    val aspect: Float get() = aspect(showNetwork = true)

    // Capture the edited style, not the currently selected tab when a delayed callback runs.
    fun edit(
        target: CombinedStyle,
        ring: RingStyle = ringStyle,
        transform: (StyleSettings) -> StyleSettings
    ): CombinedStatusConfig = if (target == CombinedStyle.RING && ring == RingStyle.APPLE_DUO) {
        copy(duoProfile = transform(duoProfile))
    } else {
        copy(profiles = profiles + (target to transform(profiles.getValue(target))))
    }

    fun reset(target: CombinedStyle, ring: RingStyle = ringStyle) = edit(target, ring) {
        StyleSettings.defaultsFor(target, ring)
    }

    fun toJsonObject() = JSONObject().apply {
        put("enabled", enabled)
        put("style", style.id)
        put("ringStyle", ringStyle.id)
        put("duoProfile", duoProfile.toJsonObject())
        put("avoidIsland", avoidIsland)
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
                avoidIsland = o.optBoolean("avoidIsland", true),
                ringStyle = RingStyle.entries.firstOrNull { it.id == o.optString("ringStyle") } ?: RingStyle.CLASSIC,
                duoProfile = StyleSettings.fromJsonObject(o.optJSONObject("duoProfile"), StyleSettings.duoDefaults()),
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
    val signalStroke: Int = 100,
    val wifiStroke: Int = 100,
    val networkWeight: Int = 900,
    val textWeight: Int = 900,
    val boltStroke: Int = 100,
    val clockWeight: Int = 900,
    val signalScale: Int = 100,
    val wifiScale: Int = 100,
    val networkScale: Int = 100,
    val batteryScale: Int = 100,
    val textScale: Int = 100,
    val boltScale: Int = 100,
    val clockScale: Int = 100,
    val numbers: Boolean = true,
    val showNetworkLabel: Boolean = true,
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
        put("signalStroke", signalStroke)
        put("wifiStroke", wifiStroke)
        put("networkWeight", networkWeight)
        put("textWeight", textWeight)
        put("boltStroke", boltStroke)
        put("clockWeight", clockWeight)
        put("signalScale", signalScale)
        put("wifiScale", wifiScale)
        put("networkScale", networkScale)
        put("batteryScale", batteryScale)
        put("textScale", textScale)
        put("boltScale", boltScale)
        put("clockScale", clockScale)
        put("numbers", numbers)
        put("showNetworkLabel", showNetworkLabel)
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
        fun normalizeWeight(weight: Int): Int =
            ((weight.coerceIn(300, 900) + 25) / 50) * 50

        fun duoDefaults() = StyleSettings(
            heightDp = 24, networkWeight = 850, lowThreshold = 20,
            chargingColor = 0xFF56DF83.toInt(), lowColor = 0xFFFF4541.toInt()
        )

        fun defaultsFor(style: CombinedStyle, ring: RingStyle = RingStyle.CLASSIC): StyleSettings = when (style) {
            CombinedStyle.RING -> if (ring == RingStyle.APPLE_DUO) duoDefaults() else StyleSettings()
            CombinedStyle.IOS26 -> StyleSettings(
                heightDp = 13,
                networkWeight = 800,
                textWeight = 800,
                clockWeight = 800,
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
            val stroke = o.optInt("stroke", d.stroke).coerceIn(70, 130)
            val fallbackStroke = if (stroke != d.stroke) stroke.coerceIn(65, 135) else d.signalStroke
            return StyleSettings(
                clock = o.optBoolean("clock", d.clock),
                seconds = o.optBoolean("seconds", d.seconds),
                sim = SimMode.entries.firstOrNull { it.id == o.optString("sim") } ?: d.sim,
                heightDp = o.optInt("heightDp", d.heightDp).coerceIn(10, 26),
                iconGap = o.optInt("iconGap", d.iconGap).coerceIn(50, 150),
                stroke = stroke,
                signalStroke = if (o.has("signalStroke")) o.optInt("signalStroke", d.signalStroke).coerceIn(65, 135) else fallbackStroke,
                wifiStroke = if (o.has("wifiStroke")) o.optInt("wifiStroke", d.wifiStroke).coerceIn(65, 135) else fallbackStroke,
                networkWeight = normalizeWeight(o.optInt("networkWeight", d.networkWeight)),
                textWeight = normalizeWeight(o.optInt("textWeight", d.textWeight)),
                boltStroke = o.optInt("boltStroke", d.boltStroke).coerceIn(65, 140),
                clockWeight = normalizeWeight(o.optInt("clockWeight", d.clockWeight)),
                signalScale = o.optInt("signalScale", d.signalScale).coerceIn(60, 135),
                wifiScale = o.optInt("wifiScale", d.wifiScale).coerceIn(60, 135),
                networkScale = o.optInt("networkScale", d.networkScale).coerceIn(60, 135),
                batteryScale = o.optInt("batteryScale", d.batteryScale).coerceIn(65, 135),
                textScale = o.optInt("textScale", d.textScale).coerceIn(65, 130),
                boltScale = o.optInt("boltScale", d.boltScale).coerceIn(60, 140),
                clockScale = o.optInt("clockScale", d.clockScale).coerceIn(70, 130),
                numbers = o.optBoolean("numbers", d.numbers),
                showNetworkLabel = o.optBoolean("showNetworkLabel", d.showNetworkLabel),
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
