package com.hyperlyric.status.common.systemui

import android.view.View
import android.view.ViewGroup
import com.hyperlyric.status.common.hook.HookBridge
import java.lang.ref.WeakReference

/** HyperOS moves the same notification strip between two frames on a live phone bar. */
internal class PhoneNotificationArea private constructor(host: ViewGroup, container: ViewGroup) {
    private val hostRef = WeakReference(host)
    private val containerRef = WeakReference(container)
    val area get() = hostRef.get()
    val icons get() = containerRef.get()

    companion object {
        // SystemUI main thread only. Never retain a detached bar or trust a cached orientation.
        private var cached: PhoneNotificationArea? = null
        private var normalId = 0
        private var fullscreenId = 0
        private var iconsId = 0

        fun resolve(bar: ViewGroup): PhoneNotificationArea? {
            if (normalId == 0 && fullscreenId == 0) {
                fun id(name: String) = bar.resources.getIdentifier(name, "id", "com.android.systemui")
                normalId = id("notification_icon_area")
                fullscreenId = id("fullscreen_notification_icon_area")
                iconsId = id("notificationIcons")
            }
            val previous = cached
            val icons = previous?.icons
            if (icons != null) {
                val actual = owner(icons, bar)
                if (actual != null) {
                    if (actual === previous.area) return previous
                    return PhoneNotificationArea(actual, icons).also { cached = it }
                }
            }

            // During unlock the field can still point to a different bar. Validate the entire
            // chain, and only search for named icons inside this bar's two notification frames.
            val inner = HookBridge.getObjectFieldOrNull(bar, "mNotificationIconAreaInner") as? ViewGroup
            val host = inner?.let { owner(it, bar) }
            val binding = if (host != null) {
                PhoneNotificationArea(host, inner.findGroup(iconsId) ?: inner)
            } else {
                fun inFrame(id: Int): PhoneNotificationArea? {
                    val frame = bar.findGroup(id) ?: return null
                    val strip = frame.findGroup(iconsId) ?: return null
                    return if (strip !== frame) PhoneNotificationArea(frame, strip) else null
                }
                inFrame(normalId) ?: inFrame(fullscreenId)
            }
            cached = binding
            return binding
        }

        private fun ViewGroup.findGroup(id: Int): ViewGroup? =
            if (id != 0) findViewById<View>(id) as? ViewGroup else null

        private fun owner(icons: ViewGroup, bar: ViewGroup): ViewGroup? =
            notificationHost(icons, bar, { it.parent as? ViewGroup }) {
                it.id != 0 && (it.id == normalId || it.id == fullscreenId)
            }
    }
}

/** A stale field, a detached strip or the frame itself is never a mask target. */
internal inline fun <T : Any> notificationHost(
    icons: T, bar: T, parent: (T) -> T?, isFrame: (T) -> Boolean
): T? {
    var current = parent(icons)
    var host: T? = null
    while (current != null && current !== bar) {
        if (host == null && isFrame(current)) host = current
        current = parent(current)
    }
    return if (current === bar) host else null
}
