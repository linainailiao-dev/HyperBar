package com.hyperlyric.status.common.config

import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Test

class ConfigEditWindowTest {
    @Test fun hundredSamplesInOneHalfStepDontTriggerAnotherWrite() {
        var latest = AppConfig()
        var writes = 0
        val edits = ConfigEditWindow()
        fun move(value: Float, now: Long): Long? {
            val step = (value * 2f).roundToInt() / 2f
            val next = latest.copy(notifGrid = latest.notifGrid.copy(miniIconSizeDp = step))
            return edits.changed(latest, next, now) { latest = next }
        }
        fun flush(at: Long) { if (edits.take(at)) writes++ }
        assertEquals(0L, move(8.5f, 100))
        flush(100)
        repeat(100) { assertNull(move(8.4f + it * 0.002f, 101L + it)) }
        flush(201)
        assertEquals(1, writes)
        assertEquals(0L, move(9f, 202))
        flush(202)
        assertEquals(37L, move(9.5f, 205))
        assertNull(move(10f, 210))
        assertEquals(10f, latest.notifGrid.miniIconSizeDp, 0f)
        flush(211) // finger up or lifecycle pause
        flush(242) // previously scheduled tick
        assertEquals(3, writes)
        edits.force() // explicit resend, even for unchanged settings
        flush(243)
        assertEquals(4, writes)
    }
}
