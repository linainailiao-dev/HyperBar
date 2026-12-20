package com.hyperlyric.status.customclock.project

import com.hyperlyric.status.customclock.model.ClockEdge
import com.hyperlyric.status.customclock.model.ClockNode
import com.hyperlyric.status.customclock.model.ClockNodeType
import com.hyperlyric.status.customclock.model.CustomClockCompiler
import com.hyperlyric.status.customclock.model.CustomClockConfig
import com.hyperlyric.status.customclock.model.CustomClockGraph
import com.hyperlyric.status.customclock.model.CustomClockPreset
import com.hyperlyric.status.customclock.model.CustomClockPresets
import java.util.UUID

/** A saved work and its optional working copy. Neither is a live SystemUI binding. */
internal data class ClockProject(
    val id: String,
    val name: String,
    val graph: CustomClockGraph,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val templateId: String? = null,
    val pinned: Boolean = false,
    val draft: CustomClockGraph? = null
) {
    fun withDraft(value: CustomClockGraph) = copy(draft = value.takeUnless { it == graph })

    fun saved(value: CustomClockGraph, now: Long = System.currentTimeMillis()) =
        copy(graph = value.sanitized(), updatedAtMs = now, draft = null)

    fun applied(): CustomClockConfig? {
        if (!CustomClockCompiler.compile(graph).hasDisplayContent) return null
        return CustomClockConfig(enabled = true, presetId = id, graph = graph)
    }

    companion object {
        fun create(name: String, graph: CustomClockGraph, now: Long = System.currentTimeMillis()) =
            ClockProject(UUID.randomUUID().toString(), name.trim().take(40), graph, now, now)

        fun template(preset: CustomClockPreset, now: Long) = ClockProject(
            preset.id, preset.name, preset.graph.sanitized(), now, now, templateId = preset.id
        )

        fun starter(blank: Boolean): CustomClockGraph {
            val output = ClockNode("out", ClockNodeType.OUTPUT, x = 536f, y = 64f)
            if (blank) return CustomClockGraph(listOf(output), emptyList())
            return CustomClockGraph(
                listOf(
                    ClockNode("system", ClockNodeType.SYSTEM_COLOR, x = 24f, y = 64f),
                    ClockNode("time", ClockNodeType.TIME, x = 280f, y = 24f, format = "HH:mm", sizeDp = 13f, weight = 700),
                    output
                ),
                listOf(ClockEdge("system", "color", "time", "color"), ClockEdge("time", "layer", "out", "layers"))
            )
        }
    }
}

/** Keep both versions when the old editor had changed the active graph in place. */
internal data class ClockMigration(val projects: List<ClockProject>, val selectedId: String)

internal fun migrateClockProjects(config: CustomClockConfig, now: Long): ClockMigration {
    val projects = CustomClockPresets.all.map { ClockProject.template(it, now) }.toMutableList()
    var selected = config.presetId
    for (style in config.savedStyles) {
        val id = if (projects.any { it.id == style.id }) UUID.randomUUID().toString() else style.id
        val time = style.savedAtMs.takeIf { it > 0 } ?: now
        projects.add(ClockProject(id, style.name, style.graph, time, time))
        if (style.id == config.presetId) selected = id
    }
    val matched = projects.find { it.id == selected }
    if (matched?.graph != config.graph) {
        val current = ClockProject.create(matched?.let { "${it.name} · 原使用版" } ?: "原来的时钟", config.graph, now)
        projects.add(0, current)
        selected = current.id
    }
    return ClockMigration(projects, selected)
}

private class ProjectNames(projects: List<ClockProject>) {
    private val used = projects.mapTo(HashSet()) { it.name }
    private val nextSuffix = mutableMapOf<String, Int>()

    fun claim(requested: String): String {
        val base = requested.trim().ifBlank { "我的时钟" }.take(40).trimEnd()
        if (used.add(base)) return base
        var i = nextSuffix[base] ?: 2
        while (true) {
            val suffix = " (${i++})"
            val candidate = base.take(40 - suffix.length) + suffix
            if (used.add(candidate)) {
                nextSuffix[base] = i
                return candidate
            }
        }
    }
}

internal fun List<ClockProject>.uniqueName(requested: String) = ProjectNames(this).claim(requested)

/** Imports are additive. An external ID can never replace a local or built-in project. */
internal fun List<ClockProject>.addCopies(
    sources: List<ClockProject>, importing: Boolean = false, name: String? = null, now: Long = System.currentTimeMillis()
): List<ClockProject> {
    val result = toMutableList()
    val names = ProjectNames(this)
    for (source in sources) {
        val requested = name ?: if (importing) source.name else source.name.take(35) + " · 副本"
        result += source.copy(
            id = UUID.randomUUID().toString(), name = names.claim(requested), templateId = null,
            pinned = importing && source.pinned,
            createdAtMs = if (importing) source.createdAtMs else now,
            updatedAtMs = if (importing) source.updatedAtMs else now
        )
    }
    return result
}

internal fun List<ClockProject>.restoreTemplates(id: String?, now: Long = System.currentTimeMillis()): List<ClockProject> {
    val result = toMutableList()
    for (preset in CustomClockPresets.all) {
        if (id != null && id != preset.id) continue
        val index = result.indexOfFirst { it.templateId == preset.id }
        val original = ClockProject.template(preset, now)
        if (index < 0) result += original else {
            val old = result[index]
            result[index] = original.copy(createdAtMs = old.createdAtMs, pinned = old.pinned)
        }
    }
    return result
}

internal fun List<ClockProject>.afterDeleting(ids: Set<String>, live: CustomClockConfig): Pair<List<ClockProject>, CustomClockConfig>? {
    if (live.enabled && live.presetId in ids) return null
    val remaining = filterNot { it.id in ids }
    if (live.presetId !in ids) return remaining to live
    // A disabled shortcut must not resurrect the deleted project.
    val other = remaining.firstNotNullOfOrNull { it.applied() }
    return remaining to (other?.copy(enabled = false) ?: CustomClockConfig(presetId = ""))
}
