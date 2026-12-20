package com.hyperlyric.status.common.ipc

import com.hyperlyric.status.common.config.AppConfig
import com.hyperlyric.status.customclock.model.CustomClockConfig

/** A frame names a full snapshot. Coordinates are absolute, never relative to a previous frame. */
internal data class ClockPositionFrame(
    val base: Long, val sequence: Long, val nodeId: String, val x: Float, val y: Float,
    // An imported graph can carry absolute offsets without a drag anchor. Keep that
    // distinction even after a missed frame or an undo that clears the anchor.
    val restX: Float?
) {
    companion object {
        fun between(base: Long, sequence: Long, from: CustomClockConfig, to: CustomClockConfig): ClockPositionFrame? {
            if (!from.enabled || !to.enabled || from.presetId != to.presetId ||
                from.graph.edges != to.graph.edges || from.graph.nodes.size != to.graph.nodes.size) return null
            var result: ClockPositionFrame? = null
            for (i in from.graph.nodes.indices) {
                val original = from.graph.nodes[i]
                val moved = to.graph.nodes[i]
                if (original == moved) continue
                if (result != null || !original.type.isPositionSource ||
                    original.copy(oxDp = moved.oxDp, oyDp = moved.oyDp, restXDp = moved.restXDp) != moved) return null
                result = ClockPositionFrame(base, sequence, moved.id, moved.oxDp, moved.oyDp, moved.restXDp)
            }
            return result
        }
    }
}

/** Retain a baseline only during preview. A save, restore or new project ends its lifetime. */
internal class ClockPreviewReceiver {
    private var snapshot: AppConfig? = null
    private var base = 0L
    private var sequence = 0L

    fun begin(config: AppConfig?, version: Long = 0L) {
        snapshot = config?.takeIf { version > 0 && it.customClock.enabled }
        base = version
        sequence = version
    }

    fun apply(frame: ClockPositionFrame): AppConfig? {
        val config = snapshot ?: return null
        if (frame.base != base || frame.sequence <= sequence || !frame.x.isFinite() ||
            !frame.y.isFinite() || frame.restX?.isFinite() == false) return null
        val clock = config.customClock
        val nodes = clock.graph.nodes
        val index = nodes.indexOfFirst { it.id == frame.nodeId && it.type.isPositionSource }
        if (index < 0) return null
        val next = nodes.toMutableList()
        next[index] = nodes[index].copy(oxDp = frame.x, oyDp = frame.y, restXDp = frame.restX).normalized()
        sequence = frame.sequence
        return config.copy(customClock = clock.copy(graph = clock.graph.copy(nodes = next)))
    }
}
