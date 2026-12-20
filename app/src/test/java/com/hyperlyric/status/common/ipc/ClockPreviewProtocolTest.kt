package com.hyperlyric.status.common.ipc

import com.hyperlyric.status.common.config.AppConfig
import com.hyperlyric.status.customclock.model.CustomClockConfig
import com.hyperlyric.status.customclock.model.CustomClockPresets
import org.junit.Assert.*
import org.junit.Test

class ClockPreviewProtocolTest {
    private val original = CustomClockConfig(true, "first-dual", CustomClockPresets.byId("first-dual").graph)
    private val node = original.graph.nodes.first { it.type.isPositionSource }
    private fun moved(x: Float) = original.copy(graph = original.graph.copy(nodes = original.graph.nodes.map {
        if (it == node) node.positioned(x, 1.5f) else it
    }))

    @Test fun aggregateCoordinatesDoNotDependOnReplacedOrLateFrames() {
        val base = moved(1f)
        val config = AppConfig(customClock = base, showClockSeconds = true)
        val receiver = ClockPreviewReceiver()
        val early = checkNotNull(ClockPositionFrame.between(31, 32, base, moved(2f)))
        val latest = checkNotNull(ClockPositionFrame.between(31, 38, base, moved(8f)))
        assertNull(receiver.apply(early))
        receiver.begin(AppConfig.fromJson(config.toSystemUiJson()), 31)
        val result = checkNotNull(receiver.apply(latest))
        assertEquals(moved(8f), result.customClock)
        assertTrue(result.showClockSeconds)
        assertNull(receiver.apply(early))
        assertNull(receiver.apply(latest))
        assertNull(receiver.apply(latest.copy(sequence = 39, nodeId = "missing")))
        assertNull(receiver.apply(latest.copy(sequence = 39, x = Float.NaN)))
        receiver.begin(config.copy(customClock = original), 41)
        assertNull(receiver.apply(latest.copy(sequence = 80)))
        receiver.begin(config)
        assertNull(receiver.apply(latest.copy(sequence = 81)))
    }

    @Test fun importedOffsetsAndReturningToTheOriginalAnchorRoundTripWithoutInference() {
        val start = moved(1f)
        val receiver = ClockPreviewReceiver().apply { begin(AppConfig(customClock = start), 50L) }
        fun unanchored(x: Float) = original.copy(graph = original.graph.copy(nodes = original.graph.nodes.map {
            if (it == node) it.copy(oxDp = x, restXDp = null) else it
        }))
        val raw = unanchored(4f)
        val fromImport = checkNotNull(ClockPositionFrame.between(50L, 51L, start, raw))
        assertNull(fromImport.restX)
        assertNull(receiver.apply(fromImport.copy(restX = Float.POSITIVE_INFINITY)))
        assertEquals(raw, receiver.apply(fromImport)?.customClock)
        val returned = checkNotNull(ClockPositionFrame.between(50L, 55L, start, original))
        assertEquals(original, receiver.apply(returned)?.customClock)
        val next = unanchored(5f)
        receiver.begin(AppConfig(customClock = raw), 60L)
        val offsetOnly = checkNotNull(ClockPositionFrame.between(60L, 61L, raw, next))
        assertEquals(next, receiver.apply(offsetOnly)?.customClock)
    }

    @Test fun wiringStyleAndProjectChangesRequireFreshSnapshots() {
        val from = moved(1f)
        val to = moved(2f)
        assertNull(ClockPositionFrame.between(1, 2, from, to.copy(enabled = false)))
        assertNull(ClockPositionFrame.between(1, 2, from, to.copy(presetId = "other")))
        assertNull(ClockPositionFrame.between(1, 2, from, to.copy(graph = to.graph.copy(edges = emptyList()))))
        val restyled = to.graph.nodes.map { if (it.id == node.id) it.copy(sizeDp = 20.5f) else it }
        assertNull(ClockPositionFrame.between(1, 2, from, to.copy(graph = to.graph.copy(nodes = restyled))))
    }

    @Test fun consecutiveDragUsesOneInitialSnapshotAndOneSettleSnapshot() {
        val base = moved(1f)
        val saved = AppConfig(customClock = base)
        val receiver = ClockPreviewReceiver().also { it.begin(saved, 1) }
        var fullBytes = saved.toSystemUiJson().toByteArray().size
        val firstBytes = fullBytes
        var positionCount = 0
        var positionBytes = 0
        for (i in 2..25) {
            val next = moved(i.toFloat())
            fullBytes += saved.copy(customClock = next).toSystemUiJson().toByteArray().size
            val frame = checkNotNull(ClockPositionFrame.between(1, i.toLong(), base, next))
            positionCount++
            positionBytes += 2 * Long.SIZE_BYTES + 2 * Float.SIZE_BYTES + frame.nodeId.toByteArray().size
            if (frame.restX != null) positionBytes += Float.SIZE_BYTES
            assertEquals(next, receiver.apply(frame)?.customClock)
        }
        val lastBytes = saved.copy(customClock = moved(25f)).toSystemUiJson().toByteArray().size
        val snapshotBytes = firstBytes + lastBytes
        println("CLOCK_PREVIEW full=$fullBytes snapshots=$snapshotBytes positions=$positionCount values=$positionBytes")
        assertEquals(24, positionCount)
        assertTrue(snapshotBytes + positionBytes < fullBytes / 5)
    }
}
