package com.hyperlyric.status.combinedstatus.hook

import android.content.Context
import android.view.View
import android.view.ViewGroup
import com.hyperlyric.status.combinedstatus.data.RadioMonitor
import com.hyperlyric.status.combinedstatus.data.CapsuleClock
import com.hyperlyric.status.combinedstatus.model.CombinedStatusConfig
import com.hyperlyric.status.combinedstatus.model.RadioState
import com.hyperlyric.status.common.hook.HookBridge
import java.util.WeakHashMap

/** Main-thread only. No global View hooks. Unsupported layouts keep their original icons. */
internal class CombinedStatusHook(
    private val changed: () -> Unit,
    private val onPhoneClockChanged: (Boolean) -> Unit
) {
    private val phoneClocks = mutableSetOf<BatteryHost>()

    fun setPhoneClock(host: BatteryHost, visible: Boolean) {
        val wasVisible = phoneClocks.isNotEmpty()
        if (visible) phoneClocks.add(host) else phoneClocks.remove(host)
        if (wasVisible != phoneClocks.isNotEmpty()) onPhoneClockChanged(!wasVisible)
    }

    private val bindings = mutableMapOf<ViewGroup, BatteryHost>()
    private val seen = WeakHashMap<ViewGroup, Boolean>()
    private val rejected = WeakHashMap<ViewGroup, Boolean>()
    private val setMeasured by lazy {
        HookBridge.findMethodOrNull(View::class.java, "setMeasuredDimension", Integer.TYPE, Integer.TYPE)
    }
    private var clock: CapsuleClock? = null
    val time: String get() = clock?.text.orEmpty()
    private var monitor: RadioMonitor? = null
    private var installed = false
    private var screenInteractive = true
    var config = CombinedStatusConfig(); private set
    var radio = RadioState(); private set
    var tint = 0; private set
    var summary = "未开启"; private set

    /** Capture pre-inflated keyguard and shade copies before unlock. No layout or IPC during boot. */
    fun installCapture(loader: ClassLoader) {
        val cls = HookBridge.findClassOrNull("com.android.systemui.statusbar.views.MiuiBatteryMeterView", loader) ?: return
        if (HookBridge.findMethodOrNull(cls, "onAttachedToWindow")?.declaringClass != cls) return
        HookBridge.hookAfter(cls, "onAttachedToWindow") { target, _ ->
            val battery = target as? ViewGroup ?: return@hookAfter
            seen[battery] = true
            if (installed && config.enabled) battery.post {
                if (config.enabled && battery.isAttachedToWindow) battery.requestLayout()
            }
        }
    }

    fun activate(context: Context, loader: ClassLoader) {
        val cls = HookBridge.findClassOrNull("com.android.systemui.statusbar.views.MiuiBatteryMeterView", loader) ?: return
        val method = HookBridge.findMethodOrNull(cls, "onMeasure", Integer.TYPE, Integer.TYPE) ?: return
        if (method.declaringClass != cls || setMeasured == null) return
        installed = HookBridge.hookAfter(cls, "onMeasure", Integer.TYPE, Integer.TYPE) { target, args ->
            val view = target as? ViewGroup ?: return@hookAfter
            seen[view] = true
            if (!config.enabled || !view.isAttachedToWindow || rejected.containsKey(view)) return@hookAfter
            try {
                val binding = bindings[view] ?: bind(view) ?: return@hookAfter
                binding.afterMeasure(args[0] as Int, args[1] as Int)
            } catch (error: Throwable) { fail(view, error) }
        }
        if (installed) clock = CapsuleClock(context) { invalidateVisible() }
        if (installed) monitor = RadioMonitor(context) { next ->
            radio = next
            invalidateVisible()
        }
    }

    fun attachToStatusBar(bar: ViewGroup) {
        val id = bar.resources.getIdentifier("battery", "id", "com.android.systemui")
        val view = if (id != 0) bar.findViewById<ViewGroup>(id) else null
        if (view != null) {
            seen[view] = true
            if (config.enabled) view.requestLayout()
        }
    }

    private fun bind(battery: ViewGroup): BatteryHost? {
        val parent = battery.parent as? ViewGroup ?: return null
        if (parent.javaClass.simpleName != "MiuiStatusBatteryContainer") return null
        val scene = BarScene.resolve(battery) ?: return null
        val slots = NetworkSlots.from(parent) ?: return null
        return BatteryHost(battery, scene, slots, this).also { bindings[battery] = it }
    }

    fun setScreenInteractive(interactive: Boolean) {
        if (screenInteractive == interactive) return
        screenInteractive = interactive
        syncMonitor()
        invalidateVisible()
    }

    private fun syncMonitor() {
        if (installed && config.enabled && (screenInteractive || config.active.onAod)) {
            monitor?.start(radio)
        } else {
            monitor?.stop()
        }
    }

    private fun invalidateVisible() {
        if (!config.enabled || (!screenInteractive && !config.active.onAod)) return
        for ((view, host) in bindings) {
            if ((screenInteractive && view.isShown && view.windowVisibility == View.VISIBLE) ||
                (config.active.onAod && host.isToAod())
            ) {
                view.invalidate()
            }
        }
    }

    fun update(next: CombinedStatusConfig) {
        if (next == config) return
        config = next
        syncMonitor()
        clock?.setActive(next.enabled && next.showTime, next.enabled && next.showSeconds)
        if (!next.enabled || !installed) {
            radio = RadioState()
            bindings.keys.toList().forEach { detach(it) }
            rejected.clear()
            report(if (next.enabled) "未识别电池布局，保留系统图标" else "未开启")
            return
        }
        if (bindings.isEmpty()) report("等待系统电池视图")
        bindings.values.toList().forEach { it.syncPhoneClock() }
        invalidateVisible()
        seen.keys.toList().forEach { if (it.isAttachedToWindow) it.requestLayout() }
    }

    fun onTint(color: Int) {
        if (tint == color) return
        tint = color
        invalidateVisible()
    }

    fun setSize(view: View, width: Int, height: Int) {
        setMeasured?.invoke(view, width, height)
    }

    fun report(message: String) {
        if (summary == message) return
        summary = message
        changed()
    }

    fun detach(view: ViewGroup) {
        bindings.remove(view)?.dispose()
    }

    fun fail(view: ViewGroup, error: Throwable) {
        rejected[view] = true
        runCatching { detach(view) }
        HookBridge.logError("CombinedStatus battery host", error)
        report("此布局无法合并，已恢复系统图标")
    }
}
