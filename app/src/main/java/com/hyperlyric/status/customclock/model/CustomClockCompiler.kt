package com.hyperlyric.status.customclock.model

import org.json.JSONArray
import org.json.JSONObject

/** Compiles a node graph into a flat renderable clock config and validates blueprint connections. */
object CustomClockCompiler {

    fun compile(graph: CustomClockGraph, charging: Boolean = false): CompiledClockConfig {
        val byId = graph.nodes.associateBy { it.id }
        val out = graph.outputNode()
        if (out == null) {
            return CompiledClockConfig(ClockAnchor.LEFT, 76f, 1f, emptyList())
        }
        val layerEdges = graph.edges.filter { it.toId == out.id && it.toPort == "layers" }
        val layers = layerEdges.mapNotNull { edge ->
            evalLayerChain(edge.fromId, graph, byId, charging, HashSet())
        }
        return CompiledClockConfig(
            align = out.align,
            widthDp = out.widthDp.coerceIn(28f, 180f),
            scale = out.scale.coerceIn(0.6f, 1.6f),
            layers = layers,
            autoWidth = out.autoWidth
        )
    }

    private fun evalLayerChain(
        nodeId: String,
        graph: CustomClockGraph,
        byId: Map<String, ClockNode>,
        charging: Boolean,
        visited: MutableSet<String>
    ): CompiledClockLayer? {
        if (!visited.add(nodeId)) return null
        val node = byId[nodeId] ?: return null
        return when (node.type) {
            ClockNodeType.TIME,
            ClockNodeType.DATE,
            ClockNodeType.WEEKDAY,
            ClockNodeType.COUNTDOWN,
            ClockNodeType.CPU_TEMP, ClockNodeType.BATTERY_TEMP, ClockNodeType.CPU_USAGE, ClockNodeType.GPU_USAGE,
            ClockNodeType.TEXT -> {
                val baseColor = resolveInputColor(node, "color", graph, byId, charging)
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
                    anchor = node.anchor,
                    letterSpacing = node.letterSpacing,
                    opacity = node.opacity,
                    baseColor = baseColor
                )
            }
            ClockNodeType.FIRST_CHAR -> {
                val inEdge = graph.edges.firstOrNull { it.toId == node.id && it.toPort == "in" } ?: return null
                val base = evalLayerChain(inEdge.fromId, graph, byId, charging, visited) ?: return null
                val fcColor = resolveInputColor(node, "color", graph, byId, charging)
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
                val inEdge = graph.edges.firstOrNull { it.toId == node.id && it.toPort == "in" } ?: return null
                val base = evalLayerChain(inEdge.fromId, graph, byId, charging, visited) ?: return null
                val tintColor = resolveInputColor(node, "color", graph, byId, charging)
                    ?: ResolvedColor.Solid(CustomClockFormatter.parseHexColor(node.colorHex, 0xFF9DB5E5.toInt()))
                base.copy(charTints = base.charTints + CompiledCharTint(node.tintTarget, tintColor))
            }
            ClockNodeType.PILL -> {
                val inEdge = graph.edges.firstOrNull { it.toId == node.id && it.toPort == "in" } ?: return null
                val base = evalLayerChain(inEdge.fromId, graph, byId, charging, visited) ?: return null
                val bgColor = resolveInputColor(node, "bg", graph, byId, charging)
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

    private fun resolveInputColor(
        node: ClockNode,
        portId: String,
        graph: CustomClockGraph,
        byId: Map<String, ClockNode>,
        charging: Boolean
    ): ResolvedColor? {
        val edge = graph.edges.firstOrNull { it.toId == node.id && it.toPort == portId } ?: return null
        return evalColorNode(edge.fromId, graph, byId, charging, HashSet())
    }

    private fun evalColorNode(
        nodeId: String,
        graph: CustomClockGraph,
        byId: Map<String, ClockNode>,
        charging: Boolean,
        visited: MutableSet<String>
    ): ResolvedColor? {
        if (!visited.add(nodeId)) return null
        val node = byId[nodeId] ?: return null
        return when (node.type) {
            ClockNodeType.COLOR -> ResolvedColor.Solid(CustomClockFormatter.parseHexColor(node.colorHex))
            ClockNodeType.GRADIENT -> ResolvedColor.Gradient(
                startArgb = CustomClockFormatter.parseHexColor(node.colorHex, 0xFF7AF0C5.toInt()),
                endArgb = CustomClockFormatter.parseHexColor(node.colorHex2, 0xFF72C4FF.toInt())
            )
            ClockNodeType.SYSTEM_COLOR -> ResolvedColor.SystemTint
            ClockNodeType.CHARGE_COLOR -> {
                val port = if (charging) "charging" else "normal"
                val fallback = if (charging) node.chargeHex else node.colorHex
                resolveInputColor(node, port, graph, byId, charging)
                    ?: ResolvedColor.Solid(CustomClockFormatter.parseHexColor(fallback))
            }
            else -> null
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
            for (e in graph.edges) {
                if (e.fromId == cur) stack.addLast(e.toId)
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
        val byId = graph.nodes.associateBy { it.id }
        val cols = Array(6) { ArrayList<ClockNode>() }
        for (n in graph.nodes) {
            val col = when (n.type.category) {
                ClockNodeCategory.COLOR -> {
                    if (graph.edges.any { it.toId == n.id }) 1 else 0
                }
                ClockNodeCategory.SOURCE -> 2
                ClockNodeCategory.MODIFIER -> {
                    val chainedFromMod = graph.edges.any { e ->
                        e.toId == n.id && e.toPort == "in" && byId[e.fromId]?.type?.category == ClockNodeCategory.MODIFIER
                    }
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
        ClockNodeType.CPU_TEMP, ClockNodeType.BATTERY_TEMP, ClockNodeType.CPU_USAGE, ClockNodeType.GPU_USAGE,
        ClockNodeType.TIME, ClockNodeType.DATE, ClockNodeType.WEEKDAY, ClockNodeType.TEXT, ClockNodeType.COUNTDOWN -> 148f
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
