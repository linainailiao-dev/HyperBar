package com.hyperlyric.status.statusbarorder.hook

import com.hyperlyric.status.statusbarorder.model.LayoutPieceInput
import com.hyperlyric.status.statusbarorder.model.StatusBarItem
import com.hyperlyric.status.statusbarorder.model.ZoneBounds
import org.junit.Assert.*
import org.junit.Test

class OrderLayoutFrameTest {
    @Test fun iconParentAndGlobalCallbacksCoalescePerHostAndMotionNeedsNoPlan() {
        val phone = OrderLayoutFrame()
        val keyguard = OrderLayoutFrame()
        phone.begin(1)
        repeat(3) { phone.invalidate(OrderLayoutFrame.GEOMETRY) }
        phone.invalidate(OrderLayoutFrame.VISIBILITY)
        assertEquals(0, keyguard.consume())
        assertEquals(OrderLayoutFrame.GEOMETRY or OrderLayoutFrame.VISIBILITY, phone.consume())
        val area = ZoneBounds(0, 100, 180, 280)
        val right = listOf(LayoutPieceInput(0, StatusBarItem.BATTERY, 113))
        val first = phone.plan(false, area, emptyList(), right)
        assertFalse(first.single().visible)
        assertSame(first, phone.plan(false, area.copy(), emptyList(), right.map { it.copy() }))
        phone.visited(12)
        phone.allocated(100, 320)
        phone.begin(1)
        assertEquals(0, phone.consume())
        assertEquals(1, phone.plans)
        assertEquals(12, phone.viewsVisited)
        assertEquals(220L, phone.allocatedBytes)
        for (time in 2L..120L) {
            phone.begin(time)
            assertEquals(0, phone.consume())
            assertEquals(0, phone.plans)
        }
        phone.invalidate(OrderLayoutFrame.STRUCTURE)
        phone.invalidate(OrderLayoutFrame.ISLAND)
        val wide = area.copy(rightEnd = 300)
        assertTrue(phone.plan(false, wide, emptyList(), right).single().visible)
        assertEquals(0, phone.consume())
        assertFalse(phone.plan(true, wide, emptyList(), right).single().visible)
        assertTrue(phone.plan(true, wide, emptyList(), listOf(right.single().copy(width = 92))).single().visible)
        assertEquals(3, phone.plans)
        phone.invalidate(OrderLayoutFrame.VISIBILITY)
        phone.begin(121)
        assertEquals(OrderLayoutFrame.VISIBILITY, phone.consume())
    }
}
