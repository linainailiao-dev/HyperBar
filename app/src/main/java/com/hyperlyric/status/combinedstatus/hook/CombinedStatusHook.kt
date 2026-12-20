package com.hyperlyric.status.combinedstatus.hook

import android.content.Context
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import com.hyperlyric.status.combinedstatus.data.RadioMonitor
import com.hyperlyric.status.combinedstatus.data.CapsuleClock
import com.hyperlyric.status.combinedstatus.data.CapsuleTimes
import com.hyperlyric.status.combinedstatus.model.CombinedStatusConfig
import com.hyperlyric.status.combinedstatus.model.CombinedStyle
import com.hyperlyric.status.combinedstatus.model.RadioState
import com.hyperlyric.status.common.hook.HookBridge
import com.hyperlyric.status.common.systemui.DarkAreaResolver
import com.hyperlyric.status.common.systemui.Ios26SplitParts
import com.hyperlyric.status.common.model.NetworkLabelMapping
import java.util.WeakHashMap

/** Notify the left clock only when the first replacement appears or the last one leaves. */
internal class PhoneClockHosts<T>(private val changed: (Boolean) -> Unit) {
    private val hosts = mutableSetOf<T>()

    fun update(host: T, visible: Boolean) {
        val wasVisible = hosts.isNotEmpty()
        if (visible) hosts.add(host) else hosts.remove(host)
        if (wasVisible != hosts.isNotEmpty()) changed(!wasVisible)
    }

    fun clear() {
        if (hosts.isEmpty()) return
        hosts.clear()
        changed(false)
    }
}

/** Main-thread only. No global View hooks. Unsupported layouts keep their original icons. */
internal class CombinedStatusHook(
    private val changed: () -> Unit,
    onPhoneClockChanged: (Boolean) -> Unit
) {
    private val phoneClocks = PhoneClockHosts<BatteryHost>(onPhoneClockChanged)

    fun setPhoneClock(host: BatteryHost, visible: Boolean) {
        phoneClocks.update(host, visible)
    }

    private val bindings = mutableMapOf<ViewGroup, BatteryHost>()
    // Order may install its clip before the first successful battery measure.
    private val orderHidden = WeakHashMap<ViewGroup, Boolean>()
    private val seen = WeakHashMap<ViewGroup, Boolean>()
    private val rejected = WeakHashMap<ViewGroup, Boolean>()
    private val setMeasured by lazy {
        HookBridge.findMethodOrNull(View::class.java, "setMeasuredDimension", Integer.TYPE, Integer.TYPE)
    }
    private var isInAreasMethod: java.lang.reflect.Method? = null
    private var clock: CapsuleClock? = null
    private val emptyTimes = CapsuleTimes()
    val times get() = clock?.times ?: emptyTimes
    private var monitor: RadioMonitor? = null
    private var installed = false
    internal val needsInstallRetry get() = config.enabled && !installed
    private var screenInteractive = true
    val isInteractive get() = screenInteractive
    var config = CombinedStatusConfig(); private set
    private var rawRadio = RadioState()
    var networkLabelMapping = NetworkLabelMapping(); private set
    var radio = RadioState(); private set
    var tint = 0; private set
    var islandShowing = false; private set
    val islandRect = Rect()
    var summary = "未开启"; private set
    var onSplitPartsUpdated: (() -> Unit)? = null
    var ios26SplitEnabled: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (!installed) return
            bindings.values.toList().forEach { it.onSplitModeChanged() }
            if (config.enabled) {
                invalidateVisible()
                requestKnownLayouts()
            }
        }
    var suppressIslandAvoidance: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (!config.enabled || !installed) return
            bindings.values.toList().forEach { it.onIslandUpdated() }
            requestKnownLayouts()
        }

    fun getIos26SplitParts(batteryContainer: ViewGroup): Ios26SplitParts? {
        if (!config.enabled || !installed || !ios26SplitEnabled) return null
        for ((battery, host) in bindings) {
            if (battery.parent === batteryContainer) return host.getSplitParts()
        }
        return null
    }

    private val hooks = HookBridge.Hooks()

    // Stage 1 must not hook battery lifecycle methods. Discover copies already inflated at unlock
    // once on enable; later copies enter via their own onMeasure.
    private fun discover(view: View, cls: Class<*>) {
        if (view !is ViewGroup) return
        if (cls.isInstance(view)) {
            seen[view] = true
            return
        }
        for (i in 0 until view.childCount) discover(view.getChildAt(i), cls)
    }

    private fun activate(context: Context, loader: ClassLoader) {
        val cls = HookBridge.findClassOrNull("com.android.systemui.statusbar.views.MiuiBatteryMeterView", loader) ?: return
        val method = HookBridge.findMethodOrNull(cls, "onMeasure", Integer.TYPE, Integer.TYPE) ?: return
        if (method.declaringClass != cls || setMeasured == null) return
        isInAreasMethod = DarkAreaResolver.find(
            HookBridge.findClassOrNull("com.android.systemui.plugins.DarkIconDispatcher", loader), "isInAreas"
        )
        installed = HookBridge.hookAfter(cls, "onMeasure", Integer.TYPE, Integer.TYPE) { target, args ->
            val view = target as? ViewGroup ?: return@hookAfter
            if (!config.enabled || !view.isAttachedToWindow || rejected.containsKey(view)) return@hookAfter
            try {
                val current = bindings[view]
                if (current == null) seen[view] = true
                if (current != null && !current.canBind()) {
                    detach(view)
                    return@hookAfter
                }
                val binding = current ?: bind(view) ?: return@hookAfter
                binding.afterMeasure(args[0] as Int, args[1] as Int)
            } catch (error: Throwable) { fail(view, error) }
        }
        if (installed) {
            runCatching { WindowInspector.getGlobalWindowViews().forEach { discover(it, cls) } }
            hookBatteryTintUpdates(cls)
            hookBatteryLifecycleUpdates(cls)
            clock = CapsuleClock(context, needsSeconds = {
                screenInteractive && config.showSeconds && bindings.values.any { it.needsSeconds() }
            }) { invalidateVisible(clockChanged = true) }
            monitor = RadioMonitor(context) { next ->
                rawRadio = next
                publishMappedRadio()
            }
        }
    }

    private fun hookBatteryLifecycleUpdates(batteryCls: Class<*>) {
        // HyperOS 4 triggers a Charging Super Island on plug-in (`updateIslandChanged(true, ...)`),
        // setting `mIsAddBatteryIsland = true` and hiding MiuiBatteryMeterView with INVISIBLE + Folme.
        // Hook charge state, battery level, and battery-island transitions so BatteryHost preserves
        // masks during the transient island and reliably re-measures/recovers when it ends.
        if (HookBridge.findMethodOrNull(
                batteryCls, "updateIslandChanged",
                java.lang.Boolean.TYPE, java.lang.Boolean.TYPE
            )?.declaringClass == batteryCls
        ) {
            HookBridge.hookAfter(
                batteryCls, "updateIslandChanged",
                java.lang.Boolean.TYPE, java.lang.Boolean.TYPE
            ) { target, _ ->
                val view = target as? ViewGroup ?: return@hookAfter
                if (config.enabled) bindings[view]?.onNativeBatteryIslandChanged()
            }
        }
        if (HookBridge.findMethodOrNull(
                batteryCls, "onChargeStateChanged",
                java.lang.Boolean.TYPE, java.lang.Boolean.TYPE
            )?.declaringClass == batteryCls
        ) {
            HookBridge.hookAfter(
                batteryCls, "onChargeStateChanged",
                java.lang.Boolean.TYPE, java.lang.Boolean.TYPE
            ) { target, _ ->
                val view = target as? ViewGroup ?: return@hookAfter
                if (config.enabled) bindings[view]?.onNativeChargeStateChanged()
            }
        }
        if (HookBridge.findMethodOrNull(
                batteryCls, "onBatteryLevelChanged",
                Integer.TYPE, java.lang.Boolean.TYPE, java.lang.Boolean.TYPE
            )?.declaringClass == batteryCls
        ) {
            HookBridge.hookAfter(
                batteryCls, "onBatteryLevelChanged",
                Integer.TYPE, java.lang.Boolean.TYPE, java.lang.Boolean.TYPE
            ) { target, _ ->
                val view = target as? ViewGroup ?: return@hookAfter
                if (config.enabled) bindings[view]?.onNativeChargeStateChanged()
            }
        }
    }

    private fun hookBatteryTintUpdates(batteryCls: Class<*>) {
        // HyperOS 4 routes Phone bar, Control Center, FakeStatusIcons, Notification Shade, and Lockscreen
        // battery tint updates through MiuiBatteryMeterView.onDarkChangedInternal().
        val hookedInternal = HookBridge.findMethodOrNull(batteryCls, "onDarkChangedInternal")
            ?.takeIf { it.declaringClass == batteryCls }
            ?.let {
                HookBridge.hookAfter(batteryCls, "onDarkChangedInternal") { target, _ ->
                    val view = target as? ViewGroup ?: return@hookAfter
                    if (config.enabled) bindings[view]?.onNativeTintChanged()
                }
            } == true
        if (!hookedInternal) {
            if (HookBridge.findMethodOrNull(
                    batteryCls, "onLightDarkTintChanged",
                    Integer.TYPE, Integer.TYPE, java.lang.Boolean.TYPE
                )?.declaringClass == batteryCls
            ) {
                HookBridge.hookAfter(
                    batteryCls, "onLightDarkTintChanged",
                    Integer.TYPE, Integer.TYPE, java.lang.Boolean.TYPE
                ) { target, _ ->
                    val view = target as? ViewGroup ?: return@hookAfter
                    if (config.enabled) bindings[view]?.onNativeTintChanged()
                }
            }
            if (HookBridge.findMethodOrNull(
                    batteryCls, "onDarkChanged",
                    ArrayList::class.java, java.lang.Float.TYPE, Integer.TYPE
                )?.declaringClass == batteryCls
            ) {
                HookBridge.hookAfter(
                    batteryCls, "onDarkChanged",
                    ArrayList::class.java, java.lang.Float.TYPE, Integer.TYPE
                ) { target, _ ->
                    val view = target as? ViewGroup ?: return@hookAfter
                    if (config.enabled) bindings[view]?.onNativeTintChanged()
                }
            }
        }
    }

    fun isInDarkAreas(areas: Collection<*>, view: View): Boolean {
        val m = isInAreasMethod ?: return true
        return runCatching {
            val compatible = if (areas is ArrayList<*> || m.parameterTypes[0].isInstance(areas)) areas else ArrayList(areas)
            (m.invoke(null, compatible, view) as? Boolean) ?: true
        }.getOrDefault(true)
    }

    fun attachToStatusBar(bar: ViewGroup) {
        if (!config.enabled || !installed) return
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
        if (!scene.location.canBind(config, HookBridge.getBooleanField(battery, "mToAod"))) return null
        val slots = NetworkSlots.from(parent, ::syncNativeNetworkLabels) ?: return null
        return BatteryHost(battery, scene, slots, this, orderVisible = battery !in orderHidden)
            .also { bindings[battery] = it }
    }

    fun onOrderVisibilityChanged(view: View, visible: Boolean) {
        if (view !is ViewGroup) return
        if (visible) {
            if (orderHidden.remove(view) == null) return
        } else if (orderHidden.put(view, true) != null) return
        bindings[view]?.onOrderVisibilityChanged(visible)
    }

    fun syncSeconds() {
        clock?.syncSeconds()
    }

    internal fun syncNativeNetworkLabels() {
        if (!config.enabled) return
        val activeMonitor = monitor ?: return
        val labels = HashMap<Int, String>()
        bindings.values.toList().forEach { it.collectNativeNetworkLabels(labels) }
        activeMonitor.replaceNativeLabels(labels)
    }

    fun updateNetworkLabelMapping(next: NetworkLabelMapping) {
        if (networkLabelMapping == next) return
        networkLabelMapping = next
        if (!config.enabled || !installed) return
        publishMappedRadio()
    }

    private fun applyNetworkLabelMapping(source: RadioState): RadioState {
        if (networkLabelMapping.isEmpty) return source
        val mapped = networkLabelMapping.map(source.network)
        return if (mapped == source.network) source else source.copy(network = mapped)
    }

    private fun publishMappedRadio() {
        val next = applyNetworkLabelMapping(rawRadio)
        val prev = radio
        if (next == prev) return
        val wifiPresenceChanged = (prev.wifi != null) != (next.wifi != null)
        val networkLabelChanged = prev.network != next.network
        radio = next
        if (config.enabled && config.style == CombinedStyle.IOS26 &&
            (wifiPresenceChanged || (networkLabelChanged && next.wifi == null && config.active.showNetworkLabel))
        ) {
            bindings.values.toList().forEach { it.onNetworkSlotVisibilityChanged() }
        }
        invalidateVisible()
    }

    fun setScreenInteractive(interactive: Boolean) {
        if (screenInteractive == interactive) return
        screenInteractive = interactive
        syncSeconds()
        if (installed && (interactive || config.active.onAod)) requestKnownLayouts()
        syncMonitor()
        invalidateVisible()
    }

    private fun syncMonitor() {
        if (installed && config.enabled && (screenInteractive || config.active.onAod)) {
            val activeMonitor = monitor ?: return
            if (activeMonitor.start(rawRadio)) syncNativeNetworkLabels()
        } else {
            monitor?.stop()
        }
    }

    private fun invalidateVisible(clockChanged: Boolean = false) {
        if (!config.enabled || (!screenInteractive && !config.active.onAod)) return
        for ((view, host) in bindings) {
            if (clockChanged && !host.needsClockUpdate()) continue
            if ((screenInteractive && view.isShown && view.windowVisibility == View.VISIBLE) ||
                (config.active.onAod && host.isToAod())
            ) {
                view.invalidate()
            }
        }
    }

    fun update(context: Context, loader: ClassLoader, next: CombinedStatusConfig) {
        if (next == config && !needsInstallRetry) return
        config = next
        if (needsInstallRetry) {
            try {
                hooks.installChecked {
                    activate(context, loader)
                    installed
                }
            } catch (failure: Throwable) {
                installed = false
                HookBridge.logError("CombinedStatus activation", failure)
            }
        }
        syncMonitor()
        clock?.setActive(installed && next.enabled && next.showTime)
        if (!next.enabled || !installed) {
            rawRadio = RadioState()
            radio = RadioState()
            bindings.keys.toList().forEach { detach(it) }
            hooks.clear()
            installed = false
            monitor = null
            clock = null
            phoneClocks.clear()
            seen.clear()
            rejected.clear()
            report(if (next.enabled) "未识别电池布局，保留系统图标" else "未开启")
            return
        }
        bindings.keys.toList().forEach { if (bindings[it]?.canBind() == false) detach(it) }
        if (bindings.isEmpty()) report("等待系统电池视图")
        bindings.values.toList().forEach { it.syncPhoneClock() }
        invalidateVisible()
        requestKnownLayouts()
    }

    private fun requestKnownLayouts() {
        seen.keys.toList().forEach { if (it.isAttachedToWindow) it.requestLayout() }
    }

    fun onTint(color: Int) {
        if (tint == color) return
        tint = color
        invalidateVisible()
    }

    fun onIslandUpdated(showing: Boolean, rect: Rect) {
        if (islandShowing == showing && islandRect == rect) return
        islandShowing = showing
        islandRect.set(rect)
        if (!config.enabled || !installed) return
        bindings.values.toList().forEach { it.onIslandUpdated() }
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
