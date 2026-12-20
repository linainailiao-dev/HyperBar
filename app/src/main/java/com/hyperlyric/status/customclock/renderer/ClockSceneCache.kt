package com.hyperlyric.status.customclock.renderer

import com.hyperlyric.status.customclock.model.ClockReadings
import com.hyperlyric.status.customclock.model.CompiledClockConfig
import com.hyperlyric.status.customclock.model.CompiledClockLayer
import java.util.TimeZone

/** One snapshot per drawable. Width, hit targets and both canvases share the same result. */
internal class ClockSceneCache<Content : Any, Scene : Any>(
    private val measure: (CompiledClockConfig, Float, Long, TimeZone, ClockReadings) -> Content,
    private val layout: (CompiledClockConfig, Float, Content) -> Scene
) {
    private var config: CompiledClockConfig? = null
    private var density = 0f
    private var tick = 0L
    private var zoneId: String? = null
    private var offset = 0
    private var readings = ClockReadings.EMPTY
    private var content: Content? = null
    private var scene: Scene? = null

    fun get(next: CompiledClockConfig, d: Float, now: Long, zone: TimeZone, values: ClockReadings): Scene {
        val period = next.tickPeriodMs
        val bucket = if (period == 0L) 0L else Math.floorDiv(now, period)
        val zoneOffset = zone.getOffset(now)
        val previous = config
        val sameInputs = previous != null && density == d && tick == bucket &&
            zoneId == zone.id && offset == zoneOffset && readings == values
        if (sameInputs && previous == next) return checkNotNull(scene)

        // Dragging changes the slot and hit boxes, but the glyphs and local chart paths stay
        // the same. History, visibility and warning changes must also invalidate empty slots.
        val reusable = sameInputs && previous.scale == next.scale &&
            previous.layers.size == next.layers.size && next.layers.indices.all { i ->
                next.layers[i].sameContentAs(previous.layers[i])
            }
        val measured = if (reusable) checkNotNull(content) else measure(next, d, now, zone, values)
        val result = layout(next, d, measured)
        config = next
        density = d
        tick = bucket
        zoneId = zone.id
        offset = zoneOffset
        readings = values
        content = measured
        scene = result
        return result
    }

    private fun CompiledClockLayer.sameContentAs(other: CompiledClockLayer): Boolean = this === other || (
        nodeId == other.nodeId && type == other.type && format == other.format && text == other.text &&
            locale == other.locale && countdown == other.countdown && sizeDp == other.sizeDp &&
            weight == other.weight && letterSpacing == other.letterSpacing && baseColor == other.baseColor &&
            firstChar == other.firstChar && charTints == other.charTints && chart == other.chart &&
            visibility == other.visibility && showInState == other.showInState && warning == other.warning
        )
}
