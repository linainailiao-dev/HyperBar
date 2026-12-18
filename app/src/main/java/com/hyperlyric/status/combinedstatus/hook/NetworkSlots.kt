package com.hyperlyric.status.combinedstatus.hook

import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.hyperlyric.status.combinedstatus.data.normalizeNativeNetworkLabel
import com.hyperlyric.status.combinedstatus.data.shouldReportNativeNetworkLabelChange
import com.hyperlyric.status.common.hook.HookBridge
import com.hyperlyric.status.common.systemui.NativeNetworkLabelStore

/** Filter the real slot for layout and independently mask the view for in-flight animations. */
internal class NetworkSlots private constructor(
    private val container: ViewGroup,
    private val onNativeNetworkLabel: (Int, String?) -> Unit
) {
    private val owned = mutableSetOf<String>()
    private val selected = mutableSetOf<String>()
    private val children = mutableListOf<View>()
    private val masks = mutableListOf<IconMask>()
    private val labelWatchers = LinkedHashMap<View, MobileLabelWatcher>()
    private val wifiId = id("wifi_combo")
    private val mobileId = id("mobile_combo")
    // HyperOS 4 MiuiMobileIconBinder writes the resolved showName (e.g. 5GA/5G+/5G/4G+/4G)
    // unconditionally to mobile_type_single on every attached ModernStatusBarMobileView.
    private val mobileTypeSingleId = id("mobile_type_single")
    // OEMs may bind a slot a frame or two after attaching the icon. Only retry those icons,
    // then fall back to the existing audit if a ROM never exposes their slot at all.
    private val pendingSlots = mutableListOf<View>()
    private var fastRetries = 0
    private var filterSize = -1
    private var structureDirty = true
    // A replacement can leave childCount unchanged. Do not replace SystemUI's hierarchy listener.
    private val childAttachment = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) {
            removeLabelWatcher(v)
            structureDirty = true
        }
    }

    @Suppress("UNCHECKED_CAST")
    private val ignored = HookBridge.getObjectFieldOrNull(container, "ignoredSlots") as? MutableList<String>

    private fun id(name: String) = container.resources.getIdentifier(name, "id", "com.android.systemui")

    private fun changed(): Boolean {
        if (children.size != container.childCount) return true
        for (i in children.indices) if (children[i] !== container.getChildAt(i)) return true
        return false
    }

    private val slotMethods = HashMap<Class<*>, java.lang.reflect.Method?>()
    private val subIdMethods = HashMap<Class<*>, java.lang.reflect.Method?>()
    private val subIdFields = HashMap<Class<*>, java.lang.reflect.Field?>()

    private fun slotOf(icon: View): String? =
        (HookBridge.getObjectFieldOrNull(icon, "slot") as? String)?.takeIf { it.isNotBlank() }
            ?: runCatching {
                val type = icon.javaClass
                if (!slotMethods.containsKey(type)) slotMethods[type] = HookBridge.findMethodOrNull(type, "getSlot")
                slotMethods[type]?.invoke(icon) as? String
            }.getOrNull()

    private fun subIdOf(icon: View): Int {
        val type = icon.javaClass
        if (!subIdMethods.containsKey(type)) {
            subIdMethods[type] = HookBridge.findMethodOrNull(type, "getSubId")
        }
        val fromMethod = runCatching { subIdMethods[type]?.invoke(icon) as? Int }.getOrNull()
        if (fromMethod != null) return fromMethod
        if (!subIdFields.containsKey(type)) {
            subIdFields[type] = HookBridge.findFieldOrNull(type, "subId")
        }
        return runCatching { subIdFields[type]?.getInt(icon) }.getOrNull() ?: -1
    }

    private fun attachLabelWatcher(icon: View) {
        if (mobileTypeSingleId == 0) return
        val tv = runCatching { icon.findViewById<View>(mobileTypeSingleId) as? TextView }.getOrNull() ?: return
        val initial = normalizeNativeNetworkLabel(NativeNetworkLabelStore.resolveNative(tv, tv.text))
        val watcher = MobileLabelWatcher(icon, tv, initial, ::subIdOf, onNativeNetworkLabel)
        tv.addTextChangedListener(watcher)
        labelWatchers[icon] = watcher
        if (initial != null && icon.isAttachedToWindow) {
            val subId = subIdOf(icon)
            if (subId >= 0) onNativeNetworkLabel(subId, initial)
        }
    }

    private fun removeLabelWatcher(icon: View) {
        val watcher = labelWatchers.remove(icon) ?: return
        runCatching { watcher.textView.removeTextChangedListener(watcher) }
    }

    private fun clearLabelWatchers() {
        for (watcher in labelWatchers.values) {
            runCatching { watcher.textView.removeTextChangedListener(watcher) }
        }
        labelWatchers.clear()
    }

    fun collectCurrentLabels(target: MutableMap<Int, String>) {
        for ((icon, watcher) in labelWatchers) {
            if (!icon.isAttachedToWindow) continue
            val current = normalizeNativeNetworkLabel(
                NativeNetworkLabelStore.resolveNative(watcher.textView, watcher.textView.text)
            )
            watcher.lastReported = current
            if (current != null) {
                val subId = subIdOf(icon)
                if (subId >= 0) target[subId] = current
            }
        }
    }

    private fun collect() {
        children.forEach { it.removeOnAttachStateChangeListener(childAttachment) }
        clearLabelWatchers()
        structureDirty = false
        for (i in masks.indices) masks[i].restore()
        masks.clear()
        children.clear()
        selected.clear()
        pendingSlots.clear()
        for (i in 0 until container.childCount) {
            val icon = container.getChildAt(i)
            children.add(icon)
            icon.addOnAttachStateChangeListener(childAttachment)
            val slot = slotOf(icon)
            val name = icon.javaClass.simpleName
            val isWifi = name == "ModernStatusBarWifiView" || (wifiId != 0 && icon.id == wifiId) || slot == "wifi"
            val isMobile = name == "ModernStatusBarMobileView" || (mobileId != 0 && icon.id == mobileId) || slot == "mobile"
            if (!isWifi && !isMobile) continue
            masks.add(IconMask(icon))
            if (isMobile) attachLabelWatcher(icon)
            if (slot.isNullOrBlank()) pendingSlots.add(icon) else selected.add(slot)
        }
        fastRetries = if (pendingSlots.isNotEmpty() && ignored != null) 3 else 0
    }

    private fun resolvePendingSlots() {
        if (fastRetries > 0) fastRetries--
        for (i in pendingSlots.lastIndex downTo 0) {
            val slot = slotOf(pendingSlots[i])
            if (slot.isNullOrBlank()) continue
            pendingSlots.removeAt(i)
            selected.add(slot)
        }
    }

    fun needsSync(): Boolean = structureDirty || container.childCount != children.size ||
        (fastRetries > 0 && pendingSlots.isNotEmpty()) ||
        (ignored != null && ignored.size != filterSize)

    /** Radio callbacks supply dot levels, never permission to draw a second set of icons. */
    fun sync() {
        val rebuilt = structureDirty || changed()
        if (rebuilt) collect()
        else if (ignored != null && pendingSlots.isNotEmpty()) resolvePendingSlots()
        for (i in masks.indices) masks[i].apply()
        val filter = ignored ?: return
        // QS and keyguard can reset ignoredSlots without replacing any child views.
        filterSize = filter.size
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
        filterSize = filter.size
        if (dirty) container.requestLayout()
    }

    fun restore() {
        children.forEach { it.removeOnAttachStateChangeListener(childAttachment) }
        clearLabelWatchers()
        structureDirty = true
        masks.forEach { it.restore() }
        masks.clear()
        children.clear()
        selected.clear()
        pendingSlots.clear()
        fastRetries = 0
        if (owned.isNotEmpty() && ignored?.removeAll(owned) == true) container.requestLayout()
        owned.clear()
    }

    private class MobileLabelWatcher(
        private val icon: View,
        val textView: TextView,
        var lastReported: String?,
        private val readSubId: (View) -> Int,
        private val onLabel: (Int, String?) -> Unit
    ) : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) {
            if (!icon.isAttachedToWindow) return
            val next = normalizeNativeNetworkLabel(NativeNetworkLabelStore.resolveNative(textView, s))
            if (!shouldReportNativeNetworkLabelChange(lastReported, next)) return
            val subId = readSubId(icon)
            if (subId < 0) return
            lastReported = next
            onLabel(subId, next)
        }
    }

    companion object {
        fun from(parent: ViewGroup, onNativeNetworkLabel: (Int, String?) -> Unit = { _, _ -> }): NetworkSlots? {
            val icons = HookBridge.getObjectFieldOrNull(parent, "mStatusIcon") as? ViewGroup
                ?: (0 until parent.childCount).map { parent.getChildAt(it) }
                    .firstOrNull { it.javaClass.simpleName == "MiuiStatusIconContainer" } as? ViewGroup
            return icons?.let { NetworkSlots(it, onNativeNetworkLabel) }
        }
    }
}
