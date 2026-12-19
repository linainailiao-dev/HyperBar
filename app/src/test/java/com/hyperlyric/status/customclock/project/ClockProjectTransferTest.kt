package com.hyperlyric.status.customclock.project

import com.hyperlyric.status.customclock.model.ClockCountdown
import com.hyperlyric.status.customclock.model.ClockEdge
import com.hyperlyric.status.customclock.model.ClockFestival
import com.hyperlyric.status.customclock.model.ClockNode
import com.hyperlyric.status.customclock.model.ClockNodeType
import com.hyperlyric.status.customclock.model.CustomClockGraph
import com.hyperlyric.status.customclock.model.CustomClockPresets
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ClockProjectTransferTest {
    private val transfer = ClockProjectTransfer
    private val saved = ClockProject.template(CustomClockPresets.all.first(), 1_760_000_000_001L)
    private val graph = ClockProject.starter(blank = false)
    private val project = saved.copy(graph = graph, draft = ClockProject.starter(blank = true))
    private val json = transfer.encode(listOf(project))

    @Test fun backupRoundTripsEveryTemplateAndBothVersionsWithoutLosingMetadata() {
        val event = ClockCountdown(ClockFestival.CUSTOM, "纪念日", LocalDate.of(2028, 2, 29), yearly = false)
        val draft = graph.copy(nodes = graph.nodes + listOf(
            ClockNode("event", ClockNodeType.COUNTDOWN, countdown = event),
            ClockNode("emoji", ClockNodeType.TEXT, text = "🍀\n\t\"{/}:\\", x = -3.125f, opacity = 0.77f)
        ))
        val projects = CustomClockPresets.all.map { ClockProject.template(it, 1_750_000_000_010L) } +
            saved.copy(id = "custom", name = "测试🌞", draft = draft, pinned = true, templateId = null)
        val backup = transfer.encode(projects)
        assertEquals(projects, transfer.decode(backup))
        assertEquals(projects, transfer.decode("\uFEFF" + JSONObject(backup).toString(2)))
        assertEquals(listOf(project), transfer.decode(json))
    }

    @Test fun importingATemplateAsACopyNeverOverwritesOrRelinksIt() {
        val merged = listOf(saved).addCopies(transfer.decode(json), importing = true)
        assertEquals(saved, merged.first())
        assertNotEquals(saved.id, merged.last().id)
        assertNull(merged.last().templateId)
        assertEquals(project.draft, merged.last().draft)
    }

    @Test fun rejectPreviewWrongVersionUnexpectedKeysAndInvalidJsonSyntax() {
        listOf(
            "", "{}", "[]", "null", "{\"version\":1,\"items\":[]}", graph.toJsonObject().toString(),
            JSONObject(json).put("projects", JSONArray()).toString(),
            JSONObject(json).put("version", 2).toString(), JSONObject(json).put("version", "1").toString(),
            JSONObject(json).put("format", "other").toString(), json + json, json + " trailing",
            json.replaceFirst("{", "{\"version\":1,"), json.replaceFirst("{", "{/*comment*/"),
            json.replaceFirst("\"version\"", "version"), json.dropLast(1) + ",}", "[".repeat(20_000)
        ).forEach(::reject)
        invalidProject { put("extra", true) }
        invalidProject { put("pinned", "false") }
        invalidProject { put("createdAtMs", "100") }
        invalidProject { put("updatedAtMs", -1) }
        invalidProject { remove("graph") }
        invalidProject { put("draft", JSONObject.NULL) }
        invalidProject { put("name", " ") }
        invalidProject { put("name", "a".repeat(41)) }
        invalidProject { put("id", "b".repeat(129)) }
    }

    @Test fun rejectInvalidMemberWithoutRestoringAnyPartOfTheBatch() {
        val root = JSONObject(json)
        val projects = root.getJSONArray("projects")
        val duplicate = JSONObject(projects.getJSONObject(0).toString())
        projects.put(duplicate)
        reject(root.toString())
        duplicate.put("id", "other").getJSONObject("draft").put("nodes", JSONArray())
        reject(root.toString())
    }

    @Test fun rejectEmptyOrMalformedGraphsInsteadOfSanitizingThem() {
        invalidGraph { put("nodes", JSONArray()) }
        invalidGraph { put("edges", JSONArray()).getJSONArray("nodes").remove(2) }
        invalidGraph { getJSONArray("nodes").put(ClockNode("another", ClockNodeType.OUTPUT).toJsonObject()) }
        invalidGraph { getJSONArray("nodes").put(getJSONArray("nodes").getJSONObject(1)) }
        invalidGraph { getJSONArray("nodes").getJSONObject(1).put("type", "futureNode") }
        invalidGraph { getJSONArray("edges").put(ClockEdge("missing", "layer", "out", "layers").toJsonObject()) }
        invalidGraph { getJSONArray("edges").put(getJSONArray("edges").getJSONObject(0)) }
        invalidGraph { getJSONArray("edges").getJSONObject(1).put("tp", "unknown") }
        invalidGraph { getJSONArray("edges").getJSONObject(0).put("to", "out").put("tp", "layers") }
        invalidGraph {
            getJSONArray("nodes").put(ClockNode("red", ClockNodeType.COLOR).toJsonObject())
            getJSONArray("edges").put(ClockEdge("red", "color", "time", "color").toJsonObject())
        }
    }

    @Test fun rejectEvenAnUnreachableCycleAndAnInvalidDraft() {
        val cycle = graph.copy(
            nodes = graph.nodes + listOf(ClockNode("a", ClockNodeType.CHARGE_COLOR), ClockNode("b", ClockNodeType.CHARGE_COLOR)),
            edges = graph.edges + listOf(ClockEdge("a", "color", "b", "charging"), ClockEdge("b", "color", "a", "normal"))
        )
        invalidProject { put("graph", cycle.toJsonObject()) }
        invalidProject { put("draft", cycle.toJsonObject()) }
        assertThrows(IllegalArgumentException::class.java) { transfer.encode(listOf(project.copy(draft = cycle))) }
    }

    @Test fun rejectWrongTypesOverflowUnknownEnumAndOverlongText() {
        invalidTime { put("x", "NaN") }
        invalidTime { put("y", Double.MAX_VALUE) }
        invalidTime { put("weight", 650.2) }
        invalidTime { put("colorHex", "#xyz") }
        invalidTime { put("opacity", 2) }
        invalidTime { put("format", "a".repeat(129)) }
        invalidTime { put("anchor", "unknown") }
        invalidTime { put("sizeDp", "13") }
        invalidTime { remove("format") }
        invalidGraph { getJSONArray("nodes").put(ClockNode("long", ClockNodeType.TEXT, text = "a".repeat(257)).toJsonObject()) }
        reject(json.replaceFirst("\"x\":24", "\"x\":1e500"))
    }

    @Test fun enforceGraphAndByteLimitsForFilesAndPastedText() {
        invalidGraph {
            val nodes = getJSONArray("nodes")
            repeat(128) { nodes.put(ClockNode("id$it", ClockNodeType.COLOR).toJsonObject()) }
        }
        val limit = ClockProjectTransfer.MAX_BYTES
        assertThrows(ClockProjectTransfer.TooLarge::class.java) { transfer.decode("中".repeat(limit / 3 + 1)) }
        assertThrows(ClockProjectTransfer.TooLarge::class.java) { ByteArray(limit + 1).inputStream().readProjectBytes() }
        assertEquals(limit, ByteArray(limit).inputStream().readProjectBytes().size)
    }

    private fun invalidTime(change: JSONObject.() -> Unit) = invalidGraph {
        getJSONArray("nodes").getJSONObject(1).change()
    }

    private fun invalidGraph(change: JSONObject.() -> Unit) = invalidProject {
        getJSONObject("graph").change()
    }

    private fun invalidProject(change: JSONObject.() -> Unit) {
        val root = JSONObject(json)
        root.getJSONArray("projects").getJSONObject(0).change()
        reject(root.toString())
    }

    private fun reject(input: String) {
        assertThrows(IllegalArgumentException::class.java) { transfer.decode(input) }
    }
}
