package com.hyperlyric.status.customclock.project

import com.hyperlyric.status.customclock.model.ClockNode
import com.hyperlyric.status.customclock.model.ClockNodeType
import com.hyperlyric.status.customclock.model.CustomClockConfig
import com.hyperlyric.status.customclock.model.CustomClockPresets
import com.hyperlyric.status.customclock.model.SavedClockStyle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ClockProjectStoreTest {
    private val basic = ClockProject.starter(false)
    private val blank = ClockProject.starter(true)

    /** Model SharedPreferences replacing memory before reporting a failed disk write. */
    private class Preferences(initial: Map<String, String> = emptyMap()) : ClockProjectDisk {
        val memory = initial.toMutableMap()
        var durable = initial
        var fail = false
        var lastWriter: Thread? = null
        val writes = mutableListOf<Map<String, String?>>()

        override fun get(key: String) = memory[key]
        override fun commit(changes: Map<String, String?>): Boolean {
            lastWriter = Thread.currentThread()
            writes += changes
            val before = memory.toMap()
            for ((key, value) in changes) {
                if (value == null) memory.remove(key) else memory[key] = value
            }
            if (memory == before) return true // A no-op commit is not proof of durability.
            if (fail) return false
            durable = memory.toMap()
            return true
        }
        fun restart() = Preferences(durable)
    }

    private class Runtime(override var clock: CustomClockConfig = CustomClockConfig()) : ClockProjectRuntime {
        override var revision: String? = null
        override var migrated = false
        var fail = false
        var sent = true
        var beforeCommit: suspend () -> Unit = {}
        val failures = mutableListOf<String>()
        override fun failure(stage: String, error: Exception) { failures += stage }
        override suspend fun commit(clock: CustomClockConfig, revision: String, retireLegacy: Boolean): Boolean {
            beforeCommit()
            check(!fail)
            this.clock = clock.copy(savedStyles = if (retireLegacy) emptyList() else this.clock.savedStyles)
            this.revision = revision
            migrated = migrated || retireLegacy
            return sent
        }
    }

    @Test fun failedInitialCommitMustWriteANewRevisionAndWaitForColdVerification() = runBlocking {
        val style = SavedClockStyle(CustomClockPresets.DEFAULT_ID, "通勤", basic, 42L)
        val legacy = CustomClockConfig(true, style.id, blank, listOf(style))
        val runtime = Runtime(legacy)
        val disk = Preferences().apply { fail = true }
        val library = ClockProjectLibrary(disk, runtime)
        assertTrue(runCatching { library.open() }.isFailure)
        assertNotNull(disk["index"])
        assertTrue(disk.durable.isEmpty())
        val failedVersion = disk["clockRevision"]
        val selection = disk["firstSelection"]
        assertNotEquals(style.id, selection)
        assertEquals(legacy, runtime.clock)
        assertNull(runtime.revision)

        disk.fail = false
        val migrated = library.open().projects
        assertNotEquals(failedVersion, disk.durable["clockRevision"])
        assertEquals(disk.durable["clockRevision"], runtime.revision)
        assertEquals(selection, runtime.clock.presetId)
        assertEquals(migrated, library.open().projects)
        assertEquals(listOf(style), runtime.clock.savedStyles)
        assertFalse(runtime.migrated)

        val nextProcess = ClockProjectLibrary(disk.restart(), runtime)
        val restored = nextProcess.open(startup = true).projects
        assertEquals(migrated, restored)
        assertEquals(basic, restored.single { it.name == style.name }.graph)
        assertEquals(blank, restored.single { it.id == selection }.graph)
        assertEquals(selection, runtime.clock.presetId)
        assertTrue(runtime.migrated)
        assertTrue(runtime.clock.savedStyles.isEmpty())
    }

    @Test fun missingDocumentOrWrongSelectionCannotRetireOldStyles() = runBlocking {
        val style = SavedClockStyle("saved_42", "保留", basic, 42L)
        val legacy = CustomClockConfig(presetId = style.id, graph = basic, savedStyles = listOf(style))
        val runtime = Runtime(legacy)
        val disk = Preferences()
        ClockProjectLibrary(disk, runtime).open()
        val incomplete = Preferences(disk.durable - "doc:${legacy.presetId}")
        assertTrue(runCatching { ClockProjectLibrary(incomplete, runtime).open(startup = true) }.isFailure)
        runtime.clock = legacy.copy(presetId = "different")
        assertTrue(runCatching { ClockProjectLibrary(disk.restart(), runtime).open(startup = true) }.isFailure)
        assertFalse(runtime.migrated)
        assertEquals(legacy.savedStyles, runtime.clock.savedStyles)
    }

    @Test fun verifyUnselectedLegacyStylesButRespectAnExplicitDeletion() = runBlocking {
        val style = SavedClockStyle("saved_42", "私人", basic, 42L)
        val legacy = CustomClockConfig(savedStyles = listOf(style))
        val runtime = Runtime(legacy)
        val disk = Preferences()
        val library = ClockProjectLibrary(disk, runtime)
        val first = library.open().projects
        val other = first.first { it.templateId != null }
        val damaged = Preferences(disk.durable + ("doc:${style.id}" to other.toLocalJson()))
        assertTrue(runCatching { ClockProjectLibrary(damaged, runtime).open(startup = true) }.isFailure)
        assertEquals(legacy, runtime.clock)
        assertFalse(runtime.migrated)
        val remaining = library.write { list, _ -> ClockProjectChange(list.filterNot { it.id == style.id }) }
        val restored = ClockProjectLibrary(disk.restart(), runtime).open(startup = true)
        assertEquals(remaining.projects, restored.projects)
        assertTrue(runtime.migrated)
        assertTrue(runtime.clock.savedStyles.isEmpty())
    }

    @Test fun completedOldLibraryKeepsNewerSelectionDraftAndDeliberatelyRemovedTemplates() = runBlocking {
        val saved = ClockProject.create("既有项目", basic, 42L).withDraft(blank)
        val records = mapOf(
            "index" to org.json.JSONArray(listOf(saved.id)).toString(),
            "doc:${saved.id}" to saved.toLocalJson(),
            "firstSelection" to CustomClockPresets.DEFAULT_ID
        )
        val runtime = Runtime(checkNotNull(saved.applied())).apply { migrated = true }
        val disk = Preferences(records)
        val library = ClockProjectLibrary(disk, runtime)
        library.open(startup = true)
        assertEquals(listOf(saved), library.open().projects)
        assertTrue(disk.writes.isEmpty())
        assertNull(runtime.revision)
        assertEquals(saved.id, runtime.clock.presetId)
        val changed = saved.copy(pinned = true)
        library.write { _, current -> ClockProjectChange(listOf(changed), current.copy(enabled = false)) }
        assertNotNull(runtime.revision)
        assertEquals(listOf(changed), ClockProjectLibrary(disk.restart(), runtime).open().projects)
        assertFalse(runtime.clock.enabled)
    }

    @Test fun adoptAnInterruptedOldLibraryOnlyWhenSelectionMatches() = runBlocking {
        val runtime = Runtime(CustomClockConfig(graph = basic))
        val migration = migrateClockProjects(runtime.clock, 42L)
        val records = migration.projects.associate { "doc:${it.id}" to it.toLocalJson() } + mapOf(
            "index" to org.json.JSONArray(migration.projects.map { it.id }).toString(),
            "firstSelection" to migration.selectedId
        )
        val wrong = Preferences(records + ("firstSelection" to CustomClockPresets.DEFAULT_ID))
        assertTrue(runCatching { ClockProjectLibrary(wrong, runtime).open() }.isFailure)
        assertTrue(wrong.writes.isEmpty())
        val adopted = ClockProjectLibrary(Preferences(records), runtime).open().projects
        assertEquals(migration.projects, adopted)
        assertEquals(migration.selectedId, runtime.clock.presetId)
        assertFalse(runtime.migrated)
    }

    @Test fun aFailedSelectionCommitRetainsTheOldPayloadUntilBothVersionsSurviveRestart() = runBlocking {
        val style = SavedClockStyle("saved_42", "旧版", basic, 42L)
        val original = CustomClockConfig(true, style.id, blank, listOf(style))
        val runtime = Runtime(original).apply { fail = true }
        val disk = Preferences()
        assertTrue(runCatching { ClockProjectLibrary(disk, runtime).open() }.isFailure)
        val selection = disk.durable["firstSelection"]
        assertNotNull(selection)
        assertEquals(original, runtime.clock)
        runtime.fail = false
        val recovered = ClockProjectLibrary(disk.restart(), runtime)
        assertEquals(ClockDelivery.SENT, recovered.open(startup = true).delivery)
        assertEquals(selection, runtime.clock.presetId)
        assertEquals(listOf(style), runtime.clock.savedStyles)
        assertFalse(runtime.migrated)
        val verified = ClockProjectLibrary(disk.restart(), runtime)
        assertEquals(recovered.open().projects, verified.open(startup = true).projects)
        assertTrue(runtime.migrated)
        assertTrue(runtime.clock.savedStyles.isEmpty())
    }

    @Test fun homeSwitchChangeWinsWhileSavingAnActiveProject() = runBlocking {
        val runtime = Runtime(CustomClockConfig(enabled = true))
        val library = ClockProjectLibrary(Preferences(), runtime)
        val selected = library.open().projects.single { it.id == runtime.clock.presetId }
        library.write { list, live ->
            val saved = selected.saved(basic)
            runtime.clock = live.copy(enabled = false)
            ClockProjectChange(list.map { if (it.id == saved.id) saved else it }, saved.configAfterSave(live, false))
        }
        assertFalse(runtime.clock.enabled)
        assertEquals(basic, runtime.clock.graph)
    }

    @Test fun rejectedProjectWritesDoNotLeakIntoLaterDraftCommits() = runBlocking {
        val runtime = Runtime()
        val disk = Preferences()
        val library = ClockProjectLibrary(disk, runtime)
        val initial = library.open().projects
        val selected = runtime.clock.presetId
        val version = runtime.revision
        val other = initial.first { it.id != selected }
        disk.fail = true
        val deleted = runCatching {
            library.write { list, clock ->
                val (remaining, replacement) = list.afterDeleting(setOf(selected), clock)!!
                ClockProjectChange(remaining, replacement)
            }
        }
        assertTrue(deleted.isFailure)
        assertNull(disk["doc:$selected"])
        assertNotNull(disk.durable["doc:$selected"])
        assertEquals(initial, library.open().projects)
        disk.fail = false
        library.write(draft = true) { list, _ ->
            ClockProjectChange(list.map { if (it.id == other.id) it.withDraft(blank) else it })
        }
        assertEquals(version, disk.durable["clockRevision"])
        val restored = ClockProjectLibrary(disk.restart(), runtime).open().projects
        assertEquals(initial.map { it.id }, restored.map { it.id })
        assertEquals(selected, runtime.clock.presetId)
        assertEquals(blank, restored.single { it.id == other.id }.draft)
    }

    @Test fun interruptedSaveApplyAndDeleteResumeOnlyTheJournaledSnapshot() = runBlocking {
        val runtime = Runtime()
        val disk = Preferences()
        val library = ClockProjectLibrary(disk, runtime)
        val initial = library.open().projects
        val selected = initial.single { it.id == runtime.clock.presetId }
        val other = initial.first { it.id != selected.id }
        val saved = selected.saved(basic)
        val changes = listOf(
            ClockProjectChange(initial.map { if (it.id == selected.id) saved else it },
                saved.configAfterSave(runtime.clock, apply = false)),
            ClockProjectChange(initial, other.applied()!!),
            initial.afterDeleting(setOf(selected.id), runtime.clock)!!.let { ClockProjectChange(it.first, it.second) }
        )
        for (change in changes) {
            val state = Runtime(runtime.clock).apply { revision = runtime.revision; migrated = true }
            val prefs = disk.restart()
            val store = ClockProjectLibrary(prefs, state)
            store.open()
            prefs.fail = true
            assertTrue(runCatching { store.write { _, _ -> change } }.isFailure)
            assertEquals(runtime.clock, state.clock)
            assertEquals(initial, ClockProjectLibrary(prefs.restart(), state).open().projects)
            prefs.fail = false
            state.fail = true
            assertEquals(ClockDelivery.CONFIG_PENDING, store.write { _, _ -> change }.delivery)
            assertEquals(listOf("运行时钟配置保存失败"), state.failures)
            assertEquals(runtime.revision, state.revision)
            assertNotEquals(state.revision, prefs.durable["clockRevision"])
            state.fail = false
            val restarted = ClockProjectLibrary(prefs.restart(), state)
            assertEquals(ClockDelivery.SENT, restarted.open(startup = true).delivery)
            assertEquals(change.projects, restarted.open().projects)
            assertEquals(change.clock, state.clock)
            assertEquals(prefs.durable["clockRevision"], state.revision)
        }
    }

    @Test fun aFailedBroadcastIsDistinctFromFailedPersistence() = runBlocking {
        val runtime = Runtime()
        val disk = Preferences()
        val library = ClockProjectLibrary(disk, runtime)
        val selection = library.open().projects.last().applied()!!
        runtime.sent = false
        val result = library.write { list, _ -> ClockProjectChange(list, selection) }
        assertEquals(ClockDelivery.SEND_FAILED, result.delivery)
        assertEquals(selection, runtime.clock)
        assertEquals(runtime.revision, disk.durable["clockRevision"])
        assertEquals(ClockDelivery.LOCAL, library.open().delivery)
    }

    @Test fun pendingDraftsCoalesceWithoutCrossingASaveBarrier() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            withTimeout(10_000L) {
                val runtime = Runtime()
                val prefs = Preferences()
                val store = ClockProjectStore(prefs, runtime, scope)
                val selected = store.open().projects.single { it.id == runtime.clock.presetId }
                val started = CompletableDeferred<Unit>()
                val release = CompletableDeferred<Unit>()
                runtime.beforeCommit = { started.complete(Unit); release.await() }
                val publish = store.write { list, _ -> ClockProjectChange(list, selected.applied()!!) }
                started.await()
                val draft = store.draft(selected.id, blank)
                assertSame(draft, store.draft(selected.id, basic))
                val save = store.write { list, clock ->
                    val edited = list.single { it.id == selected.id }
                    val saved = edited.saved(checkNotNull(edited.draft))
                    ClockProjectChange(list.map { if (it.id == saved.id) saved else it },
                        saved.configAfterSave(clock, false))
                }
                val latest = store.draft(selected.id, blank)
                assertNotSame(draft, latest)
                assertFalse(save.isCompleted)
                release.complete(Unit)
                assertEquals(ClockDelivery.SENT, publish.await().delivery)
                assertEquals(basic, draft.await().projects.single { it.id == selected.id }.draft)
                assertNull(save.await().projects.single { it.id == selected.id }.draft)
                val restored = latest.await().projects.single { it.id == selected.id }
                assertEquals(blank, restored.draft)
                assertEquals(basic, restored.graph)
                assertEquals(basic, runtime.clock.graph)
                assertEquals(setOf("generation", "doc:${selected.id}"), prefs.writes.last().keys)
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun largeImportCopiesAndEncodesOnTheWorker() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val prefs = Preferences()
            val store = ClockProjectStore(prefs, Runtime(), scope)
            val initial = store.open().projects
            val graph = basic.copy(nodes = basic.nodes + List(100) {
                ClockNode("text$it", ClockNodeType.TEXT, text = "字".repeat(250))
            })
            val item = ClockProject.create("导入", graph)
            val bytes = ClockProjectTransfer.encode(listOf(item)).encodeToByteArray().size
            val count = ClockProjectTransfer.MAX_BYTES / bytes
            val items = List(count) { item.copy(id = "copy$it") }
            val text = ClockProjectTransfer.encode(items)
            assertTrue(text.encodeToByteArray().size > ClockProjectTransfer.MAX_BYTES * 9 / 10)
            val imported = ClockProjectTransfer.decode(text)
            val caller = Thread.currentThread()
            var worker: Thread? = null
            val result = store.write { list, _ ->
                worker = Thread.currentThread()
                ClockProjectChange(list.addCopies(imported, importing = true))
            }.await()
            assertNotSame(caller, worker)
            assertSame(worker, prefs.lastWriter)
            assertEquals(count + initial.size, result.projects.size)
            assertEquals(count, prefs.writes.last().keys.count { it.startsWith("doc:") })
        } finally {
            scope.cancel()
        }
    }
}
