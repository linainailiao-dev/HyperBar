package com.hyperlyric.status.customclock.project

import com.hyperlyric.status.customclock.model.ClockNode
import com.hyperlyric.status.customclock.model.ClockNodeType
import com.hyperlyric.status.customclock.model.CustomClockCompiler
import com.hyperlyric.status.customclock.model.CustomClockConfig
import com.hyperlyric.status.customclock.model.CustomClockGraph
import org.junit.Assert.*
import org.junit.Test

class ClockLivePreviewTest {
    private val graph = ClockProject.starter(blank = false)
    private val time = graph.nodeById("time")!!
    private val project = ClockProject("one", "时钟", graph, 1L, 1L)
    private var current = project.applied()!!
    private val frames = mutableListOf<CustomClockConfig>()
    private val preview = ClockLivePreview(project.id, { current }) { frames += it }
    private fun change(node: ClockNode) = graph.copy(nodes = graph.nodes.map { if (it.id == node.id) node else it })

    @Test fun pointerUpdatesBeforeReleaseWithoutChangingStoredProjectOrWiring() {
        val moved = time.copy(x = 999f, y = -50f, format = "ss", oxDp = 5f, oyDp = -4.5f)
        preview.update(graph, null)
        preview.update(graph, moved)
        assertEquals(1, frames.size)
        assertEquals(time.positioned(5f, -4.5f), frames.single().graph.nodeById("time"))
        assertEquals(project.applied(), current)
        preview.update(graph, moved.copy(oxDp = 7f))
        preview.update(graph, null) // gesture cancelled
        assertEquals(listOf(5f, 7f, 0f), frames.map { it.graph.nodeById("time")!!.oxDp })
        assertEquals(current, frames.last())
        preview.restore()
        assertEquals(3, frames.size)
    }

    @Test fun releaseUndoRedoAndExitUseOneHistoryEntryAndLatestSave() {
        val moved = time.positioned(12f, -3f)
        val updated = change(moved)
        preview.update(graph, moved)
        var history = ClockEditHistory(graph).edit(updated)
        preview.update(history.graph, null)
        assertEquals(1, frames.size)
        history = history.undo()
        preview.update(history.graph, null)
        assertEquals(current, frames.last())
        history = history.redo()
        preview.update(history.graph, null)
        current = project.saved(history.graph).configAfterSave(current, apply = false)
        assertEquals(updated, current.graph)
        preview.update(change(time.copy(sizeDp = 17f)), null)
        preview.restore()
        assertEquals(current, frames.last())
        assertEquals(5, frames.size)
    }

    @Test fun undoImmediatelyAfterSavingBeforeNextSampleResendsThePreviousFrame() {
        val prior = change(time.positioned(2f, 0f))
        preview.update(prior, null)
        // A different graph was saved between two sampled frames. The commit was broadcast directly.
        current = project.saved(change(time.positioned(5f, 0f))).configAfterSave(current, apply = false)
        preview.update(prior, null)
        assertEquals(2, frames.size)
        assertEquals(prior, frames.last().graph)
        preview.restore()
        assertEquals(current, frames.last())
    }

    @Test fun noVisibleChangeDoesNotTriggerAnUpdate() {
        preview.update(change(time.copy(x = -20f, y = 150f)), null)
        preview.update(graph.copy(nodes = graph.nodes + ClockNode("extra", ClockNodeType.DATE)), null)
        preview.restore()
        assertTrue(frames.isEmpty())
    }

    @Test fun disconnectedOutputRestoresButDoesNotOverwriteTheLastWorkingClock() {
        preview.update(change(time.copy(weight = 400)), null)
        val blank = ClockProject.starter(blank = true)
        preview.update(blank, null)
        assertEquals(2, frames.size)
        assertEquals(current, frames.last())
        assertSame(current, project.saved(blank).configAfterSave(current, apply = false))
        preview.update(change(time.copy(format = "HH:mm:ss")), null)
        assertEquals("HH:mm:ss", frames.last().graph.nodeById("time")!!.format)
    }

    @Test fun previewAndSaveCannotActivateAnUnrelatedOrDisabledClock() {
        val copy = project.copy(id = "two", graph = change(time.copy(sizeDp = 17f)))
        val other = ClockLivePreview(copy.id, { current }) { frames += it }
        other.update(copy.graph, time.positioned(2f, 4f))
        assertSame(current, copy.configAfterSave(current, apply = false))
        assertEquals(copy.applied(), copy.configAfterSave(current, apply = true))
        current = current.copy(enabled = false)
        preview.update(graph, time.positioned(4f, 4f))
        assertFalse(project.saved(copy.graph).configAfterSave(current, apply = false).enabled)
        assertTrue(frames.isEmpty())
    }

    @Test fun lateEventsDoNotUndoAnExplicitSwitch() {
        preview.update(graph, time.positioned(4f, 4f))
        current = current.copy(presetId = "other")
        preview.restore()
        preview.update(graph, time.positioned(8f, 4f))
        assertEquals(1, frames.size)
    }

    @Test fun realChargingBranchChangesEvenWithIdenticalNormalOutput() {
        val source = graph.nodeById("system")!!.copy(type = ClockNodeType.CHARGE_COLOR)
        current = current.copy(graph = change(source))
        val edited = change(source.copy(chargeHex = "#AA44FF"))
        assertEquals(CustomClockCompiler.compile(current.graph), CustomClockCompiler.compile(edited))
        preview.update(edited, null)
        assertEquals(edited, frames.single().graph)
    }

    @Test fun savedOffsetSurvivesReopeningExportAndSystemUiSerialization() {
        val original = ClockProjectTransfer.encode(listOf(project))
        assertFalse(original.contains("restXDp"))
        assertEquals(project, ClockProjectTransfer.decode(original).single())
        val moved = time.positioned(5.5f, 2f).positioned(9.25f, 2f)
        val saved = project.saved(change(moved))
        val reloaded = ClockProjectTransfer.decode(ClockProjectTransfer.encode(listOf(saved))).single()
        val parsed = CustomClockConfig.fromJsonObject(reloaded.applied()!!.toJsonObject())
        assertEquals(saved.graph, parsed.graph)
        val layer = CustomClockCompiler.compile(parsed.graph).layers.single()
        assertEquals(0f, layer.restXDp!!, 0f)
        assertEquals(9.25f, layer.oxDp, 0f)
        assertEquals(time, parsed.graph.nodeById("time")!!.positioned(0f, 0f))
    }
}
