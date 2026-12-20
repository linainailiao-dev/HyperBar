package com.hyperlyric.status.customclock.model

import org.json.JSONArray
import org.json.JSONObject

/** Indexed once per immutable editor snapshot. Only the output accepts ordered, multiple links. */
internal class ClockGraphIndex(graph: CustomClockGraph) {
    val nodes = HashMap<String, ClockNode>(graph.nodes.size)
    val output = graph.nodes.firstOrNull { it.type == ClockNodeType.OUTPUT }
    private val inputs = HashMap<Pair<String, String>, ClockEdge>()
    val layers = ArrayList<ClockEdge>()
    val outgoing by lazy { graph.edges.groupBy(ClockEdge::fromId) }
    val normal by lazy { CustomClockCompiler.evaluate(this, charging = false) }
    val charging by lazy { CustomClockCompiler.evaluate(this, charging = true) }

    init {
        for (node in graph.nodes) nodes.putIfAbsent(node.id, node)
        for (edge in graph.edges) {
            if (edge.toPort == "layers") {
                if (edge.toId == output?.id) layers.add(edge)
            } else inputs.putIfAbsent(edge.toId to edge.toPort, edge)
        }
    }

    fun input(id: String, port: String): ClockEdge? = inputs[id to port]
}

/** Compiles a node graph into a flat renderable clock config and validates blueprint connections. */
object CustomClockCompiler {

    fun compile(graph: CustomClockGraph, charging: Boolean = false): CompiledClockConfig =
        if (charging) graph.index.charging else graph.index.normal

    internal fun evaluate(index: ClockGraphIndex, charging: Boolean): CompiledClockConfig {
        val out = index.output ?: return CompiledClockConfig(ClockAnchor.LEFT, 76f, 1f, emptyList())
        val evaluator = Evaluator(index, charging)
        val layers = index.layers.mapNotNull { evaluator.evalLayerChain(it.fromId, HashSet()) }
        return CompiledClockConfig(
            align = out.align,
            widthDp = out.widthDp.coerceIn(28f, 180f),
            scale = out.scale.coerceIn(0.6f, 1.6f),
            layers = layers,
            autoWidth = out.autoWidth,
            usesCharging = evaluator.usesCharging
        )
    }

    private class Evaluator(val index: ClockGraphIndex, val charging: Boolean) {
        var usesCharging = false
            private set

        fun evalLayerChain(nodeId: String, visited: MutableSet<String>): CompiledClockLayer? {
            if (!visited.add(nodeId)) return null
            val node = index.nodes[nodeId] ?: return null
            return when (node.type) {
                ClockNodeType.TIME, ClockNodeType.DATE, ClockNodeType.COUNTDOWN, ClockNodeType.TEXT, ClockNodeType.WEEKDAY,
                ClockNodeType.CPU_TEMP, ClockNodeType.BATTERY_TEMP, ClockNodeType.CPU_USAGE, ClockNodeType.GPU_USAGE,
                ClockNodeType.POWER, ClockNodeType.MEMORY_AVAILABLE, ClockNodeType.MEMORY_USAGE,
                ClockNodeType.CPU_FREQ, ClockNodeType.GPU_FREQ, ClockNodeType.REFRESH_RATE,
                ClockNodeType.LUNAR, ClockNodeType.SOLAR_TERM, ClockNodeType.FESTIVAL,
                ClockNodeType.PROGRESS, ClockNodeType.SPARKLINE -> {
                    if (node.visibility.needsCharging) usesCharging = true
                    val baseColor = resolveInputColor(node, "color")
                        ?: ResolvedColor.Solid(CustomClockFormatter.parseHexColor(node.colorHex))
                    CompiledClockLayer(
                        nodeId = node.id,
                        type = node.type,
                        format = node.format,
                        text = node.text,
                        countdown = node.countdown,
                        locale = node.locale,
                        sizeDp = node.sizeDp,
                        weight = node.weight,
                        oxDp = node.oxDp,
                        oyDp = node.oyDp,
                        restXDp = node.restXDp,
                        visibility = node.visibility,
                        showInState = node.visibility.allows(charging),
                        warning = node.warning,
                        chart = if (node.type.isChart) node.chart else null,
                        anchor = node.anchor,
                        letterSpacing = node.letterSpacing,
                        opacity = node.opacity,
                        baseColor = baseColor
                    )
                }
                ClockNodeType.FIRST_CHAR -> {
                    val inEdge = index.input(node.id, "in") ?: return null
                    val base = evalLayerChain(inEdge.fromId, visited) ?: return null
                    val fcColor = resolveInputColor(node, "color")
                        ?: ResolvedColor.Solid(CustomClockFormatter.parseHexColor(node.colorHex, 0xFFFF5B6E.toInt()))
                    base.copy(
                        firstChar = CompiledFirstChar(
                            color = fcColor,
                            count = node.firstCharCount,
                            scale = node.firstCharScale,
                            weight = node.firstCharWeight
                        )
                    )
                }
                ClockNodeType.CHAR_TINT -> {
                    val inEdge = index.input(node.id, "in") ?: return null
                    val base = evalLayerChain(inEdge.fromId, visited) ?: return null
                    val tintColor = resolveInputColor(node, "color")
                        ?: ResolvedColor.Solid(CustomClockFormatter.parseHexColor(node.colorHex, 0xFF9DB5E5.toInt()))
                    base.copy(charTints = base.charTints + CompiledCharTint(node.tintTarget, tintColor))
                }
                ClockNodeType.PILL -> {
                    val inEdge = index.input(node.id, "in") ?: return null
                    val base = evalLayerChain(inEdge.fromId, visited) ?: return null
                    val bgColor = resolveInputColor(node, "bg")
                        ?: ResolvedColor.Solid(CustomClockFormatter.parseHexColor(node.colorHex, 0xFFFF4D4F.toInt()))
                    base.copy(
                        pill = CompiledPill(
                            bgColor = bgColor,
                            radiusDp = node.pillRadiusDp,
                            padXDp = node.pillPadXDp,
                            padYDp = node.pillPadYDp
                        )
                    )
                }
                else -> null
            }
        }

        private fun resolveInputColor(node: ClockNode, portId: String): ResolvedColor? {
            val edge = index.input(node.id, portId) ?: return null
            var color = index.nodes[edge.fromId] ?: return null
            // Only charge switches accept color inputs. Keep both ports indexed so the next
            // battery event can take the other branch without rescanning the graph.
            var remaining = index.nodes.size
            while (color.type == ClockNodeType.CHARGE_COLOR) {
                if (remaining-- == 0) return null // malformed local cycle
                usesCharging = true
                val port = if (charging) "charging" else "normal"
                val upstream = index.input(color.id, port)?.let { index.nodes[it.fromId] }
                if (upstream == null) {
                    val fallback = if (charging) color.chargeHex else color.colorHex
                    return ResolvedColor.Solid(CustomClockFormatter.parseHexColor(fallback))
                }
                color = upstream
            }
            return when (color.type) {
                ClockNodeType.COLOR -> ResolvedColor.Solid(CustomClockFormatter.parseHexColor(color.colorHex))
                ClockNodeType.GRADIENT -> ResolvedColor.Gradient(
                    startArgb = CustomClockFormatter.parseHexColor(color.colorHex, 0xFF7AF0C5.toInt()),
                    endArgb = CustomClockFormatter.parseHexColor(color.colorHex2, 0xFF72C4FF.toInt())
                )
                ClockNodeType.SYSTEM_COLOR -> ResolvedColor.SystemTint
                else -> null
            }
        }
    }

    fun wouldCreateCycle(graph: CustomClockGraph, fromId: String, toId: String): Boolean {
        if (fromId == toId) return true
        val stack = ArrayDeque<String>()
        val seen = HashSet<String>()
        stack.addLast(toId)
        while (stack.isNotEmpty()) {
            val cur = stack.removeLast()
            if (cur == fromId) return true
            if (!seen.add(cur)) continue
            for (e in graph.index.outgoing[cur].orEmpty()) {
                stack.addLast(e.toId)
            }
        }
        return false
    }

    fun connect(
        graph: CustomClockGraph,
        fromId: String,
        fromPort: String,
        toId: String,
        toPort: String
    ): CustomClockGraph? {
        val fn = graph.nodeById(fromId) ?: return null
        val tn = graph.nodeById(toId) ?: return null
        val outDef = fn.type.outputPort(fromPort) ?: return null
        val inDef = tn.type.inputPort(toPort) ?: return null
        if (outDef.type != inDef.type) return null
        if (wouldCreateCycle(graph, fromId, toId)) return null
        val candidate = ClockEdge(fromId, fromPort, toId, toPort)
        if (graph.edges.any { it == candidate }) return graph
        val kept = if (inDef.multi) {
            graph.edges
        } else {
            graph.edges.filterNot { it.toId == toId && it.toPort == toPort }
        }
        return graph.copy(edges = kept + candidate)
    }

    /** Topological left-to-right auto layout inspired by android思维导图's non-overlapping spacing. */
    fun autoLayout(
        graph: CustomClockGraph,
        heightOf: (ClockNode) -> Float = { estimatedHeightDp(it) }
    ): CustomClockGraph {
        val index = graph.index
        val cols = Array(6) { ArrayList<ClockNode>() }
        for (n in graph.nodes) {
            val col = when (n.type.category) {
                ClockNodeCategory.COLOR -> {
                    if (n.type.inputs.any { index.input(n.id, it.id) != null }) 1 else 0
                }
                ClockNodeCategory.SOURCE -> 2
                ClockNodeCategory.MODIFIER -> {
                    val source = index.input(n.id, "in")?.fromId
                    val chainedFromMod = index.nodes[source]?.type?.category == ClockNodeCategory.MODIFIER
                    if (chainedFromMod) 4 else 3
                }
                ClockNodeCategory.OUTPUT -> 5
            }
            cols[col].add(n)
        }
        val moved = HashMap<String, Pair<Float, Float>>()
        var curX = 24f
        val gapX = 224f
        val gapY = 24f
        for (col in cols) {
            if (col.isEmpty()) continue
            var curY = 24f
            for (n in col) {
                moved[n.id] = curX to curY
                curY += heightOf(n) + gapY
            }
            curX += gapX
        }
        return graph.copy(
            nodes = graph.nodes.map { n ->
                val (nx, ny) = moved[n.id] ?: return@map n
                n.copy(x = nx, y = ny)
            }
        )
    }

    fun estimatedHeightDp(node: ClockNode): Float = when (node.type) {
        ClockNodeType.SYSTEM_COLOR -> 82f
        ClockNodeType.COLOR -> 98f
        ClockNodeType.GRADIENT -> 112f
        ClockNodeType.CHARGE_COLOR -> 122f
        ClockNodeType.CHAR_TINT -> 124f
        ClockNodeType.FIRST_CHAR -> 136f
        ClockNodeType.PILL -> 136f
        ClockNodeType.OUTPUT -> 132f
        ClockNodeType.TIME, ClockNodeType.DATE, ClockNodeType.COUNTDOWN, ClockNodeType.TEXT, ClockNodeType.WEEKDAY,
        ClockNodeType.CPU_TEMP, ClockNodeType.BATTERY_TEMP, ClockNodeType.CPU_USAGE, ClockNodeType.GPU_USAGE,
        ClockNodeType.POWER, ClockNodeType.MEMORY_AVAILABLE, ClockNodeType.MEMORY_USAGE,
        ClockNodeType.CPU_FREQ, ClockNodeType.GPU_FREQ, ClockNodeType.REFRESH_RATE,
        ClockNodeType.LUNAR, ClockNodeType.SOLAR_TERM, ClockNodeType.FESTIVAL,
        ClockNodeType.PROGRESS, ClockNodeType.SPARKLINE -> 148f
    }

    /** Generates a clean human-readable compiled JSON preview (read-only export in UI). */
    fun toPreviewJsonString(graph: CustomClockGraph, charging: Boolean = false): String {
        val c = compile(graph, charging)
        val root = JSONObject().apply {
            put("version", 1)
            put("mode", if (charging) "charging" else "normal")
            put("canvas", JSONObject().apply {
                put("align", c.align.key)
                put("autoWidth", c.autoWidth)
                put("widthDp", c.widthDp.toDouble())
                put("scale", c.scale.toDouble())
            })
            put("items", JSONArray().apply {
                for (l in c.layers) {
                    put(JSONObject().apply {
                        put("id", l.nodeId)
                        if (l.visibility != ClockVisibility.ALWAYS) put("visibility", l.visibility.name)
                        l.warning?.let { put("warning", it.toJson()) }
                        l.chart?.let { put("chart", it.toJson()) }
                        val source = graph.index.nodes[l.nodeId]
                        if (source?.locked == true) put("locked", true)
                        if (!source?.groupId.isNullOrEmpty()) put("groupId", source?.groupId)
                        put("type", l.type.key)
                        if (l.type == ClockNodeType.COUNTDOWN) put("countdown", l.countdown.toJsonObject())
                        else put("format", if (l.type == ClockNodeType.TEXT) l.text else l.format)
                        if (l.type == ClockNodeType.WEEKDAY) put("locale", l.locale.key)
                        put("x", l.oxDp.toDouble())
                        put("y", l.oyDp.toDouble())
                        l.restXDp?.let { put("restXDp", it.toDouble()) }
                        put("anchor", l.anchor.key)
                        put("size", l.sizeDp.toDouble())
                        put("weight", l.weight)
                        put("color", colorToJson(l.baseColor))
                        l.firstChar?.let { fc ->
                            put("firstCharColor", colorToJson(fc.color))
                            put("firstCharCount", fc.count)
                            put("firstCharScale", fc.scale.toDouble())
                        }
                        if (l.charTints.isNotEmpty()) {
                            put("charTints", JSONArray().apply {
                                l.charTints.forEach { t ->
                                    put(JSONObject().put("target", t.target.key).put("color", colorToJson(t.color)))
                                }
                            })
                        }
                        l.pill?.let { p ->
                            put("bg", colorToJson(p.bgColor))
                            put("radius", p.radiusDp.toDouble())
                        }
                    })
                }
            })
        }
        return root.toString(2)
    }

    private fun colorToJson(c: ResolvedColor): Any = when (c) {
        ResolvedColor.SystemTint -> "system"
        is ResolvedColor.Solid -> String.format("#%08X", c.argb)
        is ResolvedColor.Gradient -> JSONArray()
            .put(String.format("#%06X", c.startArgb and 0xFFFFFF))
            .put(String.format("#%06X", c.endArgb and 0xFFFFFF))
    }
}
