package com.hyperlyric.status.statusbarorder.hook

import android.content.ContextWrapper
import android.text.TextWatcher
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.hyperlyric.status.common.systemui.NativeNetworkLabelStore
import com.hyperlyric.status.statusbarorder.model.LayoutPieceInput
import com.hyperlyric.status.statusbarorder.model.StatusBarItem
import com.hyperlyric.status.statusbarorder.model.StatusBarOrderConfig
import com.hyperlyric.status.statusbarorder.model.StatusBarOrderPlanner
import org.junit.Assert.*
import org.junit.Test

class OrderHostLifecycleTest {
    private class Label : TextView(null) {
        val watchers = mutableSetOf<TextWatcher>()
        val attachments = mutableSetOf<View.OnAttachStateChangeListener>()
        override fun getText(): CharSequence = "5G"
        override fun addTextChangedListener(watcher: TextWatcher) { watchers.add(watcher) }
        override fun removeTextChangedListener(watcher: TextWatcher) { watchers.remove(watcher) }
        override fun addOnAttachStateChangeListener(listener: View.OnAttachStateChangeListener) {
            attachments.add(listener)
        }
        override fun removeOnAttachStateChangeListener(listener: View.OnAttachStateChangeListener) {
            attachments.remove(listener)
        }
    }

    @Test fun replacedLabelsUnregisterAndDropTheNativeSnapshot() {
        val hook = HyperOsStatusBarOrderHook({}, { _, _ -> }, {}, { null })
        val type = hook.javaClass
        type.getDeclaredField("config").apply { isAccessible = true }
            .set(hook, StatusBarOrderConfig(enabled = true, networkLabel5g = "N"))
        val bind = type.declaredMethods.single { it.name == "bindNetworkLabel" }.apply { isAccessible = true }
        val tracked = type.getDeclaredField("trackedNetworkLabels").apply { isAccessible = true }.get(hook) as Map<*, *>
        repeat(51) { index ->
            val label = Label()
            bind.invoke(hook, label, false)
            bind.invoke(hook, label, false)
            assertEquals(1, tracked.size)
            assertEquals(1, label.watchers.size)
            assertEquals(1, label.attachments.size)
            assertEquals("5G", NativeNetworkLabelStore.resolveNative(label, "N"))
            if (index == 50) {
                type.getDeclaredMethod("exitNetworkLabelMapping").apply { isAccessible = true }.invoke(hook)
            } else {
                label.attachments.single().onViewDetachedFromWindow(label)
            }
            assertTrue(label.watchers.isEmpty())
            assertTrue(label.attachments.isEmpty())
            assertTrue(tracked.isEmpty())
            assertEquals("N", NativeNetworkLabelStore.resolveNative(label, "N"))
        }
    }

    @Test fun clippedBatteryReportsOnlyItsOwnHostAndReleasesOnRemoval() {
        val changes = mutableListOf<Pair<View, Boolean>>()
        val hook = HyperOsStatusBarOrderHook({}, { _, _ -> }, {}, { null },
            onBatteryVisibilityChanged = { view, visible -> changes.add(view to visible) })
        val apply = hook.javaClass.declaredMethods.single { it.name == "applyLayoutOutputs" }.apply { isAccessible = true }
        val context = ContextWrapper(null)
        val first = FrameLayout(context)
        val second = FrameLayout(context)
        val firstBattery = FrameLayout(context)
        val secondBattery = FrameLayout(context)
        fun layout(host: FrameLayout, battery: FrameLayout, width: Int) {
            val pieces = if (width == 0) emptyList() else listOf(LayoutPieceInput(0, StatusBarItem.BATTERY, 113))
            val out = StatusBarOrderPlanner.planSingleEndZoneLayout(false, 0, width, pieces)
            apply.invoke(hook, host, host, listOf(battery), out, false, battery, 0, null)
        }
        layout(first, firstBattery, 100)
        layout(second, secondBattery, 100)
        layout(first, firstBattery, 130)
        layout(second, secondBattery, 0)
        assertEquals(listOf(firstBattery to false, secondBattery to false,
            firstBattery to true, secondBattery to true), changes)
    }
}
