package com.hyperlyric.status.customclock.renderer

import com.hyperlyric.status.customclock.model.ClockNodeType
import com.hyperlyric.status.customclock.model.ClockReadings
import com.hyperlyric.status.customclock.model.CompiledClockConfig
import com.hyperlyric.status.customclock.model.CustomClockCompiler
import com.hyperlyric.status.customclock.model.CustomClockFormatter
import com.hyperlyric.status.customclock.model.ResolvedColor
import com.hyperlyric.status.customclock.project.ClockProject
import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class ClockSceneCacheTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private val base = CustomClockCompiler.compile(ClockProject.starter(false))
    private val time = base.layers.single()
    private var measurements = 0
    private var layouts = 0
    private data class Run(val text: String, val color: ResolvedColor, val width: Float)
    private data class Scene(val run: Run, val left: Float)
    private val cache = ClockSceneCache<Run, Scene>({ config, d, now, zone, readings ->
        measurements++
        val layer = config.layers.single()
        val calendar = Calendar.getInstance(zone).apply { timeInMillis = now }
        val text = CustomClockFormatter.formatLayer(layer, calendar, readings)
        Run(text, layer.baseColor, text.length * d * layer.sizeDp * config.scale)
    }, { config, d, run ->
        layouts++
        Scene(run, config.layers.single().oxDp * d * config.scale)
    })

    private fun scene(
        now: Long, config: CompiledClockConfig = base, density: Float = 2f, zone: TimeZone = utc,
        readings: ClockReadings = ClockReadings.EMPTY
    ) = cache.get(config, density, now, zone, readings)

    @Test fun widthHitTestAndBothDrawsReuseOneSceneAndDraggingOnlyChangesGeometry() {
        val measured = scene(0L)
        repeat(4) { assertSame(measured, scene(59_999L, base.copy())) }
        assertEquals(1, measurements)
        assertEquals(1, layouts)
        val moved = base.copy(layers = listOf(time.copy(oxDp = 12f, restXDp = 0f)))
        val movedScene = scene(12_000L, moved)
        assertSame(measured.run, movedScene.run)
        assertEquals(24f * moved.scale, movedScene.left, 0f)
        assertEquals(1, measurements)
        assertEquals(2, layouts)
        val denser = scene(12_000L, moved, density = 4f)
        assertEquals(2, measurements)
        assertEquals(movedScene.run.width * 2f, denser.run.width, 0f)
    }

    @Test fun refreshesAtSecondMinuteMidnightAndTimeZoneBoundaries() {
        assertEquals("00:00", scene(59_999L).run.text)
        assertEquals("00:01", scene(60_000L).run.text)
        val seconds = base.copy(layers = listOf(time.copy(format = "ss")))
        assertEquals("00", scene(999L, seconds).run.text)
        assertEquals("01", scene(1_000L, seconds).run.text)
        val date = base.copy(layers = listOf(time.copy(type = ClockNodeType.DATE, format = "MM-dd")))
        assertEquals("01-01", scene(86_399_999L, date).run.text)
        assertEquals("01-02", scene(86_400_000L, date).run.text)
        assertEquals("01-01", scene(86_400_000L, date, zone = TimeZone.getTimeZone("GMT-08:00")).run.text)
        assertEquals(7, measurements)
    }

    @Test fun widerSampleAndChargingColorInvalidateTextAndGeometry() {
        val layer = time.copy(type = ClockNodeType.CPU_USAGE, format = "number")
        val config = base.copy(layers = listOf(layer))
        val low = scene(0L, config, readings = ClockReadings(cpuUsage = 9))
        val high = scene(0L, config, readings = ClockReadings(cpuUsage = 100))
        assertEquals(3f * low.run.width, high.run.width, 0f)
        val color = ResolvedColor.Solid(0xff00ff00.toInt())
        val charging = config.copy(layers = listOf(layer.copy(baseColor = color)))
        assertEquals(color, scene(0L, charging, readings = ClockReadings(cpuUsage = 100)).run.color)
        assertEquals(3, measurements)
    }
}
