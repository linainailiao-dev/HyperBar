package com.hyperlyric.status.combinedstatus.hook

import android.view.View
import android.view.ViewGroup
import com.hyperlyric.status.common.hook.HookBridge

/** Filter the real slot for layout and independently mask the view for in-flight animations. */
internal class NetworkSlots private constructor(private val container: ViewGroup) {
    private val owned = mutableSetOf<String>()
    private val selected = mutableSetOf<String>()
    private val children = mutableListOf<View>()
    private val masks = mutableListOf<IconMask>()
    private val wifiId = id("wifi_combo")
    private val mobileId = id("mobile_combo")
    private var pendingSlot = false

    @Suppress("UNCHECKED_CAST")
    private val ignored = HookBridge.getObjectFieldOrNull(container, "ignoredSlots") as? MutableList<String>

    private fun id(name: String) = container.resources.getIdentifier(name, "id", "com.android.systemui")

    private fun changed(): Boolean {
        if (children.size != container.childCount) return true
        for (i in children.indices) if (children[i] !== container.getChildAt(i)) return true
        return false
    }

    private fun collect() {
        for (i in masks.indices) masks[i].restore()
        masks.clear()
        children.clear()
        selected.clear()
        pendingSlot = false
        for (i in 0 until container.childCount) {
            val icon = container.getChildAt(i)
            children.add(icon)
            val slot = (HookBridge.getObjectFieldOrNull(icon, "slot") as? String)
                ?: runCatching { HookBridge.callMethod(icon, "getSlot") as? String }.getOrNull()
            val name = icon.javaClass.simpleName
            val isWifi = name == "ModernStatusBarWifiView" || (wifiId != 0 && icon.id == wifiId) || slot == "wifi"
            val isMobile = name == "ModernStatusBarMobileView" || (mobileId != 0 && icon.id == mobileId) || slot == "mobile"
            if (!isWifi && !isMobile) continue
            masks.add(IconMask(icon))
            if (slot.isNullOrBlank()) pendingSlot = true else selected.add(slot)
        }
    }

    /** Radio callbacks supply dot levels, never permission to draw a second set of icons. */
    fun sync() {
        val rebuilt = pendingSlot || changed()
        if (rebuilt) collect()
        for (i in masks.indices) masks[i].apply()
        val filter = ignored ?: return
        // QS and keyguard can reset ignoredSlots without replacing any child views.
        if (!rebuilt && filter.containsAll(selected)) return
        var dirty = false
        for (slot in owned.toList()) {
            if (slot !in selected) {
                if (filter.remove(slot)) dirty = true
                owned.remove(slot)
            }
        }
        for (slot in selected) {
            if (slot !in filter) {
                filter.add(slot)
                owned.add(slot)
                dirty = true
            }
        }
        if (dirty) container.requestLayout()
    }

    fun restore() {
        masks.forEach { it.restore() }
        masks.clear()
        children.clear()
        selected.clear()
        pendingSlot = false
        if (owned.isNotEmpty() && ignored?.removeAll(owned) == true) container.requestLayout()
        owned.clear()
    }

    companion object {
        fun from(parent: ViewGroup): NetworkSlots? {
            val icons = HookBridge.getObjectFieldOrNull(parent, "mStatusIcon") as? ViewGroup
                ?: (0 until parent.childCount).map { parent.getChildAt(it) }
                    .firstOrNull { it.javaClass.simpleName == "MiuiStatusIconContainer" } as? ViewGroup
            return icons?.let { NetworkSlots(it) }
        }
    }
}
