package com.hyperlyric.status.combinedstatus.hook

import android.view.View
import java.lang.ref.WeakReference
import com.hyperlyric.status.combinedstatus.model.CombinedStatusConfig
import com.hyperlyric.status.common.hook.HookBridge

/** One copy of system_icons is shared by the shade and keyguard during transitions. */
internal enum class BarLocation {
    PHONE, SHADE, LOCK, MIRROR;

    // A shared mirror must observe both sides, even when first measured on the native side.
    fun canBind(config: CombinedStatusConfig, toAod: Boolean): Boolean {
        if (this != MIRROR || toAod) return allows(config, toAod)
        return config.enabled && (config.active.inShade || config.active.onLock)
    }

    fun allows(config: CombinedStatusConfig, toAod: Boolean, mirrorOnLock: Boolean = false): Boolean {
        if (!config.enabled) return false
        if (toAod) return config.active.onAod
        return when (this) {
            PHONE -> true
            LOCK -> config.active.onLock
            SHADE -> config.active.inShade
            MIRROR -> if (mirrorOnLock) config.active.onLock else config.active.inShade
        }
    }

    fun frame(config: CombinedStatusConfig, toAod: Boolean, mirrorOnLock: Boolean, wasAllowed: Boolean): BarFrame = when {
        allows(config, toAod, mirrorOnLock) -> if (wasAllowed) BarFrame.DRAW else BarFrame.REQUEST_MERGE
        !canBind(config, toAod) -> BarFrame.DETACH
        wasAllowed -> BarFrame.RESTORE_NATIVE
        else -> BarFrame.KEEP_NATIVE
    }
}

internal enum class BarFrame { DRAW, REQUEST_MERGE, RESTORE_NATIVE, KEEP_NATIVE, DETACH }

internal class BarScene private constructor(val location: BarLocation, sourceHeader: View? = null) {
    private val headerRef = sourceHeader?.let { WeakReference(it) }
    val header: View? get() = headerRef?.get()

    // ControlCenterFakeStatusIcons forwards state to its delegate without necessarily measuring.
    // Cache fields, not the delegate: it can reference the entire header hierarchy.
    private val delegateField = if (location == BarLocation.MIRROR && sourceHeader != null) {
        HookBridge.findFieldOrNull(sourceHeader.javaClass, "delegate")
    } else null
    private val stateField = delegate()?.let { HookBridge.findFieldOrNull(it.javaClass, "mStatusBarState") }

    private fun delegate(): Any? {
        val view = header ?: return null
        return try { delegateField?.get(view) } catch (_: Throwable) { null }
    }

    fun tracksMirrorSide(config: CombinedStatusConfig): Boolean =
        location == BarLocation.MIRROR && config.active.inShade != config.active.onLock

    fun mirrorOnLock(battery: View, config: CombinedStatusConfig, toAod: Boolean): Boolean {
        if (toAod || !tracksMirrorSide(config)) return false
        val target = delegate()
        val state = if (target == null) -1 else try {
            stateField?.getInt(target) ?: HookBridge.getIntField(target, "mStatusBarState", -1)
        } catch (_: Throwable) { -1 }
        return (if (state >= 0) state else HookBridge.getIntField(battery, "mStatusBarState")) == 1
    }

    fun enabled(battery: View, config: CombinedStatusConfig, toAod: Boolean): Boolean =
        location.allows(config, toAod, mirrorOnLock(battery, config, toAod))

    companion object {
        fun resolve(battery: View): BarScene? {
            var node = battery.parent as? View
            while (node != null) {
                when (node.javaClass.simpleName) {
                    "MiuiPhoneStatusBarView", "PhoneStatusBarView" -> return BarScene(BarLocation.PHONE)
                    "MiuiKeyguardStatusBarView", "KeyguardStatusBarView" -> return BarScene(BarLocation.LOCK, node)
                    "ControlCenterFakeStatusIcons" -> return BarScene(BarLocation.MIRROR, node)
                    "ControlCenterStatusBarIcon", "MiuiQSHeaderView", "ControlCenterHeaderView",
                    "MiuiNotificationShadeHeader", "ShadeHeaderView", "ShadeHeaderContainer" -> return BarScene(BarLocation.SHADE, node)
                }
                node = node.parent as? View
            }
            // HyperOS may reparent the battery group for an animation. Tags are set at inflation.
            return when (HookBridge.getIntField(battery, "mLayoutFromTag", -1)) {
                1 -> BarScene(BarLocation.LOCK)
                5 -> BarScene(BarLocation.MIRROR)
                6 -> BarScene(BarLocation.SHADE)
                else -> null
            }
        }
    }
}
