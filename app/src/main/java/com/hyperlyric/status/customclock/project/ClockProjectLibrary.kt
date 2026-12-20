package com.hyperlyric.status.customclock.project

import com.hyperlyric.status.customclock.model.CustomClockConfig
import java.util.UUID
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

/** Accessed only by the store worker. The project transaction is the source of truth when a
 * process dies between the library and runtime commits. Drafts never advance the live version. */
internal class ClockProjectLibrary(private val disk: ClockProjectDisk, private val runtime: ClockProjectRuntime) {
    private var projects: List<ClockProject>? = null
    private var firstImport: ClockMigration? = null
    private var coldRevision: String? = null

    // commit(false) may already have replaced the SharedPreferences in-memory map. Keep the
    // original values for both reads and the next write, including keys that failed to delete.
    private var unconfirmed = emptyMap<String, String?>()

    private fun read(key: String) = if (key in unconfirmed) unconfirmed[key] else disk[key]

    private fun persist(changes: Map<String, String?>) {
        val writes = unconfirmed + changes + ("generation" to UUID.randomUUID().toString())
        unconfirmed = writes.keys.associateWith(::read)
        check(disk.commit(writes)) { "无法写入时钟项目" }
        unconfirmed = emptyMap()
    }

    suspend fun open(startup: Boolean = false): ClockProjectResult {
        val index = read("index")
        val revision = read("clockRevision")
        // Do not create templates or decode the entire library on an ordinary application launch.
        if (startup && (index == null || (runtime.migrated && revision == runtime.revision))) {
            return ClockProjectResult(emptyList(), ClockDelivery.LOCAL)
        }
        if (projects == null) {
            val existing = index?.let { readProjects(it) }
            when {
                existing == null -> {
                    check(!runtime.migrated && runtime.revision == null && revision == null)
                    // Retain the generated IDs after a failed first commit, but commit a fresh
                    // revision on every retry even if the in-memory index already looks complete.
                    val migration = firstImport ?: migrateClockProjects(runtime.clock, System.currentTimeMillis())
                        .also { firstImport = it }
                    initialize(migration, emptyList())
                    firstImport = null
                }
                revision == null && !runtime.migrated -> {
                    // Older releases could stop after writing the project library. Adopt it only
                    // after verifying the selected graph and every legacy style, preserving IDs.
                    check(runtime.revision == null)
                    initialize(ClockMigration(existing, read("firstSelection") ?: runtime.clock.presetId), existing)
                }
                else -> {
                    check(revision != null || runtime.revision == null)
                    coldRevision = revision?.takeIf { it == runtime.revision }
                    projects = existing
                }
            }
        }
        return ClockProjectResult(checkNotNull(projects), reconcile())
    }

    private fun readProjects(index: String): List<ClockProject> {
        val ids = JSONArray(index)
        val seen = HashSet<String>()
        return List(ids.length()) { i ->
            val id = ids.getString(i)
            check(seen.add(id))
            readClockProject(id, checkNotNull(read("doc:$id")))
        }
    }

    private fun initialize(migration: ClockMigration, existing: List<ClockProject>) {
        val current = runtime.clock
        check(migration.projects.single { it.id == migration.selectedId }.graph == current.graph)
        val styles = migration.projects.filter { it.templateId == null }.toMutableList()
        val sources = JSONArray()
        for (style in current.savedStyles) {
            val match = styles.indexOfFirst { it.name == style.name && it.graph == style.graph }
            check(match >= 0)
            sources.put(styles.removeAt(match).id)
        }
        val edits = diff(existing, migration.projects)
        edits["firstSelection"] = migration.selectedId
        edits["migrationSources"] = sources.toString()
        journal(edits, current, current.copy(presetId = migration.selectedId))
        persist(edits)
        projects = migration.projects
    }

    // A remapped legacy ID may collide with a template. Keep the actual destination IDs until
    // cold verification. Only explicit edits or deletion supersede the old document.
    private fun verifySources(current: CustomClockConfig, list: List<ClockProject>, edits: MutableMap<String, String?>? = null) {
        val ids = JSONArray(checkNotNull(read("migrationSources")))
        check(ids.length() == current.savedStyles.size)
        var superseded = false
        for ((i, style) in current.savedStyles.withIndex()) {
            val id = ids.getString(i)
            if (id.isEmpty() || (edits != null && "doc:$id" !in edits)) continue
            val project = list.singleOrNull { it.id == id }
            if (project != null && project.name == style.name && project.graph == style.graph) continue
            // A missing or changed source is valid only inside an explicit project write.
            check(edits != null)
            ids.put(i, "")
            superseded = true
        }
        if (superseded) checkNotNull(edits)["migrationSources"] = ids.toString()
    }

    suspend fun write(
        draft: Boolean = false,
        change: (List<ClockProject>, CustomClockConfig) -> ClockProjectChange
    ): ClockProjectResult {
        val before = checkNotNull(projects)
        // Preserve drafts even if the last runtime write still needs recovery. A subsequent
        // explicit edit must first see the real selected clock, especially before a deletion.
        if (!draft) reconcile()
        val current = runtime.clock
        val (after, clock) = change(before, current)
        val edits = diff(before, after)
        if (clock != null) {
            checkSelection(after, clock)
            journal(edits, current, clock)
        }
        if (edits.isEmpty()) return ClockProjectResult(before, ClockDelivery.LOCAL)
        if (!runtime.migrated && !draft && current.savedStyles.isNotEmpty()) verifySources(current, after, edits)
        persist(edits)
        projects = after
        val delivery = if (clock == null) ClockDelivery.LOCAL else try {
            reconcile()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The project transaction is already durable. Never report a rollback or lose the
            // new list in the editor. Opening the page or restarting will retry this revision.
            runtime.failure("运行时钟配置保存失败", e)
            ClockDelivery.CONFIG_PENDING
        }
        return ClockProjectResult(after, delivery)
    }

    private fun diff(before: List<ClockProject>, after: List<ClockProject>): MutableMap<String, String?> {
        val edits = mutableMapOf<String, String?>()
        if (before == after) return edits
        val old = before.associateBy { it.id }
        val ids = after.map { it.id }
        if (ids != old.keys.toList()) {
            val keep = ids.toSet()
            check(keep.size == ids.size)
            (old.keys - keep).forEach { edits["doc:$it"] = null }
            edits["index"] = JSONArray(ids).toString()
        }
        after.forEach { if (it != old[it.id]) edits["doc:${it.id}"] = it.toLocalJson() }
        return edits
    }

    private fun journal(edits: MutableMap<String, String?>, before: CustomClockConfig, after: CustomClockConfig) {
        edits["clockRevision"] = UUID.randomUUID().toString()
        edits["clockSnapshot"] = after.copy(savedStyles = emptyList()).toJsonObject()
            .put("previousEnabled", before.enabled).toString()
    }

    private fun checkSelection(list: List<ClockProject>, clock: CustomClockConfig) {
        check(if (clock.presetId.isEmpty()) !clock.enabled else list.any { it.id == clock.presetId })
    }

    private suspend fun reconcile(): ClockDelivery {
        val revision = read("clockRevision") ?: return ClockDelivery.LOCAL
        val matches = revision == runtime.revision
        val retire = !runtime.migrated && matches && revision == coldRevision
        if (matches && !retire) return ClockDelivery.LOCAL
        val data = JSONObject(checkNotNull(read("clockSnapshot")))
        check(data.has("enabled") && data.has("presetId") && data.getJSONObject("graph").getJSONArray("nodes").length() > 0)
        val saved = CustomClockConfig.fromJsonObject(data)
        val current = runtime.clock
        val list = checkNotNull(projects)
        checkSelection(list, saved)
        // A reset of a template or saving a disconnected graph intentionally leaves the last
        // applied graph intact. Compare with the journal, never publish a draft on recovery.
        if (retire) {
            check(current.presetId == saved.presetId && current.graph == saved.graph)
            verifySources(current, list)
        }
        val clock = when {
            matches -> current
            current.enabled == data.getBoolean("previousEnabled") -> saved
            // The home switch or settings reset changed while the library was being written.
            else -> saved.copy(enabled = current.enabled && saved.presetId.isNotEmpty() &&
                (current.presetId == saved.presetId || !runtime.migrated && runtime.revision == null))
        }
        return if (runtime.commit(clock, revision, retire)) ClockDelivery.SENT else ClockDelivery.SEND_FAILED
    }
}
