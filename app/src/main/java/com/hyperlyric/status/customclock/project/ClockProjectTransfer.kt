package com.hyperlyric.status.customclock.project

import com.hyperlyric.status.customclock.model.ClockEdge
import com.hyperlyric.status.customclock.model.ClockNodeType
import com.hyperlyric.status.customclock.model.CustomClockGraph
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** Exchange format only. Imported IDs describe the source, never keys to update in the library. */
internal object ClockProjectTransfer {
    private const val FORMAT = "hyperbar.clock-projects"
    private const val VERSION = 1
    const val MAX_BYTES = 2 * 1024 * 1024
    const val MAX_NODES = 128
    private const val MAX_EDGES = 384
    private val color = Regex("#?(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})")

    class TooLarge : IllegalArgumentException("文件超过 2 MiB，请分批导出项目")

    fun encode(projects: List<ClockProject>): String {
        require(projects.isNotEmpty())
        val ids = HashSet<String>()
        // Bound the result as we go instead of building a JSON tree for the entire library.
        val text = buildString {
            append("""{"format":"$FORMAT","version":$VERSION,"projects":[""")
            projects.forEachIndexed { index, project ->
                require(ids.add(project.id))
                project.validate()
                // In-memory callers can supply arbitrary graphs. Reject any silent repair.
                require(project.graph.sanitized() == project.graph)
                project.draft?.let { require(it.sanitized() == it) }
                if (index != 0) append(',')
                append(project.toJson())
                if (length > MAX_BYTES) throw TooLarge()
            }
            append("]}")
        }
        checkSize(text)
        return text
    }

    fun decode(text: String): List<ClockProject> {
        try {
            checkSize(text)
            val input = text.removePrefix("\uFEFF")
            val fieldCount = preflight(input)
            val parser = JSONTokener(input)
            val root = parser.nextValue() as JSONObject
            require(parser.nextClean() == '\u0000' && root.length() == 3)
            require(root.get("format") == FORMAT && root.get("version") == VERSION)
            val array = root.getJSONArray("projects")
            require(array.length() > 0)
            val ids = HashSet<String>()
            var fields = root.length()
            val projects = List(array.length()) { i ->
                val obj = array.getJSONObject(i)
                val project = ClockProject(
                    id = obj.get("id") as String,
                    name = obj.get("name") as String,
                    createdAtMs = obj.getLong("createdAtMs"),
                    updatedAtMs = obj.getLong("updatedAtMs"),
                    templateId = if (obj.has("templateId")) obj.get("templateId") as String else null,
                    pinned = obj.get("pinned") as Boolean,
                    graph = obj.graph("graph"),
                    draft = if (obj.has("draft")) obj.graph("draft") else null
                )
                require(ids.add(project.id))
                project.validate()
                // fromJsonObject already sanitized each graph. Comparing the raw input against
                // this exact typed result rejects every dropped node, edge or normalized value.
                fields += verifyFields(obj, project.toJson())
                project
            }
            // Android JSONObject overwrites duplicate keys; never accept a shadowed field.
            require(fields == fieldCount)
            return projects
        } catch (e: TooLarge) {
            throw e
        } catch (e: Exception) {
            throw IllegalArgumentException("时钟项目格式不正确或数据损坏", e)
        }
    }

    private fun ClockProject.toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("createdAtMs", createdAtMs)
        put("updatedAtMs", updatedAtMs)
        templateId?.let { put("templateId", it) }
        put("pinned", pinned)
        put("graph", graph.toJsonObject())
        draft?.let { put("draft", it.toJsonObject()) }
    }

    private fun JSONObject.graph(key: String): CustomClockGraph {
        val obj = getJSONObject(key)
        require(obj.getJSONArray("nodes").length() in 1..MAX_NODES)
        require(obj.getJSONArray("edges").length() <= MAX_EDGES)
        return CustomClockGraph.fromJsonObject(obj)
    }

    private fun ClockProject.validate() {
        require(id.validId() && (templateId == null || templateId.validId()))
        require(name.isNotBlank() && name.length <= 40 && name.none { it.isISOControl() })
        require(createdAtMs in 0..253402300799999L && updatedAtMs in 0..253402300799999L)
        graph.validate()
        draft?.validate()
    }

    private fun String.validId() = length in 1..128 && isNotBlank() && none { it.isISOControl() }

    private fun CustomClockGraph.validate() {
        require(nodes.size in 1..MAX_NODES && edges.size <= MAX_EDGES)
        require(nodes.count { it.type == ClockNodeType.OUTPUT } == 1)
        for (node in nodes) {
            require(node.id.validId())
            require(node.groupId.isEmpty() || node.groupId.validId())
            require(node.x in -100_000f..100_000f && node.y in -100_000f..100_000f)
            require(node.text.length <= 256 && node.format.length <= 128)
            require(node.countdown.customName.length <= 12)
            node.countdown.customDate?.let { require(it.year in 1900..2100) }
            require(color.matches(node.colorHex) && color.matches(node.colorHex2) && color.matches(node.chargeHex))
        }
        // Include unreachable components and both branches of charging colors. Do not compile first.
        val outgoing = edges.groupBy(ClockEdge::fromId)
        val incoming = edges.groupingBy(ClockEdge::toId).eachCount().toMutableMap()
        val ready = ArrayDeque(nodes.map { it.id }.filterNot { it in incoming })
        var visited = 0
        while (ready.isNotEmpty()) {
            visited++
            for (edge in outgoing[ready.removeFirst()].orEmpty()) {
                val count = incoming.getValue(edge.toId) - 1
                incoming[edge.toId] = count
                if (count == 0) ready.addLast(edge.toId)
            }
        }
        require(visited == nodes.size)
    }

    // The local model is deliberately forgiving: it supplies defaults, normalizes numbers and
    // drops invalid edges. Require an exact typed round trip at the external boundary instead.
    private fun verifyFields(raw: Any, expected: Any): Int {
        when (expected) {
            is JSONObject -> {
                require(raw is JSONObject && raw.length() == expected.length())
                var count = expected.length()
                for (key in expected.keys()) count += verifyFields(raw.get(key), expected.get(key))
                return count
            }
            is JSONArray -> {
                require(raw is JSONArray && raw.length() == expected.length())
                return (0 until raw.length()).sumOf { verifyFields(raw.get(it), expected.get(it)) }
            }
            is Double -> require(raw is Number && expected.isFinite() && raw.toDouble() == expected)
            is Number -> require((raw is Int || raw is Long) && (raw as Number).toLong() == expected.toLong())
            is String -> {
                require(raw == expected)
                expected.encodeToByteArray(throwOnInvalidSequence = true)
            }
            else -> require(raw == expected)
        }
        return 0
    }

    private fun checkSize(text: String) {
        if (text.length > MAX_BYTES || text.encodeToByteArray(throwOnInvalidSequence = true).size > MAX_BYTES) {
            throw TooLarge()
        }
    }

    // Bound nesting and token count *before* Android’s recursive, lenient org.json parser.
    // Only standard JSON tokens: no comments, single quotes, bare keys, hex numbers, etc.
    private val token = Regex(
        """\G(?:[\t\r\n ]++|[{}\[\]:]|,(?![\t\r\n ]*+[}\]])|"(?:[^"\\\x00-\x1f]++|\\(?:["\\/bfnrt]|u[0-9a-fA-F]{4}))*+\x22""" +
            """|(?:true|false|null|-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?)(?=[,}\]\t\r\n ]|$))"""
    )

    private fun preflight(input: String): Int {
        val matcher = token.toPattern().matcher(input)
        var depth = 0
        var fields = 0
        var entries = 0
        var pos = 0
        while (pos < input.length) {
            // Repeated region() calls can reset the entire native ICU input on Android.
            require(matcher.find() && matcher.start() == pos)
            when (input[pos]) {
                '{', '[' -> require(++depth <= 7 && ++entries <= 250_000)
                '}', ']' -> require(--depth >= 0)
                ':' -> fields++
                ',' -> require(++entries <= 250_000)
                '"' -> require(matcher.end() - pos <= 6 * 256 + 2)
                '-', in '0'..'9' -> require(matcher.end() - pos <= 64)
            }
            pos = matcher.end()
        }
        require(depth == 0)
        return fields
    }
}
