package com.hyperlyric.status.combinedstatus.hook

import android.view.View
import com.hyperlyric.status.combinedstatus.model.CombinedStatusConfig
import com.hyperlyric.status.common.hook.HookBridge

/** One copy of system_icons is shared by the shade and keyguard during transitions. */
internal enum class BarLocation { PHONE, SHADE, LOCK, MIRROR }

internal class BarScene private constructor(val location: BarLocation, val header: View? = null) {
    fun enabled(battery: View, config: CombinedStatusConfig): Boolean {
        if (!config.enabled) return false
        if (HookBridge.getBooleanField(battery, "mToAod")) return config.active.onAod
        return when (location) {
            BarLocation.PHONE -> true
            BarLocation.LOCK -> config.active.onLock
            BarLocation.SHADE -> config.active.inShade
            BarLocation.MIRROR -> {
                // ControlCenterFakeStatusIcons.setStatusBarState forwards into its delegate.
                val delegate = HookBridge.getObjectFieldOrNull(header, "delegate")
                val state = HookBridge.getIntField(delegate, "mStatusBarState", -1)
                    .takeIf { it >= 0 } ?: HookBridge.getIntField(battery, "mStatusBarState")
                if (state == 1) config.active.onLock else config.active.inShade
            }
        }
    }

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
