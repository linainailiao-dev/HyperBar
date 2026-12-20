package com.hyperlyric.status.statusbarorder.hook

import com.hyperlyric.status.combinedstatus.model.CombinedStyle
import com.hyperlyric.status.common.hook.HookBridge
import android.content.ContextWrapper
import android.view.View
import android.widget.FrameLayout
import com.hyperlyric.status.statusbarorder.model.BarSide
import com.hyperlyric.status.statusbarorder.model.MirrorClockSlot
import com.hyperlyric.status.statusbarorder.model.StatusBarItem
import com.hyperlyric.status.statusbarorder.model.StatusBarOrderConfig
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

@Suppress("unused", "UNUSED_PARAMETER")
class OrderHookLifecycleTest {
    private class Header { fun setStatusBarState(state: Int) {} }
    private class AnimationOnly { fun `enableAnimation$1`() {} }
    private class Core { fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {} }
    private class PhoneBar { fun onAttachedToWindow() {} }
    private class MobileBar { fun onAttachedToWindow() {} }
    private class NotifContainer { fun onMeasure(w: Int, h: Int) {} }
    private class RightIcon {
        fun onMeasure(w: Int, h: Int) {}
        fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {}
    }
    private class BatteryContainer {
        fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {}
    }
    private val disabled = StatusBarOrderConfig()
    private val unified = disabled.copy(enabled = true).toggleSide(StatusBarItem.WIFI)
    private val leftFast = disabled.copy(enabled = true).moveAdjacent(StatusBarItem.CLOCK, 1)
    private val rightFast = disabled.copy(enabled = true).moveAdjacent(StatusBarItem.NETWORK_SPEED, 1)

    private inline fun withRecordingBackend(
        crossinline onHook: (methodName: String) -> Boolean,
        block: (installed: () -> Int, removed: () -> Int) -> Unit
    ) {
        val field = HookBridge.javaClass.getDeclaredField("backend").apply { isAccessible = true }
        val original = field.get(HookBridge)
        val loader = javaClass.classLoader!!
        var installed = 0
        var removed = 0
        val recording = Proxy.newProxyInstance(loader, arrayOf(HookBridge.HookBackend::class.java)) { _, method, args ->
            when {
                method.name.startsWith("hook") -> {
                    val target = (args?.firstOrNull() as? java.lang.reflect.Method)?.let {
                        "${it.declaringClass.simpleName}.${it.name}"
                    }.orEmpty()
                    if (onHook(target)) {
                        installed++
                        HookBridge.trackUnhook { removed++ }
                        true
                    } else {
                        false
                    }
                }
                method.name == "getFrameworkInfo" -> "test"
                else -> null
            }
        }
        try {
            field.set(HookBridge, recording)
            block({ installed }, { removed })
        } finally {
            field.set(HookBridge, original)
        }
    }

    @Test fun optionalCallbacksCannotAccumulateAndARecoveredCoreCanBindOnce() {
        val field = HookBridge.javaClass.getDeclaredField("backend").apply { isAccessible = true }
        val original = field.get(HookBridge)
        val loader = javaClass.classLoader!!
        var installed = 0
        var removed = 0
        val recording = Proxy.newProxyInstance(loader, arrayOf(HookBridge.HookBackend::class.java)) { _, method, _ ->
            when {
                method.name.startsWith("hook") -> {
                    installed++
                    HookBridge.trackUnhook { removed++ }
                    true
                }
                method.name == "getFrameworkInfo" -> "test"
                else -> null
            }
        }
        try {
            field.set(HookBridge, recording)
            val order = HyperOsStatusBarOrderHook({}, { _, _ -> }, {}, { null })
            fun apply(setting: StatusBarOrderConfig) = order.update(loader, setting, false, CombinedStyle.RING, false)
            fun inject(name: String, value: Class<*>) {
                order.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(order, value)
            }
            inject("ccFakeIconsCls", Header::class.java)
            repeat(8) {
                apply(unified)
                assertTrue(order.needsInstallRetry)
                assertEquals(0, installed - removed)
            }
            inject("iconContainerCls", AnimationOnly::class.java)
            repeat(8) {
                apply(unified)
                assertTrue(order.needsInstallRetry)
                assertEquals(0, installed - removed)
            }
            inject("iconContainerCls", Core::class.java)
            apply(unified)
            assertFalse(order.needsInstallRetry)
            val first = installed
            assertEquals(2, first - removed)
            repeat(8) { apply(unified) }
            assertEquals(first, installed)
            apply(disabled)
            assertEquals(installed, removed)
        } finally {
            field.set(HookBridge, original)
        }
    }

    @Test fun leftFastRollsBackWhenPartialAndInstallsOnceWhenComplete() {
        val loader = javaClass.classLoader!!
        var allowNic = false
        withRecordingBackend({ target -> allowNic || !target.startsWith("NotifContainer.") }) { installed, removed ->
            val order = HyperOsStatusBarOrderHook({}, { _, _ -> }, {}, { null })
            fun inject(name: String, value: Class<*>) {
                order.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(order, value)
            }
            inject("phoneBarCls", PhoneBar::class.java)
            repeat(4) {
                order.update(loader, leftFast, false, CombinedStyle.RING, false)
                assertTrue(order.needsInstallRetry)
                assertEquals(0, installed() - removed())
            }
            inject("notifContainerCls", NotifContainer::class.java)
            repeat(4) {
                order.update(loader, leftFast, false, CombinedStyle.RING, false)
                assertTrue(order.needsInstallRetry)
                assertEquals(0, installed() - removed())
            }
            allowNic = true
            order.update(loader, leftFast, false, CombinedStyle.RING, false)
            assertFalse(order.needsInstallRetry)
            val bound = installed()
            assertEquals(2, bound - removed())
            repeat(4) { order.update(loader, leftFast, false, CombinedStyle.RING, false) }
            assertEquals(bound, installed())
            order.update(loader, disabled, false, CombinedStyle.RING, false)
            assertEquals(installed(), removed())
        }
    }

    @Test fun rightFastRollsBackWhenAnyOfThreeHooksFails() {
        val loader = javaClass.classLoader!!
        var failTarget = "RightIcon.onLayout"
        withRecordingBackend({ target -> target != failTarget }) { installed, removed ->
            val order = HyperOsStatusBarOrderHook({}, { _, _ -> }, {}, { null })
            fun inject(name: String, value: Class<*>) {
                order.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(order, value)
            }
            inject("iconContainerCls", RightIcon::class.java)
            inject("batteryContainerCls", BatteryContainer::class.java)
            for (victim in listOf("RightIcon.onMeasure", "RightIcon.onLayout", "BatteryContainer.onLayout")) {
                failTarget = victim
                repeat(3) {
                    order.update(loader, rightFast, false, CombinedStyle.RING, false)
                    assertTrue(victim, order.needsInstallRetry)
                    assertEquals(victim, 0, installed() - removed())
                }
            }
            failTarget = ""
            order.update(loader, rightFast, false, CombinedStyle.RING, false)
            assertFalse(order.needsInstallRetry)
            assertEquals(3, installed() - removed())
            order.update(loader, disabled, false, CombinedStyle.RING, false)
            assertEquals(installed(), removed())
        }
    }

    @Test fun mappingRetryLeavesUnifiedLayoutInstalled() {
        val loader = javaClass.classLoader!!
        var allowMapping = false
        var layouts = 0
        var mappings = 0
        withRecordingBackend({ name ->
            when (name) {
                "MobileBar.onAttachedToWindow" -> {
                    mappings++
                    allowMapping
                }
                "BatteryContainer.onLayout" -> {
                    layouts++
                    true
                }
                else -> false
            }
        }) { installed, removed ->
            val order = HyperOsStatusBarOrderHook({}, { _, _ -> }, {}, { null })
            fun inject(name: String, value: Class<*>) {
                order.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(order, value)
            }
            inject("batteryContainerCls", BatteryContainer::class.java)
            inject("mobileViewCls", MobileBar::class.java)
            val next = unified.copy(networkLabel5g = "N")
            repeat(4) {
                order.update(loader, next, false, CombinedStyle.RING, false)
                assertTrue(order.isUnifiedInstalled)
                assertTrue(order.needsInstallRetry)
            }
            allowMapping = true
            repeat(3) { order.update(loader, next, false, CombinedStyle.RING, false) }
            assertFalse(order.needsInstallRetry)
            assertEquals(1, layouts)
            assertEquals(5, mappings)
            order.update(loader, disabled, false, CombinedStyle.RING, false)
            assertEquals(installed(), removed())
        }
    }

    @Test fun failedRightFastInstallDoesNotTakeOverNewBars() {
        val order = HyperOsStatusBarOrderHook({}, { _, _ -> }, {}, { null })
        fun field(name: String) = order.javaClass.getDeclaredField(name).apply { isAccessible = true }
        field("config").set(order, rightFast)
        field("idsResolved").setBoolean(order, true)
        field("batteryContainerCls").set(order, FrameLayout::class.java)
        val bar = FrameLayout(ContextWrapper(null))
        val seen = field("seenBatteryContainers").get(order) as Map<*, *>
        order.attachToStatusBar(bar)
        assertTrue(seen.isEmpty())
        field("rightFastInstalled").setBoolean(order, true)
        order.attachToStatusBar(bar)
        assertTrue(seen.containsKey(bar))
    }

    @Test fun nativeNotifRelayoutTriggersOnlyWhenBudgetTightensOrReleases() {
        assertFalse(HyperOsStatusBarOrderHook.shouldRequestNativeNotifRelayout(null, null, 180, 180))
        assertFalse(HyperOsStatusBarOrderHook.shouldRequestNativeNotifRelayout(120, 120, 180, 180))
        assertFalse(HyperOsStatusBarOrderHook.shouldRequestNativeNotifRelayout(null, 240, 180, 180))
        assertTrue(HyperOsStatusBarOrderHook.shouldRequestNativeNotifRelayout(null, 96, 180, 180))
        assertTrue(HyperOsStatusBarOrderHook.shouldRequestNativeNotifRelayout(240, 96, 180, 96))
        assertTrue(HyperOsStatusBarOrderHook.shouldRequestNativeNotifRelayout(240, 96, 96, 180))
        assertFalse(HyperOsStatusBarOrderHook.shouldRequestNativeNotifRelayout(240, 180, 120, 120))
        assertTrue(HyperOsStatusBarOrderHook.shouldRequestNativeNotifRelayout(96, 200, 96, 96))
        assertTrue(HyperOsStatusBarOrderHook.shouldRequestNativeNotifRelayout(96, null, 96, 96))
    }

    @Test fun headerClockSyncStoresAndClearsAnchorsAndAnimatorStartsIdle() {
        val sync = NotificationHeaderClockSync(
            isUnifiedInstalled = { false },
            isMainThread = { true },
            config = { disabled },
            isKeyguardBar = { false },
            findAncestorDualZoneBar = { null },
            findDualZoneContents = { null },
            sumAncestorTranslationX = { 0f },
            isClockAnimating = { false },
            seenDualBars = { emptySet() }
        )
        val clock = View(null)
        val slot = MirrorClockSlot(12, 80, 6, false, StatusBarOrderConfig.DEFAULT_RIGHT)
        val anchor = ClockAnchor(targetLeftPx = 420, side = BarSide.RIGHT, contentsWidth = 1080, mirrorSlot = slot)
        assertNull(sync.anchorOf(clock))
        sync.setAnchor(clock, anchor)
        assertEquals(anchor, sync.anchorOf(clock))
        assertEquals(slot, sync.mirrorSlotOf(clock))
        sync.clearAnchor(clock)
        assertNull(sync.anchorOf(clock))
        sync.setAnchor(clock, anchor)
        sync.clearAllAnchors()
        assertNull(sync.anchorOf(clock))

        val animator = HorizontalFlipAnimator()
        assertFalse(animator.isAnimating(clock))
        assertNull(animator.targetLeftOf(clock))
        assertNull(animator.visualLeftOf(clock))
        animator.cancelAll(resetToZero = true)
    }
}
