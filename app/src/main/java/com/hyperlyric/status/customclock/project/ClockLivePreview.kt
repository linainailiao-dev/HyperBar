package com.hyperlyric.status.customclock.project

import com.hyperlyric.status.customclock.model.ClockNode
import com.hyperlyric.status.customclock.model.CompiledClockConfig
import com.hyperlyric.status.customclock.model.CustomClockCompiler
import com.hyperlyric.status.customclock.model.CustomClockConfig
import com.hyperlyric.status.customclock.model.CustomClockGraph
import com.hyperlyric.status.customclock.model.moveComponent

/** Only explicit Apply may switch the selected project or turn the clock on. */
internal fun CustomClockConfig.isLiveProject(id: String) = enabled && presetId == id

internal fun ClockProject.configAfterSave(current: CustomClockConfig, apply: Boolean): CustomClockConfig {
    if (!apply && current.presetId != id) return current
    val snapshot = applied() ?: return current
    return snapshot.copy(enabled = apply || current.enabled)
}

/** A pending drag overlays only the source offsets, not the wiring canvas coordinates. */
internal fun CustomClockGraph.previewDrag(moving: ClockNode?): CustomClockGraph {
    if (moving == null) return this
    return moveComponent(moving.id, moving.oxDp, moving.oyDp)
}

/** Compare both real charging states. Moving a wiring card or adding an unconnected node
 * should not rebind SystemUI. The simulated charge switch is deliberately not an input. */
private fun CustomClockGraph.output() = CustomClockCompiler.compile(this).let { normal ->
    normal to if (normal.usesCharging) CustomClockCompiler.compile(this, charging = true) else normal
}

/** One foreground editing session. No frame is persisted. Always restore the latest commit,
 * including a Save made while this session was running, never a snapshot from entry. */
internal class ClockLivePreview(
    private val projectId: String,
    private val current: () -> CustomClockConfig,
    private val send: (CustomClockConfig) -> Unit
) {
    // A save broadcasts independently of the sampled drag stream. Retire that stream’s old
    // comparison frame even when an immediate undo returns to the same visual output.
    private class Frame(val saved: CustomClockGraph, val graph: CustomClockGraph,
                        val output: Pair<CompiledClockConfig, CompiledClockConfig>)
    private var lastFrame: Frame? = null

    fun update(graph: CustomClockGraph, moving: ClockNode?) {
        val base = current()
        if (!base.isLiveProject(projectId)) {
            lastFrame = null
            return
        }
        val last = lastFrame?.takeIf { it.saved == base.graph }
        lastFrame = last
        val next = graph.previewDrag(moving)
        if ((last?.graph ?: base.graph) == next) return
        val output = next.output()
        if (!output.first.hasDisplayContent) {
            restore()
            return
        }
        if ((last?.output ?: base.graph.output()) == output) return
        send(base.copy(graph = next))
        lastFrame = if (next == base.graph) null else Frame(base.graph, next, output)
    }

    fun restore() {
        val last = lastFrame ?: return
        lastFrame = null
        val base = current()
        if (base.isLiveProject(projectId) && base.graph == last.saved) send(base)
    }
}
