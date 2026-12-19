package com.hyperlyric.status.customclock.model

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

enum class ClockNodeType(
    val key: String,
    val title: String,
    val category: ClockNodeCategory,
    val inputs: List<ClockPortDef>,
    val outputs: List<ClockPortDef>,
    val metric: ClockMetric? = null
) {
    TIME(
        key = "time",
        title = "时间",
        category = ClockNodeCategory.SOURCE,
        inputs = listOf(ClockPortDef("color", "主颜色", ClockPortType.COLOR)),
        outputs = listOf(ClockPortDef("layer", "图层", ClockPortType.LAYER))
    ),
    DATE(
        key = "date",
        title = "日期",
        category = ClockNodeCategory.SOURCE,
        inputs = listOf(ClockPortDef("color", "主颜色", ClockPortType.COLOR)),
        outputs = listOf(ClockPortDef("layer", "图层", ClockPortType.LAYER))
    ),
    WEEKDAY(
        key = "weekday",
        title = "星期",
        category = ClockNodeCategory.SOURCE,
        inputs = listOf(ClockPortDef("color", "主颜色", ClockPortType.COLOR)),
        outputs = listOf(ClockPortDef("layer", "图层", ClockPortType.LAYER))
    ),
    COUNTDOWN(
        key = "countdown",
        title = "节日倒计时",
        category = ClockNodeCategory.SOURCE,
        inputs = listOf(ClockPortDef("color", "主颜色", ClockPortType.COLOR)),
        outputs = listOf(ClockPortDef("layer", "图层", ClockPortType.LAYER))
    ),
    TEXT(
        key = "text",
        title = "自定义文字",
        category = ClockNodeCategory.SOURCE,
        inputs = listOf(ClockPortDef("color", "主颜色", ClockPortType.COLOR)),
        outputs = listOf(ClockPortDef("layer", "图层", ClockPortType.LAYER))
    ),
    CPU_TEMP(
        key = "cpuTemp", title = "CPU 温度", category = ClockNodeCategory.SOURCE,
        inputs = listOf(ClockPortDef("color", "主颜色", ClockPortType.COLOR)),
        outputs = listOf(ClockPortDef("layer", "图层", ClockPortType.LAYER)),
        metric = ClockMetric.CPU_TEMP
    ),
    BATTERY_TEMP(
        key = "batteryTemp", title = "电池温度", category = ClockNodeCategory.SOURCE,
        inputs = listOf(ClockPortDef("color", "主颜色", ClockPortType.COLOR)),
        outputs = listOf(ClockPortDef("layer", "图层", ClockPortType.LAYER)),
        metric = ClockMetric.BATTERY_TEMP
    ),
    CPU_USAGE(
        key = "cpuUsage", title = "CPU 占用", category = ClockNodeCategory.SOURCE,
        inputs = listOf(ClockPortDef("color", "主颜色", ClockPortType.COLOR)),
        outputs = listOf(ClockPortDef("layer", "图层", ClockPortType.LAYER)),
        metric = ClockMetric.CPU_USAGE
    ),
    GPU_USAGE(
        key = "gpuUsage", title = "GPU 占用", category = ClockNodeCategory.SOURCE,
        inputs = listOf(ClockPortDef("color", "主颜色", ClockPortType.COLOR)),
        outputs = listOf(ClockPortDef("layer", "图层", ClockPortType.LAYER)),
        metric = ClockMetric.GPU_USAGE
    ),
    COLOR(
        key = "color",
        title = "纯色",
        category = ClockNodeCategory.COLOR,
        inputs = emptyList(),
        outputs = listOf(ClockPortDef("color", "颜色", ClockPortType.COLOR))
    ),
    GRADIENT(
        key = "gradient",
        title = "渐变色",
        category = ClockNodeCategory.COLOR,
        inputs = emptyList(),
        outputs = listOf(ClockPortDef("color", "颜色", ClockPortType.COLOR))
    ),
    SYSTEM_COLOR(
        key = "systemColor",
        title = "跟随系统",
        category = ClockNodeCategory.COLOR,
        inputs = emptyList(),
        outputs = listOf(ClockPortDef("color", "颜色", ClockPortType.COLOR))
    ),
    CHARGE_COLOR(
        key = "chargeColor",
        title = "充电变色",
        category = ClockNodeCategory.COLOR,
        inputs = listOf(
            ClockPortDef("normal", "平时色", ClockPortType.COLOR),
            ClockPortDef("charging", "充电色", ClockPortType.COLOR)
        ),
        outputs = listOf(ClockPortDef("color", "颜色", ClockPortType.COLOR))
    ),
    FIRST_CHAR(
        key = "firstChar",
        title = "首字上色",
        category = ClockNodeCategory.MODIFIER,
        inputs = listOf(
            ClockPortDef("in", "图层", ClockPortType.LAYER),
            ClockPortDef("color", "首字色", ClockPortType.COLOR)
        ),
        outputs = listOf(ClockPortDef("out", "图层", ClockPortType.LAYER))
    ),
    CHAR_TINT(
        key = "charTint",
        title = "冒号/末字",
        category = ClockNodeCategory.MODIFIER,
        inputs = listOf(
            ClockPortDef("in", "图层", ClockPortType.LAYER),
            ClockPortDef("color", "染色", ClockPortType.COLOR)
        ),
        outputs = listOf(ClockPortDef("out", "图层", ClockPortType.LAYER))
    ),
    PILL(
        key = "pill",
        title = "胶囊底色",
        category = ClockNodeCategory.MODIFIER,
        inputs = listOf(
            ClockPortDef("in", "图层", ClockPortType.LAYER),
            ClockPortDef("bg", "底色", ClockPortType.COLOR)
        ),
        outputs = listOf(ClockPortDef("out", "图层", ClockPortType.LAYER))
    ),
    OUTPUT(
        key = "output",
        title = "状态栏输出",
        category = ClockNodeCategory.OUTPUT,
        inputs = listOf(ClockPortDef("layers", "图层", ClockPortType.LAYER, multi = true)),
        outputs = emptyList()
    );

    val isPositionSource: Boolean get() = category == ClockNodeCategory.SOURCE

    fun inputPort(id: String): ClockPortDef? = inputs.firstOrNull { it.id == id }
    fun outputPort(id: String): ClockPortDef? = outputs.firstOrNull { it.id == id }

    companion object {
        fun fromKey(key: String?): ClockNodeType? = entries.firstOrNull { it.key == key }
    }
}

enum class ClockNodeCategory { SOURCE, COLOR, MODIFIER, OUTPUT }

enum class ClockPortType { LAYER, COLOR }

data class ClockPortDef(
    val id: String,
    val label: String,
    val type: ClockPortType,
    val multi: Boolean = false
)

enum class ClockAnchor(val key: String, val label: String) {
    LEFT("left", "左"),
    CENTER("center", "中"),
    RIGHT("right", "右");

    companion object {
        fun fromKey(key: String?): ClockAnchor = entries.firstOrNull { it.key == key } ?: LEFT
    }
}

enum class WeekdayLocale(val key: String, val label: String) {
    ZH("zh", "中文"),
    EN("en", "英文"),
    EN_UPPER("en-upper", "大写英文");

    companion object {
        fun fromKey(key: String?): WeekdayLocale = entries.firstOrNull { it.key == key } ?: ZH
    }
}

enum class CharTintTarget(val key: String, val label: String) {
    COLON("colon", "冒号 :"),
    LAST1("last1", "末 1 字"),
    LAST2("last2", "末 2 字");

    companion object {
        fun fromKey(key: String?): CharTintTarget = entries.firstOrNull { it.key == key } ?: COLON
    }
}

data class ClockNode(
    val id: String,
    val type: ClockNodeType,
    val x: Float = 0f,
    val y: Float = 0f,
    // Source fields
    val format: String = "",
    val text: String = "",
    val locale: WeekdayLocale = WeekdayLocale.ZH,
    val sizeDp: Float = 12f,
    val weight: Int = 650,
    val oxDp: Float = 0f,
    val oyDp: Float = 0f,
    val anchor: ClockAnchor = ClockAnchor.LEFT,
    val letterSpacing: Float = 0f,
    val opacity: Float = 1f,
    // Color / fallback fields
    val colorHex: String = "#FFFFFF",
    val colorHex2: String = "#72C4FF",
    val chargeHex: String = "#34D399",
    // Modifier fields
    val firstCharCount: Int = 1,
    val firstCharScale: Float = 1.06f,
    val firstCharWeight: Int = 850,
    val tintTarget: CharTintTarget = CharTintTarget.COLON,
    val pillRadiusDp: Float = 4f,
    val pillPadXDp: Float = 3.5f,
    val pillPadYDp: Float = 1.5f,
    // Output fields
    val align: ClockAnchor = ClockAnchor.LEFT,
    val autoWidth: Boolean = true,
    val widthDp: Float = 76f,
    val scale: Float = 1f,
    val countdown: ClockCountdown = ClockCountdown.DEFAULT,
    // Only a horizontal edit opts into keeping the original slot edge. Old graphs stay tight.
    val restXDp: Float? = null
) {
    internal fun positioned(xDp: Float, yDp: Float): ClockNode {
        val moved = copy(oxDp = xDp, oyDp = yDp).normalized()
        val rest = restXDp ?: oxDp
        return moved.copy(restXDp = rest.takeUnless { it == moved.oxDp })
    }

    fun normalized(): ClockNode = copy(
        sizeDp = sizeDp.coerceIn(5f, 24f),
        weight = weight.coerceIn(300, 900),
        // Measured edges and centers need sub-dp accuracy. Manual steps are still 0.5 / 1 / 2 dp.
        oxDp = (oxDp.coerceIn(-120f, 120f) * 100f).roundToInt() / 100f,
        oyDp = (oyDp.coerceIn(-20f, 20f) * 100f).roundToInt() / 100f,
        restXDp = restXDp?.takeIf { type.isPositionSource && it.isFinite() }?.coerceIn(-120f, 120f),
        letterSpacing = letterSpacing.coerceIn(-2f, 4f),
        opacity = opacity.coerceIn(0.1f, 1f),
        firstCharCount = firstCharCount.coerceIn(0, 6),
        firstCharScale = firstCharScale.coerceIn(0.75f, 1.6f),
        firstCharWeight = firstCharWeight.coerceIn(300, 900),
        pillRadiusDp = pillRadiusDp.coerceIn(0f, 16f),
        pillPadXDp = pillPadXDp.coerceIn(0f, 12f),
        pillPadYDp = pillPadYDp.coerceIn(0f, 8f),
        widthDp = widthDp.coerceIn(28f, 180f),
        scale = scale.coerceIn(0.6f, 1.6f)
    )

    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("id", id)
        put("type", type.key)
        put("x", x.toDouble())
        put("y", y.toDouble())
        when (type) {
            ClockNodeType.TIME, ClockNodeType.DATE, ClockNodeType.COUNTDOWN, ClockNodeType.TEXT, ClockNodeType.WEEKDAY,
            ClockNodeType.CPU_TEMP, ClockNodeType.BATTERY_TEMP, ClockNodeType.CPU_USAGE, ClockNodeType.GPU_USAGE -> {
                when (type) {
                    ClockNodeType.TEXT -> put("text", text)
                    ClockNodeType.COUNTDOWN -> put("countdown", countdown.toJsonObject())
                    else -> put("format", format)
                }
                if (type == ClockNodeType.WEEKDAY) put("locale", locale.key)
                put("sizeDp", sizeDp.toDouble())
                put("weight", weight)
                put("oxDp", oxDp.toDouble())
                put("oyDp", oyDp.toDouble())
                restXDp?.let { put("restXDp", it.toDouble()) }
                put("anchor", anchor.key)
                put("letterSpacing", letterSpacing.toDouble())
                put("opacity", opacity.toDouble())
                put("colorHex", colorHex)
            }
            ClockNodeType.COLOR -> put("colorHex", colorHex)
            ClockNodeType.GRADIENT -> {
                put("colorHex", colorHex)
                put("colorHex2", colorHex2)
            }
            ClockNodeType.SYSTEM_COLOR -> Unit
            ClockNodeType.CHARGE_COLOR -> {
                put("colorHex", colorHex)
                put("chargeHex", chargeHex)
            }
            ClockNodeType.FIRST_CHAR -> {
                put("firstCharCount", firstCharCount)
                put("firstCharScale", firstCharScale.toDouble())
                put("firstCharWeight", firstCharWeight)
                put("colorHex", colorHex)
            }
            ClockNodeType.CHAR_TINT -> {
                put("tintTarget", tintTarget.key)
                put("colorHex", colorHex)
            }
            ClockNodeType.PILL -> {
                put("pillRadiusDp", pillRadiusDp.toDouble())
                put("pillPadXDp", pillPadXDp.toDouble())
                put("pillPadYDp", pillPadYDp.toDouble())
                put("colorHex", colorHex)
            }
            ClockNodeType.OUTPUT -> {
                put("align", align.key)
                put("autoWidth", autoWidth)
                put("widthDp", widthDp.toDouble())
                put("scale", scale.toDouble())
            }
        }
    }

    companion object {
        fun fromJsonObject(obj: JSONObject): ClockNode? {
            val type = ClockNodeType.fromKey(obj.optString("type")) ?: return null
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
            return ClockNode(
                id = id,
                type = type,
                x = obj.optDouble("x", 0.0).toFloat(),
                y = obj.optDouble("y", 0.0).toFloat(),
                format = obj.optString("format", ""),
                text = obj.optString("text", ""),
                locale = WeekdayLocale.fromKey(obj.optString("locale")),
                countdown = ClockCountdown.fromJsonObject(obj.optJSONObject("countdown")),
                sizeDp = obj.optDouble("sizeDp", 12.0).toFloat(),
                weight = obj.optInt("weight", 650),
                oxDp = obj.optDouble("oxDp", 0.0).toFloat(),
                oyDp = obj.optDouble("oyDp", 0.0).toFloat(),
                restXDp = obj.optDouble("restXDp", Double.NaN).toFloat().takeIf { it.isFinite() },
                anchor = ClockAnchor.fromKey(obj.optString("anchor")),
                letterSpacing = obj.optDouble("letterSpacing", 0.0).toFloat(),
                opacity = obj.optDouble("opacity", 1.0).toFloat(),
                colorHex = obj.optString("colorHex", "#FFFFFF"),
                colorHex2 = obj.optString("colorHex2", "#72C4FF"),
                chargeHex = obj.optString("chargeHex", "#34D399"),
                firstCharCount = obj.optInt("firstCharCount", 1),
                firstCharScale = obj.optDouble("firstCharScale", 1.06).toFloat(),
                firstCharWeight = obj.optInt("firstCharWeight", 850),
                tintTarget = CharTintTarget.fromKey(obj.optString("tintTarget")),
                pillRadiusDp = obj.optDouble("pillRadiusDp", 4.0).toFloat(),
                pillPadXDp = obj.optDouble("pillPadXDp", 3.5).toFloat(),
                pillPadYDp = obj.optDouble("pillPadYDp", 1.5).toFloat(),
                align = ClockAnchor.fromKey(obj.optString("align")),
                autoWidth = obj.optBoolean("autoWidth", true),
                widthDp = obj.optDouble("widthDp", 76.0).toFloat(),
                scale = obj.optDouble("scale", 1.0).toFloat()
            ).normalized()
        }
    }
}

data class ClockEdge(
    val fromId: String,
    val fromPort: String,
    val toId: String,
    val toPort: String
) {
    fun toJsonObject(): JSONObject = JSONObject()
        .put("from", fromId)
        .put("fp", fromPort)
        .put("to", toId)
        .put("tp", toPort)

    companion object {
        fun fromJsonObject(obj: JSONObject): ClockEdge? {
            val from = obj.optString("from").takeIf { it.isNotBlank() } ?: return null
            val fp = obj.optString("fp").takeIf { it.isNotBlank() } ?: return null
            val to = obj.optString("to").takeIf { it.isNotBlank() } ?: return null
            val tp = obj.optString("tp").takeIf { it.isNotBlank() } ?: return null
            return ClockEdge(from, fp, to, tp)
        }
    }
}

data class CustomClockGraph(
    val nodes: List<ClockNode> = CustomClockPresets.defaultGraph().nodes,
    val edges: List<ClockEdge> = CustomClockPresets.defaultGraph().edges
) {
    val usesCharging: Boolean get() = nodes.any { it.type == ClockNodeType.CHARGE_COLOR }

    fun nodeById(id: String?): ClockNode? = if (id == null) null else nodes.firstOrNull { it.id == id }

    fun outputNode(): ClockNode? = nodes.firstOrNull { it.type == ClockNodeType.OUTPUT }

    fun sanitized(): CustomClockGraph {
        val validNodes = nodes.distinctBy { it.id }.map { it.normalized() }.toMutableList()
        if (validNodes.none { it.type == ClockNodeType.OUTPUT }) {
            validNodes.add(ClockNode(id = "out", type = ClockNodeType.OUTPUT, x = 760f, y = 180f))
        }
        val byId = validNodes.associateBy { it.id }
        val validEdges = ArrayList<ClockEdge>(edges.size)
        val occupiedSingle = HashSet<Pair<String, String>>()
        for (e in edges) {
            val fn = byId[e.fromId] ?: continue
            val tn = byId[e.toId] ?: continue
            val outDef = fn.type.outputPort(e.fromPort) ?: continue
            val inDef = tn.type.inputPort(e.toPort) ?: continue
            if (outDef.type != inDef.type || fn.id == tn.id) continue
            if (!inDef.multi && !occupiedSingle.add(tn.id to inDef.id)) continue
            if (validEdges.any { it == e }) continue
            validEdges.add(e)
        }
        return CustomClockGraph(validNodes, validEdges)
    }

    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("nodes", JSONArray().apply { nodes.forEach { put(it.toJsonObject()) } })
        put("edges", JSONArray().apply { edges.forEach { put(it.toJsonObject()) } })
    }

    companion object {
        fun fromJsonObject(obj: JSONObject?): CustomClockGraph {
            if (obj == null) return CustomClockPresets.defaultGraph()
            val nodesArr = obj.optJSONArray("nodes") ?: return CustomClockPresets.defaultGraph()
            val parsedNodes = ArrayList<ClockNode>(nodesArr.length())
            for (i in 0 until nodesArr.length()) {
                nodesArr.optJSONObject(i)?.let { ClockNode.fromJsonObject(it)?.let(parsedNodes::add) }
            }
            if (parsedNodes.isEmpty()) return CustomClockPresets.defaultGraph()
            val edgesArr = obj.optJSONArray("edges")
            val parsedEdges = ArrayList<ClockEdge>()
            if (edgesArr != null) {
                for (i in 0 until edgesArr.length()) {
                    edgesArr.optJSONObject(i)?.let { ClockEdge.fromJsonObject(it)?.let(parsedEdges::add) }
                }
            }
            return CustomClockGraph(parsedNodes, parsedEdges).sanitized()
        }
    }
}

data class SavedClockStyle(
    val id: String,
    val name: String,
    val graph: CustomClockGraph,
    val savedAtMs: Long = 0L
) {
    fun normalized(): SavedClockStyle = copy(
        id = id.trim().ifBlank { "style_$savedAtMs" },
        name = name.trim().ifBlank { "未命名样式" }.take(24),
        graph = graph.sanitized()
    )

    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("savedAtMs", savedAtMs)
        put("graph", graph.toJsonObject())
    }

    companion object {
        fun fromJsonObject(obj: JSONObject): SavedClockStyle? {
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
            val name = obj.optString("name").ifBlank { "未命名样式" }
            val graphObj = obj.optJSONObject("graph") ?: return null
            return SavedClockStyle(
                id = id,
                name = name,
                graph = CustomClockGraph.fromJsonObject(graphObj),
                savedAtMs = obj.optLong("savedAtMs", 0L)
            ).normalized()
        }
    }
}

data class CustomClockConfig(
    val enabled: Boolean = false,
    val presetId: String = CustomClockPresets.DEFAULT_ID,
    val graph: CustomClockGraph = CustomClockPresets.defaultGraph(),
    val savedStyles: List<SavedClockStyle> = emptyList()
) {
    fun normalized(): CustomClockConfig = copy(
        graph = graph.sanitized(),
        savedStyles = savedStyles
            .map { it.normalized() }
            .distinctBy { it.id }
            .take(MAX_SAVED_STYLES)
    )

    fun saveStyle(name: String, nowMs: Long = System.currentTimeMillis(), overwriteId: String? = null): CustomClockConfig {
        val cleanName = name.trim().ifBlank { "样式 ${savedStyles.size + 1}" }.take(24)
        val existingIdx = if (overwriteId != null) savedStyles.indexOfFirst { it.id == overwriteId } else -1
        return if (existingIdx >= 0) {
            val updated = savedStyles.toMutableList()
            val prev = updated[existingIdx]
            updated[existingIdx] = prev.copy(name = cleanName, graph = graph.sanitized(), savedAtMs = nowMs)
            copy(presetId = prev.id, savedStyles = updated).normalized()
        } else {
            val newId = "saved_${nowMs}_${savedStyles.size + 1}"
            val entry = SavedClockStyle(
                id = newId,
                name = cleanName,
                graph = graph.sanitized(),
                savedAtMs = nowMs
            )
            copy(presetId = newId, savedStyles = (listOf(entry) + savedStyles).take(MAX_SAVED_STYLES)).normalized()
        }
    }

    fun deleteSavedStyle(styleId: String): CustomClockConfig {
        val remaining = savedStyles.filterNot { it.id == styleId }
        val nextPreset = if (presetId == styleId) CustomClockPresets.DEFAULT_ID else presetId
        return copy(presetId = nextPreset, savedStyles = remaining)
    }

    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("enabled", enabled)
        put("presetId", presetId)
        put("graph", graph.toJsonObject())
        if (savedStyles.isNotEmpty()) {
            put("savedStyles", JSONArray().apply { savedStyles.forEach { put(it.toJsonObject()) } })
        }
    }

    companion object {
        const val MAX_SAVED_STYLES = 24

        fun fromJsonObject(obj: JSONObject?): CustomClockConfig {
            if (obj == null) return CustomClockConfig()
            val savedArr = obj.optJSONArray("savedStyles")
            val parsedStyles = ArrayList<SavedClockStyle>()
            if (savedArr != null) {
                for (i in 0 until savedArr.length()) {
                    savedArr.optJSONObject(i)?.let { SavedClockStyle.fromJsonObject(it)?.let(parsedStyles::add) }
                }
            }
            return CustomClockConfig(
                enabled = obj.optBoolean("enabled", false),
                presetId = obj.optString("presetId", CustomClockPresets.DEFAULT_ID),
                graph = CustomClockGraph.fromJsonObject(obj.optJSONObject("graph")),
                savedStyles = parsedStyles
            ).normalized()
        }
    }
}

sealed class ResolvedColor {
    data object SystemTint : ResolvedColor()
    data class Solid(val argb: Int) : ResolvedColor()
    data class Gradient(val startArgb: Int, val endArgb: Int) : ResolvedColor()
}

data class CompiledFirstChar(
    val color: ResolvedColor,
    val count: Int,
    val scale: Float,
    val weight: Int
)

data class CompiledCharTint(
    val target: CharTintTarget,
    val color: ResolvedColor
)

data class CompiledPill(
    val bgColor: ResolvedColor,
    val radiusDp: Float,
    val padXDp: Float,
    val padYDp: Float
)

data class CompiledClockLayer(
    val nodeId: String,
    val type: ClockNodeType,
    val format: String,
    val text: String,
    val locale: WeekdayLocale,
    val sizeDp: Float,
    val weight: Int,
    val oxDp: Float,
    val oyDp: Float,
    val anchor: ClockAnchor,
    val letterSpacing: Float,
    val opacity: Float,
    val baseColor: ResolvedColor,
    val firstChar: CompiledFirstChar? = null,
    val charTints: List<CompiledCharTint> = emptyList(),
    val pill: CompiledPill? = null,
    val countdown: ClockCountdown = ClockCountdown.DEFAULT,
    val restXDp: Float? = null
)

data class CompiledClockConfig(
    val align: ClockAnchor,
    val widthDp: Float,
    val scale: Float,
    val layers: List<CompiledClockLayer>,
    val autoWidth: Boolean = true
) {
    val metrics: Set<ClockMetric> = layers.mapNotNullTo(mutableSetOf()) { it.type.metric }

    val hasSeconds: Boolean
        get() = layers.any { it.type == ClockNodeType.TIME && CustomClockFormatter.hasSecondsToken(it.format) }
}

internal fun roundHalf(v: Float): Float = (v * 2f).roundToInt() / 2f
