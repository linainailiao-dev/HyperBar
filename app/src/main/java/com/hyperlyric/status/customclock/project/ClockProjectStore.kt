package com.hyperlyric.status.customclock.project

import android.content.Context
import com.hyperlyric.status.common.config.ConfigRepository
import com.hyperlyric.status.common.ipc.IpcDiagnostics
import com.hyperlyric.status.customclock.model.CustomClockConfig
import com.hyperlyric.status.customclock.model.CustomClockGraph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import org.json.JSONObject

internal interface ClockProjectDisk {
    operator fun get(key: String): String?
    fun commit(changes: Map<String, String?>): Boolean
}

private class ProjectPreferences(context: Context) : ClockProjectDisk {
    private val prefs = context.getSharedPreferences("clock_projects", Context.MODE_PRIVATE)
    override fun get(key: String) = prefs.getString(key, null)
    override fun commit(changes: Map<String, String?>): Boolean {
        val edit = prefs.edit()
        for ((key, value) in changes) {
            if (value == null) edit.remove(key) else edit.putString(key, value)
        }
        return edit.commit()
    }
}

internal interface ClockProjectRuntime {
    val clock: CustomClockConfig
    val revision: String?
    val migrated: Boolean
    suspend fun commit(clock: CustomClockConfig, revision: String, retireLegacy: Boolean): Boolean
    fun failure(stage: String, error: Exception)
}

internal data class ClockProjectChange(val projects: List<ClockProject>, val clock: CustomClockConfig? = null)
internal enum class ClockDelivery { LOCAL, SENT, SEND_FAILED, CONFIG_PENDING }
internal data class ClockProjectResult(val projects: List<ClockProject>, val delivery: ClockDelivery)

/** One FIFO per application repository. Closing the editor only cancels the observer of a write. */
internal class ClockProjectStore(
    disk: ClockProjectDisk,
    runtime: ClockProjectRuntime,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    constructor(context: Context, repository: ConfigRepository) : this(
        ProjectPreferences(context),
        object : ClockProjectRuntime {
            override val clock get() = repository.getConfig().customClock
            override val revision get() = repository.clockProjectRevision
            override val migrated get() = repository.clockProjectsMigrated
            override suspend fun commit(clock: CustomClockConfig, revision: String, retireLegacy: Boolean) =
                repository.commitProjectClock(clock, revision, retireLegacy)
            override fun failure(stage: String, error: Exception) { IpcDiagnostics.record(stage, error) }
        }
    )

    private class Request(val stage: String, val draftId: String?, var run: suspend () -> ClockProjectResult) {
        val result = CompletableDeferred<ClockProjectResult>()
    }

    private val library = ClockProjectLibrary(disk, runtime)
    private val queue = Channel<Request>(Channel.UNLIMITED)
    private var lastDraft: Request? = null

    init {
        scope.launch {
            for (request in queue) {
                val action = synchronized(this@ClockProjectStore) {
                    if (lastDraft === request) lastDraft = null
                    request.run
                }
                try {
                    request.result.complete(action())
                } catch (e: Exception) {
                    if (e !is CancellationException) runtime.failure(request.stage, e)
                    request.result.completeExceptionally(e)
                }
            }
        }
    }

    // Only consecutive drafts for the same project can share a pending request.
    @Synchronized
    private fun submit(
        stage: String, id: String? = null, action: suspend () -> ClockProjectResult
    ): Deferred<ClockProjectResult> {
        val pending = lastDraft
        if (id != null && pending != null && pending.draftId == id) {
            pending.run = action
            return pending.result
        }
        val request = Request(stage, id, action)
        lastDraft = request.takeIf { id != null }
        check(queue.trySend(request).isSuccess)
        return request.result
    }

    fun reconcileOnStartup() = submit("启动时钟对账失败") { library.open(startup = true) }
    suspend fun open() = submit("时钟项目打开失败") { library.open() }.await()

    fun write(change: (List<ClockProject>, CustomClockConfig) -> ClockProjectChange) =
        submit("时钟项目写入失败") { library.write(change = change) }

    fun draft(id: String, value: CustomClockGraph) = submit("时钟草稿写入失败", id) {
        library.write(draft = true) { projects, _ ->
            ClockProjectChange(projects.map { if (it.id == id) it.withDraft(value) else it })
        }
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
