package com.hyperlyric.status.statusbarorder.hook

import com.hyperlyric.status.common.systemui.ClipWindow
import com.hyperlyric.status.common.systemui.RestorableClip
import org.junit.Assert.*
import org.junit.Test

class OrderClipTest {
    @Test fun nativeClipSurvivesWidthHideRtlAndHostRelease() {
        val native = ClipWindow(8, 2, 92, 18)
        val state = RestorableClip()
        repeat(50) {
            var clip = state.update(native, ClipWindow(0, 0, 40, 20))
            assertEquals(ClipWindow(8, 2, 40, 18), clip)
            clip = state.update(clip, ClipWindow.EMPTY)
            assertTrue(state.ownsEmpty)
            clip = state.update(clip, ClipWindow(60, 0, 100, 20))
            assertEquals(ClipWindow(60, 2, 92, 18), clip)
            assertEquals(60, state.insetLeft)
            assertEquals(native, state.restore(clip))
            assertEquals(0, state.insetLeft)
        }
    }

    @Test fun externalAnimationTakesOwnershipEvenWhenItClearsTheClip() {
        val state = RestorableClip()
        val requested = ClipWindow(0, 0, 40, 20)
        for (external in listOf(null, ClipWindow(4, 0, 26, 20))) {
            state.update(ClipWindow(5, 0, 100, 20), requested)
            assertEquals(external, state.update(external, ClipWindow.EMPTY))
            assertEquals(external, state.update(external, requested))
            assertFalse(state.ownsEmpty)
            assertEquals(external, state.restore(external))
            assertNull(state.restore(state.update(null, requested)))
        }
    }
}
