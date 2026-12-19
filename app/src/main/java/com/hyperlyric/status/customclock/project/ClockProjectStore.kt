package com.hyperlyric.status.customclock.project

import android.content.Context
import com.hyperlyric.status.customclock.model.CustomClockConfig
import com.hyperlyric.status.customclock.model.CustomClockGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Private app data. Only the applied snapshot goes in the cross-process configuration. */
internal class ClockProjectStore(context: Context) {
    private val prefs = context.getSharedPreferences("clock_projects", Context.MODE_PRIVATE)

    // Commit the first library before retiring savedStyles. If interrupted between the two
    // commits, reuse the same IDs on retry instead of importing everything a second time.
    suspend fun open(config: CustomClockConfig): ClockMigration = withContext(Dispatchers.IO) {
        val index = prefs.getString("index", null)
        if (index == null) {
            val migration = migrateClockProjects(config, System.currentTimeMillis())
            val editor = prefs.edit().putString("firstSelection", migration.selectedId)
            migration.projects.forEach { editor.putString("doc:${it.id}", it.toLocalJson()) }
            check(editor.putString("index", JSONArray(migration.projects.map { it.id }).toString()).commit())
            migration
        } else {
            val ids = JSONArray(index)
            val projects = List(ids.length()) { i ->
                val id = ids.getString(i)
                readClockProject(id, checkNotNull(prefs.getString("doc:$id", null)))
            }
            ClockMigration(projects, prefs.getString("firstSelection", null) ?: config.presetId)
        }
    }

    /** One editor transaction per user action. No re-encoding the other graphs on a draft edit. */
    fun write(before: List<ClockProject>, after: List<ClockProject>) {
        if (before == after) return
        val old = before.associateBy { it.id }
        val next = after.map { it.id }
        val edit = prefs.edit()
        if (next != old.keys.toList()) {
            (old.keys - next.toSet()).forEach { edit.remove("doc:$it") }
            edit.putString("index", JSONArray(next).toString())
        }
        after.forEach { if (it != old[it.id]) edit.putString("doc:${it.id}", it.toLocalJson()) }
        edit.apply()
    }
}

internal fun ClockProject.toLocalJson(): String = JSONObject().apply {
    put("name", name)
    put("created", createdAtMs)
    put("updated", updatedAtMs)
    put("pinned", pinned)
    templateId?.let { put("template", it) }
    put("graph", graph.toJsonObject())
    draft?.let { put("draft", it.toJsonObject()) }
}.toString()

internal fun readClockProject(id: String, text: String): ClockProject {
    val obj = JSONObject(text)
    return ClockProject(
        id, obj.getString("name"), CustomClockGraph.fromJsonObject(obj.getJSONObject("graph")),
        obj.getLong("created"), obj.getLong("updated"), obj.optString("template", "").ifEmpty { null },
        obj.optBoolean("pinned"), obj.optJSONObject("draft")?.let { CustomClockGraph.fromJsonObject(it) }
    )
}
