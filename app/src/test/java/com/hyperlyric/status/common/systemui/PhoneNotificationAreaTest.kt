package com.hyperlyric.status.common.systemui

import android.view.View
import com.hyperlyric.status.statusbarorder.hook.HyperOsStatusBarOrderHook
import com.hyperlyric.status.statusbarorder.model.LayoutPieceInput
import com.hyperlyric.status.statusbarorder.model.StatusBarItem
import com.hyperlyric.status.statusbarorder.model.StatusBarOrderPlanner
import com.hyperlyric.status.statusbarorder.model.ZoneBounds
import org.junit.Assert.*
import org.junit.Test

class PhoneNotificationAreaTest {
    private class Node(var parent: Node? = null, val frame: Boolean = false)
    private val phone = Node()
    private val left = Node(phone)
    private val normal = Node(left, frame = true)
    private val system = Node(phone)
    private val full = Node(system, frame = true)
    private val icons = Node(normal)
    private fun host(node: Node) = notificationHost(node, phone, { it.parent }, { it.frame })

    @Test fun liveStripMovesBetweenFramesEvenWhileBothFramesExist() {
        repeat(5) {
            assertSame(normal, host(icons))
            icons.parent = null
            assertNull(host(icons))
            icons.parent = full
            assertSame(full, host(icons))
            icons.parent = normal
        }
        assertSame(normal, host(icons))
    }

    @Test fun followsNestedIconsWhenSystemUiMovesTheirWrapper() {
        val wrapper = Node(normal)
        icons.parent = wrapper
        assertSame(normal, host(icons))
        wrapper.parent = full
        assertSame(full, host(icons))
    }

    @Test fun rejectsStaleBarsDetachedFramesAndUnrelatedSiblings() {
        assertNull(host(normal))
        assertNull(host(Node(system)))
        assertNull(host(Node(Node(Node(), frame = true))))
        left.parent = null
        assertNull(host(icons))
    }

    @Test fun nativeMaskAndLyricVisibilityAreReleasedBeforeTheNewHostTakesOver() {
        val visibility = NotificationAreaVisibility()
        val mask = NativeNotificationMask()
        val hidden = visibility.resolve(View.VISIBLE, true, true)
        val alpha = mask.resolveTransitionAlpha(0.65f, true)
        assertEquals(View.GONE, hidden)
        assertEquals(0f, alpha, 0f)
        icons.parent = full
        assertSame(full, host(icons))
        assertEquals(View.VISIBLE, visibility.resolve(hidden, false, true))
        assertEquals(0.65f, mask.resolveTransitionAlpha(alpha, false), 0f)
        // A system-hidden fullscreen frame must not inherit the old lyric ownership.
        assertEquals(View.GONE, visibility.resolve(View.GONE, true, true))
        assertEquals(View.GONE, visibility.resolve(View.GONE, false, true))
    }

    @Test fun aNewFrameNeedsOneNativeMeasureEvenWithTheSameBudget() {
        assertTrue(HyperOsStatusBarOrderHook.shouldRequestNativeNotifRelayout(160, 160, 0, 0, hostChanged = true))
        assertFalse(HyperOsStatusBarOrderHook.shouldRequestNativeNotifRelayout(160, 160, 0, 0, hostChanged = false))
    }

    @Test fun gridHasItsOwnSlotBesideZenAndMuteOnEitherSide() {
        val pieces = listOf(
            LayoutPieceInput(0, StatusBarItem.NOTIFICATIONS, 96, flexible = true, minWidth = 16),
            LayoutPieceInput(1, StatusBarItem.STATUS_ICONS, 38, gapStart = 6, iconSlot = "zen"),
            LayoutPieceInput(2, StatusBarItem.STATUS_ICONS, 38, gapStart = 4, iconSlot = "mute")
        )
        for (rtl in listOf(false, true)) for (onLeft in listOf(false, true)) {
            val result = StatusBarOrderPlanner.planDualZoneLayout(
                rtl, ZoneBounds(0, 360, 400, 760),
                if (onLeft) pieces else emptyList(), if (onLeft) emptyList() else pieces
            ).sortedBy { it.targetLeftPx }
            assertEquals(3, result.size)
            assertTrue(result.all { it.visible })
            assertEquals(96, result.first { it.id == 0 }.allocatedWidthPx)
            result.zipWithNext().forEach { (a, b) ->
                assertTrue(a.targetLeftPx + a.allocatedWidthPx <= b.targetLeftPx)
            }
        }
    }
}
