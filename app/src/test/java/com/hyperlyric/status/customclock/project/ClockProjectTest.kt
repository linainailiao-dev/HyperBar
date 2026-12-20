package com.hyperlyric.status.customclock.project

import com.hyperlyric.status.common.config.AppConfig
import com.hyperlyric.status.customclock.model.ClockNodeType
import com.hyperlyric.status.customclock.model.CustomClockConfig
import com.hyperlyric.status.customclock.model.CustomClockPresets
import com.hyperlyric.status.customclock.model.SavedClockStyle
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ClockProjectTest {
    private val defaults = migrateClockProjects(CustomClockConfig(), 100)
    private val basic = ClockProject.starter(false)
    private val empty = ClockProject.starter(true)

    @Test fun firstLaunchGetsExactlyTheSixOriginals() {
        assertEquals(6, defaults.projects.size)
        assertEquals(CustomClockPresets.DEFAULT_ID, defaults.selectedId)
        assertEquals(CustomClockPresets.all.map { it.id }, defaults.projects.map { it.templateId })
        defaults.projects.forEach { assertTrue(it.applied()!!.enabled) }
    }

    @Test fun oldActiveStyleAndItsDifferentLiveVersionBothSurvive() {
        val style = SavedClockStyle("saved_42", "通勤", basic, 42)
        val old = CustomClockConfig(true, style.id, empty, listOf(style))
        val (projects, selected) = migrateClockProjects(old, 100)
        assertEquals(8, projects.size)
        assertNotEquals(style.id, selected)
        assertEquals(empty, projects.single { it.id == selected }.graph)
        val migrated = projects.single { it.id == style.id }
        assertEquals(basic, migrated.graph)
        assertEquals(42L, migrated.updatedAtMs)
        assertEquals("通勤", migrated.name)
    }

    @Test fun anUnchangedSavedStyleDoesNotGetDuplicated() {
        val saved = SavedClockStyle("saved_400", "样式", basic, 400L)
        val cfg = CustomClockConfig(presetId = saved.id, graph = basic, savedStyles = listOf(saved))
        val result = migrateClockProjects(cfg, 500)
        assertEquals(7, result.projects.size)
        assertEquals(cfg.presetId, result.selectedId)
    }

    @Test fun changedBuiltInSurvivesWithoutClobberingTheOriginal() {
        val result = migrateClockProjects(CustomClockConfig(graph = basic), 100)
        assertEquals(7, result.projects.size)
        assertEquals(basic, result.projects.single { it.id == result.selectedId }.graph)
        assertEquals(defaults.projects, result.projects.filter { it.templateId != null })
    }

    @Test fun legacyBackupCanBeReadButNeverSentToSystemUi() {
        val saved = SavedClockStyle("saved_42", "本地作品", basic, 42L)
        val app = AppConfig(customClock = CustomClockConfig(presetId = saved.id, graph = basic, savedStyles = listOf(saved)))
        assertEquals(app.customClock, AppConfig.fromJson(app.toJson()).customClock)
        val wire = app.toSystemUiJson()
        assertFalse(JSONObject(wire).getJSONObject("customClock").has("savedStyles"))
        assertFalse(wire.contains("本地作品"))
        assertEquals(app.customClock.copy(savedStyles = emptyList()), AppConfig.fromJson(wire).customClock)
    }

    @Test fun blankCannotBePublishedButCanBeSavedEditedAndRestored() {
        assertEquals(ClockNodeType.OUTPUT, empty.nodes.single().type)
        val p = ClockProject.create("练习", empty, 5)
        assertNull(p.applied())
        val resumed = p.withDraft(basic)
        assertEquals(resumed, readClockProject(p.id, resumed.toLocalJson()))
        assertNull(resumed.applied())
        val saved = resumed.saved(basic, 6)
        assertNull(saved.draft)
        assertEquals(basic, saved.applied()!!.graph)
    }

    @Test fun draftsAndEditsDoNotChangeThePublishedSnapshot() {
        val original = defaults.projects.first()
        val published = original.applied()!!
        val working = original.withDraft(basic)
        assertEquals(published, working.applied())
        assertNull(working.withDraft(original.graph).draft)
        val saved = working.saved(basic, 200)
        assertEquals(original.graph, published.graph)
        assertNotEquals(published.graph, saved.applied()!!.graph)
        assertTrue(published.savedStyles.isEmpty())
    }

    @Test fun everyPresetRoundTripsWithAnIndependentDraftAndPin() {
        for (item in defaults.projects) {
            val project = item.copy(pinned = true, draft = basic)
            assertEquals(project, readClockProject(project.id, project.toLocalJson()))
        }
    }

    @Test fun copiesAreNotLimitedToTwentyFourAndCannotOverwriteLocalIds() {
        val original = defaults.projects.first().copy(pinned = true, draft = empty)
        val imported = listOf(original).addCopies(List(80) { original }, importing = true)
        assertEquals(81, imported.map { it.id }.distinct().size)
        assertEquals(81, imported.map { it.name }.distinct().size)
        assertTrue(imported.drop(1).all { it.templateId == null && it.draft == empty && it.pinned })
        val copy = imported.addCopies(listOf(original)).last()
        assertFalse(copy.pinned)
        assertNull(copy.templateId)
        assertEquals(original.graph, copy.graph)
        assertEquals(original, imported.first())
    }

    @Test fun bulkDeleteIsAtomicAndDisablingPreventsResurrection() {
        val list = defaults.projects
        val live = list.first().applied()!!
        val ids = list.take(2).map { it.id }.toSet()
        assertNull(list.afterDeleting(ids, live))
        val (rest, next) = list.afterDeleting(ids, live.copy(enabled = false))!!
        assertEquals(4, rest.size)
        assertFalse(next.enabled)
        assertTrue(next.presetId !in ids)
        val (none, disabled) = rest.afterDeleting(rest.map { it.id }.toSet(), next)!!
        assertTrue(none.isEmpty())
        assertTrue(disabled.presetId.isEmpty())
    }

    @Test fun restoreOnlyChangesTemplatesAndRecoversDeletedOnes() {
        val mine = ClockProject.create("我的", basic)
        val modified = defaults.projects.first().copy(graph = basic, draft = empty)
        val restored = listOf(mine, modified).restoreTemplates(null, 100)
        assertEquals(defaults.projects, restored.drop(1))
        assertEquals(mine, restored.first())
        assertEquals(restored, restored.restoreTemplates(null, 100))
    }

    @Test fun oneSliderGestureIsOneUndoAndNewEditDropsRedoBranch() {
        val h = ClockEditHistory(empty)
        assertSame(h, h.edit(empty))
        val changed = h.edit(basic, 8).edit(defaults.projects[0].graph, 8)
        assertEquals(empty, changed.undo().graph)
        assertEquals(changed.graph, changed.undo().redo().graph)
        val fork = changed.undo().edit(basic, 9)
        assertFalse(fork.canRedo)
        assertTrue(fork.canUndo)
    }

    @Test fun undoKeepsOnlyTheLatestSixtyFourEdits() {
        var state = ClockEditHistory(empty)
        repeat(100) { state = state.edit(if (it % 2 == 0) basic else empty) }
        repeat(64) { assertTrue(state.canUndo); state = state.undo() }
        assertFalse(state.canUndo)
    }
}
