package com.hyperlyric.status.common.systemui

import android.widget.TextView
import java.util.WeakHashMap

/**
 * Main-thread registry shared between StatusBarOrder's native network-label mapper and
 * CombinedStatus's NetworkSlots observer, ensuring RadioMonitor always reads the true
 * SystemUI network label (e.g. "5GA", "5G", "4G") even while a native TextView displays
 * custom mapped text.
 */
internal object NativeNetworkLabelStore {
    private class Entry(
        var nativeText: String,
        var appliedText: String
    )

    private val entries = WeakHashMap<TextView, Entry>()

    fun record(view: TextView, nativeText: String, appliedText: String) {
        val existing = entries[view]
        if (existing != null) {
            existing.nativeText = nativeText
            existing.appliedText = appliedText
        } else {
            entries[view] = Entry(nativeText, appliedText)
        }
    }

    fun clear(view: TextView) {
        entries.remove(view)
    }

    fun resolveNative(view: TextView, currentText: CharSequence?): CharSequence? {
        val entry = entries[view] ?: return currentText
        return if (currentText?.toString() == entry.appliedText) entry.nativeText else currentText
    }
}
