package com.hyperlyric.status.lyric.renderer

import org.junit.Assert.*
import org.junit.Test

class MarqueeTimelineTest {
    @Test fun repeatedResizeAtSixtyAndOneTwentyHzKeepsTheSameClock() {
        for (hz in listOf(60, 120)) {
            val time = MarqueeTimeline()
            assertEquals(0L, time.start(0L, withHold = false))
            var distance = 0f
            for (i in 1..hz) {
                val now = i * 1_000_000_000L / hz
                assertNull(time.start(now, withHold = false))
                distance += time.advance(now) * 42f
            }
            assertEquals(42f, distance, 0.001f)
        }
    }

    @Test fun oneDelayedFramePerHoldDoesNotMoveDuringTheWait() {
        val time = MarqueeTimeline()
        assertEquals(800L, time.start(0L, withHold = true))
        assertNull(time.start(500_000_000L, withHold = true))
        assertEquals(0f, time.advance(800_000_000L), 0f)
        assertEquals(0.016f, time.advance(816_000_000L), 0.0001f)
        assertEquals(0.05f, time.advance(2_000_000_000L), 0.0001f)
    }

    @Test fun pauseCancelsTheWakeAndResumesOnlyTheRemainingDelay() {
        val time = MarqueeTimeline()
        time.start(0L, withHold = true)
        time.pause(300_000_000L)
        assertFalse(time.running)
        assertEquals(500L, time.start(10_000_000_000L, withHold = true))
        assertEquals(0.012f, time.advance(10_512_000_000L), 0.0001f)
        time.reset()
        assertEquals(800L, time.start(11_000_000_000L, withHold = true))
    }
}
