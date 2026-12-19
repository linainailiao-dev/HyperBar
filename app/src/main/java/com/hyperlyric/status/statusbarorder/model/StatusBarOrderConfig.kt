package com.hyperlyric.status.statusbarorder.model

import com.hyperlyric.status.combinedstatus.model.CombinedStyle
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

enum class BarSide {
    LEFT,
    RIGHT
}

data class NetworkLabelMapping(
    val label5ga: String = "",
    val label5g: String = "",
    val label4g: String = ""
) {
    val isEmpty: Boolean
        get() = label5ga.isEmpty() && label5g.isEmpty() && label4g.isEmpty()

    fun map(raw: String?): String {
        val source = raw?.trim().orEmpty()
        if (isEmpty || source.isEmpty()) return source
        return when (StatusBarOrderConfig.normalizeNetworkLabelKey(source)) {
            "5GA" -> label5ga.ifEmpty { source }
            "5G", "5G+" -> label5g.ifEmpty { source }
            "4G", "4G+" -> label4g.ifEmpty { source }
            else -> source
        }
    }
}

enum class StatusBarItem(
    val id: String,
    val label: String,
    val hint: String,
    val defaultSide: BarSide,
    val overflowPriority: Int
) {
    CLOCK("clock", "时间", "状态栏时间，可单独调整显秒、大小与偏移", BarSide.LEFT, 100),
    LYRIC("lyric", "歌词", "状态栏歌词，可独立于时间放置到左侧或右侧", BarSide.LEFT, 35),
    NOTIFICATIONS("notifications", "通知图标", "含原生通知与 2×2 四宫格（仅桌面）", BarSide.LEFT, 30),
    NETWORK_SPEED("network_speed", "网速", "实时网速显示", BarSide.RIGHT, 20),
    STATUS_ICONS("status_icons", "系统图标", "VPN、蓝牙、闹钟、静音等，组内保持原生顺序", BarSide.RIGHT, 10),
    NETWORK_TYPE("network_type", "5G / 网络标", "5G / 5GA / 4G 等网络制式文字", BarSide.RIGHT, 70),
    MOBILE_SIGNAL("mobile_signal", "蜂窝信号", "信号格（含双卡与无卡）", BarSide.RIGHT, 80),
    WIFI("wifi", "Wi-Fi", "无线网络图标（iOS 26 含热点图标）", BarSide.RIGHT, 75),
    BATTERY("battery", "电池 / 三合一", "iOS 26 支持拆分；胶囊/圆环/月弧整体移动", BarSide.RIGHT, 95);

    companion object {
        fun fromId(id: String?): StatusBarItem? = entries.firstOrNull { it.id == id }
    }
}

/**
 * Adaptive cross-cutout ordering for HyperOS 4 status bars.
 *
 * Every [StatusBarItem] can live on either [BarSide.LEFT] or [BarSide.RIGHT], and each item
 * appears exactly once across [leftOrder] + [rightOrder]. Either side may be empty.
 * Disabled by default so SystemUI receives zero extra hooks until the user enables a custom order.
 */
data class StatusBarOrderConfig(
    val enabled: Boolean = false,
    val leftOrder: List<StatusBarItem> = DEFAULT_LEFT,
    val rightOrder: List<StatusBarItem> = DEFAULT_RIGHT,
    val clockOffsetXDp: Float = 0f,
    val clockOffsetYDp: Float = 0f,
    val clockSizeScale: Int = CLOCK_SIZE_SCALE_DEFAULT,
    /** Optional display-only replacements for the native cellular network label. */
    val networkLabel5ga: String = "",
    val networkLabel5g: String = "",
    val networkLabel4g: String = ""
) {
    val isLeftDefault: Boolean
        get() = leftOrder == DEFAULT_LEFT

    val isRightDefault: Boolean
        get() = rightOrder == DEFAULT_RIGHT

    val isOrderDefault: Boolean
        get() = isLeftDefault && isRightDefault

    val hasClockOffset: Boolean
        get() = clockOffsetXDp != 0f || clockOffsetYDp != 0f

    val hasClockSizeScale: Boolean
        get() = clockSizeScale != CLOCK_SIZE_SCALE_DEFAULT

    val hasClockCustomization: Boolean
        get() = hasClockOffset || hasClockSizeScale

    val hasNetworkLabelMapping: Boolean
        get() = networkLabel5ga.isNotEmpty() || networkLabel5g.isNotEmpty() || networkLabel4g.isNotEmpty()

    val isDefault: Boolean
        get() = isOrderDefault && !hasClockCustomization && !hasNetworkLabelMapping

    val isActive: Boolean
        get() = enabled && !isDefault

    val isCrossSide: Boolean
        get() = leftOrder.any { it.defaultSide != BarSide.LEFT } ||
            rightOrder.any { it.defaultSide != BarSide.RIGHT }

    /** True when custom ordering places the status bar clock and lyric on opposite sides of the cutout. */
    val isClockAndLyricOppositeSides: Boolean
        get() = enabled && sideOf(StatusBarItem.CLOCK) != sideOf(StatusBarItem.LYRIC)

    /**
     * Native HyperOS 4 places `mobile_type_single` (5G/4G) immediately to the left of
     * `mobile_signal_container` inside `ModernStatusBarMobileView`. Splitting is needed
     * whenever the user moves them to opposite sides or separates/reverses them.
     */
    val needsMobileSplit: Boolean
        get() {
            val typeSide = sideOf(StatusBarItem.NETWORK_TYPE)
            val sigSide = sideOf(StatusBarItem.MOBILE_SIGNAL)
            if (typeSide != sigSide) return true
            val list = if (typeSide == BarSide.LEFT) leftOrder else rightOrder
            val typeIdx = list.indexOf(StatusBarItem.NETWORK_TYPE)
            val sigIdx = list.indexOf(StatusBarItem.MOBILE_SIGNAL)
            return typeIdx < 0 || sigIdx != typeIdx + 1
        }

    /**
     * Checks whether the 4 iOS 26-participating items stay together on the right in a contiguous
     * layout matching either the default HyperOS order or iOS 26's native `signal -> net/wifi -> battery`.
     */
    fun isIos26ContiguousDefault(): Boolean {
        if (leftOrder.any { it in IOS26_ITEMS }) return false
        val indices = IOS26_ITEMS.map { rightOrder.indexOf(it) }.sorted()
        if (indices.first() < 0 || indices.last() - indices.first() != IOS26_ITEMS.size - 1) return false
        val slice = rightOrder.subList(indices.first(), indices.last() + 1)
        if (slice == DEFAULT_IOS26_SLICE) return true
        val sigIdx = slice.indexOf(StatusBarItem.MOBILE_SIGNAL)
        val typeIdx = slice.indexOf(StatusBarItem.NETWORK_TYPE)
        val wifiIdx = slice.indexOf(StatusBarItem.WIFI)
        val batIdx = slice.indexOf(StatusBarItem.BATTERY)
        return sigIdx == 0 && batIdx == 3 && typeIdx in 1..2 && wifiIdx in 1..2
    }

    // When unified ordering owns island avoidance, even contiguous iOS parts must be
    // independently droppable. Otherwise a wider mapped label can evict the whole battery.
    fun needsIos26Split(combinedEnabled: Boolean, combinedStyle: CombinedStyle): Boolean =
        enabled && combinedEnabled && combinedStyle == CombinedStyle.IOS26 &&
            (isCrossSide || needsMobileSplit || !isIos26ContiguousDefault())

    /** HyperOS puts the type first; the unsplit iOS drawable puts the signal first.
     * Preserve that appearance when splitting only for width, never for a custom sequence. */
    internal fun ios26PartOrder(order: List<StatusBarItem>): List<StatusBarItem> {
        val i = order.indexOf(StatusBarItem.NETWORK_TYPE)
        if (i < 0 || i + DEFAULT_IOS26_SLICE.size > order.size) return order
        for (j in DEFAULT_IOS26_SLICE.indices) {
            if (order[i + j] != DEFAULT_IOS26_SLICE[j]) return order
        }
        return order.toMutableList().apply {
            this[i] = StatusBarItem.MOBILE_SIGNAL
            this[i + 1] = StatusBarItem.NETWORK_TYPE
        }
    }

    fun needsUnifiedLayout(combinedEnabled: Boolean, combinedStyle: CombinedStyle): Boolean =
        isCrossSide || needsMobileSplit || needsIos26Split(combinedEnabled, combinedStyle)

    fun sideOf(item: StatusBarItem): BarSide =
        if (item in leftOrder) BarSide.LEFT else BarSide.RIGHT

    /** Order of statusIcons children for the fast same-side unsplit path (excludes BATTERY & NETWORK_TYPE). */
    val fastRightIconOrder: List<StatusBarItem>
        get() = rightOrder.filter {
            it != StatusBarItem.BATTERY &&
                it != StatusBarItem.NETWORK_TYPE &&
                it.defaultSide == BarSide.RIGHT
        }

    val isFastRightIconsDefault: Boolean
        get() = fastRightIconOrder == DEFAULT_FAST_RIGHT_ICONS

    val isBatteryLastOnRight: Boolean
        get() = rightOrder.lastOrNull() == StatusBarItem.BATTERY

    fun isAfterBatteryOnRight(item: StatusBarItem): Boolean {
        if (item == StatusBarItem.BATTERY) return false
        val batteryIdx = rightOrder.indexOf(StatusBarItem.BATTERY)
        val itemIdx = rightOrder.indexOf(item)
        return batteryIdx in 0 until itemIdx
    }

    fun isLeftFastActive(combinedEnabled: Boolean, combinedStyle: CombinedStyle): Boolean =
        enabled && !needsUnifiedLayout(combinedEnabled, combinedStyle) && !isLeftDefault

    fun isRightFastActive(combinedEnabled: Boolean, combinedStyle: CombinedStyle): Boolean =
        enabled && !needsUnifiedLayout(combinedEnabled, combinedStyle) && !isRightDefault

    fun isStandaloneClockOffsetActive(combinedEnabled: Boolean, combinedStyle: CombinedStyle): Boolean =
        enabled && hasClockCustomization && !needsUnifiedLayout(combinedEnabled, combinedStyle)

    val isNetworkLabelMappingActive: Boolean
        get() = enabled && hasNetworkLabelMapping

    val activeNetworkLabelMapping: NetworkLabelMapping
        get() = if (isNetworkLabelMappingActive) {
            NetworkLabelMapping(
                label5ga = networkLabel5ga,
                label5g = networkLabel5g,
                label4g = networkLabel4g
            )
        } else {
            NetworkLabelMapping()
        }

    /** Combined relative order of non-left-exclusive items for single-side Control Center bars. */
    val controlCenterOrder: List<StatusBarItem>
        get() = (leftOrder + rightOrder).filter {
            it != StatusBarItem.CLOCK && it != StatusBarItem.LYRIC && it != StatusBarItem.NOTIFICATIONS
        }

    fun normalized(): StatusBarOrderConfig {
        val (l, r) = normalizePair(leftOrder, rightOrder)
        return copy(
            leftOrder = l,
            rightOrder = r,
            clockOffsetXDp = normalizeClockOffsetDp(clockOffsetXDp, CLOCK_OFFSET_X_MIN_DP, CLOCK_OFFSET_X_MAX_DP),
            clockOffsetYDp = normalizeClockOffsetDp(clockOffsetYDp, CLOCK_OFFSET_Y_MIN_DP, CLOCK_OFFSET_Y_MAX_DP),
            clockSizeScale = normalizeClockSizeScale(clockSizeScale),
            networkLabel5ga = normalizeNetworkLabelMapping(networkLabel5ga),
            networkLabel5g = normalizeNetworkLabelMapping(networkLabel5g),
            networkLabel4g = normalizeNetworkLabelMapping(networkLabel4g)
        )
    }

    fun resetOrder(): StatusBarOrderConfig = copy(
        leftOrder = DEFAULT_LEFT,
        rightOrder = DEFAULT_RIGHT,
        clockOffsetXDp = 0f,
        clockOffsetYDp = 0f,
        clockSizeScale = CLOCK_SIZE_SCALE_DEFAULT,
        networkLabel5ga = "",
        networkLabel5g = "",
        networkLabel4g = ""
    )

    fun withNetworkLabels(ga: String, g: String, lte: String): StatusBarOrderConfig = copy(
        networkLabel5ga = normalizeNetworkLabelMapping(ga),
        networkLabel5g = normalizeNetworkLabelMapping(g),
        networkLabel4g = normalizeNetworkLabelMapping(lte)
    )

    fun resetNetworkLabels(): StatusBarOrderConfig = copy(
        networkLabel5ga = "",
        networkLabel5g = "",
        networkLabel4g = ""
    )

    /** Returns the custom display text, or the native label when no mapping matches. */
    fun mapNetworkLabel(raw: String?): String = NetworkLabelMapping(
        label5ga = networkLabel5ga,
        label5g = networkLabel5g,
        label4g = networkLabel4g
    ).map(raw)

    /** Applies the mapping only when ordering is enabled and a matching rule is configured. */
    fun mapActiveNetworkLabel(raw: String?): String =
        if (isNetworkLabelMappingActive) mapNetworkLabel(raw) else raw?.trim().orEmpty()

    fun resetClockOffset(): StatusBarOrderConfig = copy(
        clockOffsetXDp = 0f,
        clockOffsetYDp = 0f,
        clockSizeScale = CLOCK_SIZE_SCALE_DEFAULT
    )

    fun withClockOffset(xDp: Float, yDp: Float): StatusBarOrderConfig = copy(
        clockOffsetXDp = normalizeClockOffsetDp(xDp, CLOCK_OFFSET_X_MIN_DP, CLOCK_OFFSET_X_MAX_DP),
        clockOffsetYDp = normalizeClockOffsetDp(yDp, CLOCK_OFFSET_Y_MIN_DP, CLOCK_OFFSET_Y_MAX_DP)
    )

    fun withClockStyle(xDp: Float, yDp: Float, sizeScale: Int): StatusBarOrderConfig = copy(
        clockOffsetXDp = normalizeClockOffsetDp(xDp, CLOCK_OFFSET_X_MIN_DP, CLOCK_OFFSET_X_MAX_DP),
        clockOffsetYDp = normalizeClockOffsetDp(yDp, CLOCK_OFFSET_Y_MIN_DP, CLOCK_OFFSET_Y_MAX_DP),
        clockSizeScale = normalizeClockSizeScale(sizeScale)
    )

    fun moveItemTo(item: StatusBarItem, targetSide: BarSide, targetIndex: Int): StatusBarOrderConfig {
        val nextLeft = leftOrder.filterTo(ArrayList(leftOrder.size + 1)) { it != item }
        val nextRight = rightOrder.filterTo(ArrayList(rightOrder.size + 1)) { it != item }
        val dest = if (targetSide == BarSide.LEFT) nextLeft else nextRight
        val clamped = targetIndex.coerceIn(0, dest.size)
        dest.add(clamped, item)
        return copy(leftOrder = nextLeft, rightOrder = nextRight)
    }

    fun moveAdjacent(item: StatusBarItem, delta: Int): StatusBarOrderConfig {
        val side = sideOf(item)
        val list = if (side == BarSide.LEFT) leftOrder else rightOrder
        val idx = list.indexOf(item)
        if (idx < 0) return this
        val nextIdx = (idx + delta).coerceIn(0, list.lastIndex)
        if (nextIdx == idx) return this
        return moveItemTo(item, side, nextIdx)
    }

    fun toggleSide(item: StatusBarItem): StatusBarOrderConfig {
        val current = sideOf(item)
        return if (current == BarSide.LEFT) {
            moveItemTo(item, BarSide.RIGHT, 0)
        } else {
            moveItemTo(item, BarSide.LEFT, leftOrder.size)
        }
    }

    fun toJsonObject(): JSONObject = JSONObject().apply {
        val safe = normalized()
        put("enabled", safe.enabled)
        put("leftOrder", JSONArray().apply { safe.leftOrder.forEach { put(it.id) } })
        put("rightOrder", JSONArray().apply { safe.rightOrder.forEach { put(it.id) } })
        put("clockOffsetXDp", safe.clockOffsetXDp.toDouble())
        put("clockOffsetYDp", safe.clockOffsetYDp.toDouble())
        put("clockSizeScale", safe.clockSizeScale)
        put("networkLabel5ga", safe.networkLabel5ga)
        put("networkLabel5g", safe.networkLabel5g)
        put("networkLabel4g", safe.networkLabel4g)
    }

    companion object {
        const val CLOCK_OFFSET_X_MIN_DP = -40f
        const val CLOCK_OFFSET_X_MAX_DP = 40f
        const val CLOCK_OFFSET_Y_MIN_DP = -15f
        const val CLOCK_OFFSET_Y_MAX_DP = 15f
        const val CLOCK_OFFSET_STEP_DP = 0.5f
        const val CLOCK_SIZE_SCALE_MIN = 60
        const val CLOCK_SIZE_SCALE_MAX = 160
        const val CLOCK_SIZE_SCALE_DEFAULT = 100
        const val CLOCK_SIZE_SCALE_STEP = 2

        fun normalizeClockSizeScale(raw: Int): Int =
            raw.coerceIn(CLOCK_SIZE_SCALE_MIN, CLOCK_SIZE_SCALE_MAX)

        const val NETWORK_LABEL_MAX_LENGTH = 12

        fun normalizeNetworkLabelMapping(raw: String): String =
            raw.trim().take(NETWORK_LABEL_MAX_LENGTH)

        fun normalizeNetworkLabelKey(raw: String): String =
            raw.trim().uppercase().replace("-", "").replace(" ", "")

        fun normalizeClockOffsetDp(raw: Float, min: Float, max: Float): Float {
            if (!raw.isFinite()) return 0f
            val clamped = raw.coerceIn(min, max)
            val snapped = (clamped / CLOCK_OFFSET_STEP_DP).roundToInt() * CLOCK_OFFSET_STEP_DP
            return if (snapped == 0f) 0f else snapped
        }
        val DEFAULT_LEFT: List<StatusBarItem> = listOf(
            StatusBarItem.CLOCK,
            StatusBarItem.LYRIC,
            StatusBarItem.NOTIFICATIONS
        )

        val DEFAULT_RIGHT: List<StatusBarItem> = listOf(
            StatusBarItem.NETWORK_SPEED,
            StatusBarItem.STATUS_ICONS,
            StatusBarItem.NETWORK_TYPE,
            StatusBarItem.MOBILE_SIGNAL,
            StatusBarItem.WIFI,
            StatusBarItem.BATTERY
        )

        val DEFAULT_FAST_RIGHT_ICONS: List<StatusBarItem> = listOf(
            StatusBarItem.NETWORK_SPEED,
            StatusBarItem.STATUS_ICONS,
            StatusBarItem.MOBILE_SIGNAL,
            StatusBarItem.WIFI
        )

        private val IOS26_ITEMS: Set<StatusBarItem> = setOf(
            StatusBarItem.MOBILE_SIGNAL,
            StatusBarItem.NETWORK_TYPE,
            StatusBarItem.WIFI,
            StatusBarItem.BATTERY
        )

        private val DEFAULT_IOS26_SLICE: List<StatusBarItem> = listOf(
            StatusBarItem.NETWORK_TYPE,
            StatusBarItem.MOBILE_SIGNAL,
            StatusBarItem.WIFI,
            StatusBarItem.BATTERY
        )

        fun normalizePair(
            rawLeft: List<StatusBarItem>,
            rawRight: List<StatusBarItem>
        ): Pair<List<StatusBarItem>, List<StatusBarItem>> {
            val seen = HashSet<StatusBarItem>(StatusBarItem.entries.size)
            val left = ArrayList<StatusBarItem>(StatusBarItem.entries.size)
            val right = ArrayList<StatusBarItem>(StatusBarItem.entries.size)
            for (item in rawLeft) if (seen.add(item)) left.add(item)
            for (item in rawRight) if (seen.add(item)) right.add(item)
            // Migrate saved orders created before LYRIC became independent: keep LYRIC right
            // after CLOCK on the left, or at the start of the left box if CLOCK moved right.
            if (StatusBarItem.CLOCK in seen && seen.add(StatusBarItem.LYRIC)) {
                val clockIdx = left.indexOf(StatusBarItem.CLOCK)
                val insertIdx = if (clockIdx >= 0) clockIdx + 1 else 0
                left.add(insertIdx, StatusBarItem.LYRIC)
            }
            for (item in DEFAULT_LEFT) if (seen.add(item)) left.add(item)
            for (item in DEFAULT_RIGHT) if (seen.add(item)) right.add(item)
            return left to right
        }

        internal fun parseIds(ids: List<String?>): List<StatusBarItem> {
            val out = ArrayList<StatusBarItem>(ids.size + 1)
            for (raw in ids) {
                when (raw) {
                    // Migrate legacy single "mobile" entry to [5G/network_type, mobile_signal].
                    "mobile" -> {
                        out.add(StatusBarItem.NETWORK_TYPE)
                        out.add(StatusBarItem.MOBILE_SIGNAL)
                    }
                    else -> StatusBarItem.fromId(raw)?.let { out.add(it) }
                }
            }
            return out
        }

        internal fun fromIds(
            enabled: Boolean,
            leftIds: List<String?>,
            rightIds: List<String?>
        ): StatusBarOrderConfig {
            val (l, r) = normalizePair(parseIds(leftIds), parseIds(rightIds))
            return StatusBarOrderConfig(enabled = enabled, leftOrder = l, rightOrder = r)
        }

        fun fromJsonObject(obj: JSONObject?): StatusBarOrderConfig {
            if (obj == null) return StatusBarOrderConfig()
            val offsetX = normalizeClockOffsetDp(
                obj.optDouble("clockOffsetXDp", 0.0).toFloat(),
                CLOCK_OFFSET_X_MIN_DP,
                CLOCK_OFFSET_X_MAX_DP
            )
            val offsetY = normalizeClockOffsetDp(
                obj.optDouble("clockOffsetYDp", 0.0).toFloat(),
                CLOCK_OFFSET_Y_MIN_DP,
                CLOCK_OFFSET_Y_MAX_DP
            )
            val sizeScale = normalizeClockSizeScale(obj.optInt("clockSizeScale", CLOCK_SIZE_SCALE_DEFAULT))
            val hasLeft = obj.has("leftOrder")
            val hasRight = obj.has("rightOrder")
            if (!hasLeft && !hasRight) {
                return StatusBarOrderConfig(
                    enabled = obj.optBoolean("enabled", false),
                    clockOffsetXDp = offsetX,
                    clockOffsetYDp = offsetY,
                    clockSizeScale = sizeScale,
                    networkLabel5ga = normalizeNetworkLabelMapping(obj.optString("networkLabel5ga", "")),
                    networkLabel5g = normalizeNetworkLabelMapping(obj.optString("networkLabel5g", "")),
                    networkLabel4g = normalizeNetworkLabelMapping(obj.optString("networkLabel4g", ""))
                )
            }
            return fromIds(
                enabled = obj.optBoolean("enabled", false),
                leftIds = readStringList(obj.optJSONArray("leftOrder")),
                rightIds = readStringList(obj.optJSONArray("rightOrder"))
            ).copy(
                clockOffsetXDp = offsetX,
                clockOffsetYDp = offsetY,
                clockSizeScale = sizeScale,
                networkLabel5ga = normalizeNetworkLabelMapping(obj.optString("networkLabel5ga", "")),
                networkLabel5g = normalizeNetworkLabelMapping(obj.optString("networkLabel5g", "")),
                networkLabel4g = normalizeNetworkLabelMapping(obj.optString("networkLabel4g", ""))
            )
        }

        private fun readStringList(array: JSONArray?): List<String?> {
            if (array == null || array.length() == 0) return emptyList()
            val out = ArrayList<String?>(array.length())
            for (i in 0 until array.length()) {
                out.add(array.optString(i, "").ifEmpty { null })
            }
            return out
        }
    }
}
