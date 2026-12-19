package com.hyperlyric.status.customclock.hook

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.TextView
import com.hyperlyric.status.common.hook.HookBridge
import com.hyperlyric.status.common.systemui.StatusBarClockSecondsHook
import com.hyperlyric.status.customclock.model.ClockAnchor
import com.hyperlyric.status.customclock.model.ClockReadings
import com.hyperlyric.status.customclock.model.CompiledClockConfig
import com.hyperlyric.status.customclock.model.CustomClockCompiler
import com.hyperlyric.status.customclock.model.CustomClockConfig
import com.hyperlyric.status.customclock.monitor.ClockMonitor
import com.hyperlyric.status.customclock.renderer.CustomClockDrawable
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.WeakHashMap

/**
 * Renders blueprint-authored [CustomClockConfig] directly inside HyperOS 4 status bar [MiuiClock]
 * views without injecting extra sibling views into SystemUI's layout hierarchy.
 *
 * - Zero hooks, timers, or receivers when disabled.
 * - Minute-aligned timer unless a connected time node uses seconds (`s`).
 * - Stops all ticks and battery listeners while the screen is off.
 */
internal class CustomClockHook(
    private val onClockLayoutChanged: () -> Unit = {},
    private val nowProvider: () -> Long = System::currentTimeMillis
) {
    private class TrackedClock(
        val originalLpWidth: Int,
        val originalMinWidth: Int,
        val originalMaxWidth: Int,
        val originalWillNotDraw: Boolean,
        val drawable: CustomClockDrawable,
        val attachListener: View.OnAttachStateChangeListener
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val hooks = HookBridge.Hooks()
    private val tracked = WeakHashMap<TextView, TrackedClock>()
    private val shadeClocks = WeakHashMap<TextView, ShadeClockBridge>()
    private var bigTimeId = 0
    private val tickRunnable = Runnable { refreshVisibleClocks() }

    private var config: CustomClockConfig = CustomClockConfig()
    private var compiled: CompiledClockConfig = CompiledClockConfig(ClockAnchor.LEFT, 72f, 1f, emptyList())
    private var installed = false
    private var screenInteractive = true
    private var isCharging = false
    private var lastTintColor: Int? = null
    private var tickScheduled = false
    private val monitor = ClockMonitor(::onClockReadings)

    private var clockClass: Class<*>? = null
    private var updateTimeMethod: Method? = null
    private var clockModeField: Field? = null
    private var controllerField: Field? = null
    private var demoModeField: Field? = null
    private var controllerFieldsResolved = false
    private var idsResolved = false
    private var clockId = 0
    private var keyguardClockId = 0

    internal val hooked: Boolean get() = installed
    internal val needsInstallRetry: Boolean get() = config.enabled && !installed

    private inline fun runOnMain(crossinline block: () -> Unit) {
        if (Looper.myLooper() === Looper.getMainLooper()) block() else mainHandler.post { block() }
    }

    fun update(context: Context, loader: ClassLoader, next: CustomClockConfig) {
        val appCtx = context.applicationContext ?: context
        runOnMain {
            val prevEnabled = config.enabled
            config = next
            compiled = CustomClockCompiler.compile(next.graph, isCharging)
            if (!next.enabled) {
                cancelTick()
                monitor.stop()
                releaseShadeClocks()
                hooks.clear()
                installed = false
                restoreAllClocks()
                return@runOnMain
            }
            if (!installed) {
                installed = hooks.installChecked { installHooks(loader) }
                if (!installed) return@runOnMain
            }
            syncMonitor(appCtx)
            if (!prevEnabled) discoverAttachedClocks()
            applyConfigToTracked()
            refreshVisibleClocks()
        }
    }

    fun attachToStatusBar(bar: ViewGroup) {
        runOnMain {
            if (!config.enabled || !installed || !bar.isAttachedToWindow) return@runOnMain
            val cls = clockClass ?: return@runOnMain
            scanViewTree(bar, cls)
            applyConfigToTracked()
            refreshVisibleClocks()
        }
    }

    fun onTintChanged(tintArgb: Int) {
        runOnMain {
            if (lastTintColor == tintArgb) return@runOnMain
            lastTintColor = tintArgb
            if (!config.enabled || !installed) return@runOnMain
            for ((view, entry) in tracked.entries) {
                entry.drawable.systemTintColor = tintArgb
                view.invalidate()
            }
        }
    }

    fun setScreenInteractive(context: Context?, interactive: Boolean) {
        val appCtx = context?.applicationContext ?: context
        runOnMain {
            if (screenInteractive == interactive) return@runOnMain
            screenInteractive = interactive
            if (!config.enabled || !installed) return@runOnMain
            if (interactive) {
                (appCtx ?: tracked.keys.firstOrNull()?.context)?.let { syncMonitor(it) }
                applyConfigToTracked()
                refreshVisibleClocks()
            } else {
                cancelTick()
                monitor.stop()
            }
        }
    }

    fun onUserPresent() {
        runOnMain {
            if (config.enabled && installed && screenInteractive) refreshVisibleClocks()
        }
    }

    fun onClockVisibilityChanged(view: TextView) {
        if (!installed || !config.enabled || !screenInteractive || !isTargetClock(view)) return
        if (view.visibility != View.VISIBLE || !view.isShown) return
        val now = nowProvider()
        val old = tracked[view]
        if (old == null) {
            track(view)
            onClockLayoutChanged()
        } else if (applyEntryLayout(view, old, now)) {
            onClockLayoutChanged()
        }
        view.invalidate()
        if (!tickScheduled) scheduleNextTick(now)
    }

    internal fun reset() {
        cancelTick()
        monitor.stop()
        releaseShadeClocks()
        bigTimeId = 0
        tracked.clear()
        hooks.clear()
        config = CustomClockConfig()
        compiled = CompiledClockConfig(ClockAnchor.LEFT, 72f, 1f, emptyList())
        installed = false
        screenInteractive = true
        isCharging = false
        lastTintColor = null
        clockClass = null
        updateTimeMethod = null
        clockModeField = null
        controllerField = null
        demoModeField = null
        controllerFieldsResolved = false
        idsResolved = false
        clockId = 0
        keyguardClockId = 0
    }

    private fun installHooks(loader: ClassLoader): Boolean {
        val cls = clockClass ?: HookBridge.findClassOrNull(CLS_MIUI_CLOCK, loader)?.also { clockClass = it }
            ?: return false
        updateTimeMethod = HookBridge.findMethodOrNull(cls, "updateTime")
        clockModeField = HookBridge.findFieldOrNull(cls, "mClockMode")
        controllerField = HookBridge.findFieldOrNull(cls, "mMiuiStatusBarClockController")

        val onDrawOwner = HookBridge.findMethodOrNull(cls, "onDraw", Canvas::class.java)?.declaringClass
            ?: TextView::class.java

        val okDraw = HookBridge.hookBeforeSkip(onDrawOwner, "onDraw", Canvas::class.java) { thisObj, args ->
            if (!config.enabled || !cls.isInstance(thisObj)) return@hookBeforeSkip false
            val view = thisObj as? TextView ?: return@hookBeforeSkip false
            if (!view.isAttachedToWindow || isDemoMode(view) || compiled.layers.isEmpty()) {
                return@hookBeforeSkip false
            }
            val canvas = args.firstOrNull() as? Canvas ?: return@hookBeforeSkip false
            val entry = tracked[view]
            if (entry != null) {
                drawBlueprint(view, entry, canvas)
            } else {
                // During collapse the header may still own the last few frames.
                val bridge = shadeBridge(view) ?: return@hookBeforeSkip false
                val phone = bridge.transitioningClock() ?: return@hookBeforeSkip false
                val source = tracked[phone] ?: return@hookBeforeSkip false
                if (!screenInteractive || !phone.isAttachedToWindow || phone.visibility == View.GONE ||
                    isDemoMode(phone)) return@hookBeforeSkip false
                bridge.draw(canvas) { transition -> drawBlueprint(phone, source, canvas, transition) }
            }
            true
        }
        if (!okDraw) return false

        if (HookBridge.findMethodOrNull(cls, "updateClockVisibility")?.declaringClass == cls) {
            HookBridge.hookAfter(cls, "updateClockVisibility") { target, _ ->
                val view = target as? TextView ?: return@hookAfter
                if (Looper.myLooper() === Looper.getMainLooper()) onClockVisibilityChanged(view)
            }
        }

        if (updateTimeMethod?.declaringClass == cls) {
            HookBridge.hookAfter(cls, "updateTime") { thisObj, _ ->
                if (!config.enabled) return@hookAfter
                val view = thisObj as? TextView ?: return@hookAfter
                if (Looper.myLooper() !== Looper.getMainLooper()) return@hookAfter
                if (isTargetClock(view)) {
                    val nowMs = nowProvider()
                    val entry = tracked[view] ?: track(view)
                    if (applyEntryLayout(view, entry, nowMs)) onClockLayoutChanged()
                    view.invalidate()
                    if (screenInteractive) scheduleNextTick(nowMs)
                } else {
                    shadeBridge(view)
                }
            }
        }
        return true
    }

    private fun shadeBridge(view: TextView): ShadeClockBridge? {
        if (view.id <= 0 || !view.isAttachedToWindow) return null
        ensureIds(view)
        if (view.id != bigTimeId) return null
        shadeClocks[view]?.let { return it }
        val mode = clockModeField?.let { runCatching { it.getInt(view) }.getOrNull() } ?: return null
        if (!StatusBarClockSecondsHook.isNotificationClock(
                view.id, bigTimeId, 0, mode, view.parent?.javaClass?.name
            )
        ) return null
        return ShadeClockBridge(view, ::phoneClockForHeader).also { shadeClocks[view] = it }
    }

    private fun phoneClockForHeader(header: TextView): TextView? {
        if (!screenInteractive || !config.enabled || compiled.layers.isEmpty()) return null
        for (clock in tracked.keys) {
            if (clock.id == clockId && clockId > 0 && clock.isAttachedToWindow &&
                clock.display?.displayId == header.display?.displayId && clock.visibility != View.GONE
            ) return clock
        }
        return null
    }

    private fun releaseShadeClocks() {
        for (bridge in shadeClocks.values) bridge.dispose()
        shadeClocks.clear()
    }

    private fun drawBlueprint(
        view: TextView, entry: TrackedClock, canvas: Canvas,
        transition: CustomClockDrawable.Transition? = null
    ) {
        entry.drawable.systemTintColor = resolveTint(view)
        entry.drawable.drawInto(
            canvas, 0f, 0f, view.width.toFloat(), view.height.toFloat(), nowProvider(), transition
        )
    }

    private fun discoverAttachedClocks() {
        val cls = clockClass ?: return
        runCatching {
            for (root in WindowInspector.getGlobalWindowViews()) {
                scanViewTree(root, cls)
            }
        }
    }

    private fun scanViewTree(view: View, cls: Class<*>) {
        if (cls.isInstance(view) && view is TextView) {
            if (isTargetClock(view)) track(view) else shadeBridge(view)
            return
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                view.getChildAt(i)?.let { scanViewTree(it, cls) }
            }
        }
    }

    private fun track(view: TextView): TrackedClock {
        tracked[view]?.let { return it }
        val lpW = view.layoutParams?.width ?: ViewGroup.LayoutParams.WRAP_CONTENT
        val drawable = CustomClockDrawable().apply {
            density = view.resources.displayMetrics.density
            systemTintColor = resolveTint(view)
            config = compiled
            readings = monitor.readings
            nowMsProvider = nowProvider
        }
        val weak = WeakReference(view)
        val listener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                if (config.enabled && installed && screenInteractive) refreshVisibleClocks()
            }

            override fun onViewDetachedFromWindow(v: View) {
                val target = weak.get() ?: return
                val existing = tracked.remove(target) ?: return
                target.removeOnAttachStateChangeListener(existing.attachListener)
                if (config.enabled && installed) scheduleNextTick(nowProvider())
            }
        }
        view.addOnAttachStateChangeListener(listener)
        val entry = TrackedClock(
            originalLpWidth = lpW,
            originalMinWidth = view.minWidth,
            originalMaxWidth = view.maxWidth,
            originalWillNotDraw = view.willNotDraw(),
            drawable = drawable,
            attachListener = listener
        )
        view.setWillNotDraw(false)
        tracked[view] = entry
        applyEntryLayout(view, entry)
        return entry
    }

    private fun applyConfigToTracked() {
        var layoutChanged = false
        for ((view, entry) in tracked.entries.toList()) {
            if (!view.isAttachedToWindow) {
                tracked.remove(view)
                view.removeOnAttachStateChangeListener(entry.attachListener)
                continue
            }
            entry.drawable.config = compiled
            entry.drawable.readings = monitor.readings
            entry.drawable.density = view.resources.displayMetrics.density
            entry.drawable.systemTintColor = resolveTint(view)
            if (applyEntryLayout(view, entry)) layoutChanged = true
            view.invalidate()
        }
        if (layoutChanged) onClockLayoutChanged()
    }

    private fun applyEntryLayout(view: TextView, entry: TrackedClock, nowMs: Long = nowProvider()): Boolean {
        if (compiled.layers.isEmpty()) return false
        val desiredW = entry.drawable.desiredWidthPx(view.resources.displayMetrics.density, nowMs)
        var changed = false
        if (view.minWidth != desiredW) {
            view.minWidth = desiredW
            changed = true
        }
        if (view.maxWidth != desiredW) {
            view.maxWidth = desiredW
            changed = true
        }
        val lp = view.layoutParams
        if (lp != null && lp.width != desiredW) {
            lp.width = desiredW
            view.layoutParams = lp
            changed = true
        }
        if (changed) view.requestLayout()
        return changed
    }

    private fun refreshVisibleClocks() {
        cancelTick()
        if (!config.enabled || !installed || !screenInteractive) return
        val nowMs = nowProvider()
        var anyVisible = false
        var layoutChanged = false
        for ((view, entry) in tracked.entries.toList()) {
            if (!view.isAttachedToWindow) {
                tracked.remove(view)
                view.removeOnAttachStateChangeListener(entry.attachListener)
                continue
            }
            if (view.visibility == View.VISIBLE && view.windowVisibility == View.VISIBLE && view.isShown) {
                entry.drawable.systemTintColor = resolveTint(view)
                if (applyEntryLayout(view, entry, nowMs)) layoutChanged = true
                view.invalidate()
                anyVisible = true
            }
        }
        if (layoutChanged) onClockLayoutChanged()
        if (anyVisible) scheduleNextTick(nowMs)
    }

    private fun scheduleNextTick(nowMs: Long) {
        if (!config.enabled || !installed || !screenInteractive || compiled.layers.isEmpty()) return
        val delay = if (compiled.hasSeconds) {
            1000L - Math.floorMod(nowMs, 1000L)
        } else {
            60_000L - Math.floorMod(nowMs, 60_000L)
        }
        if (tickScheduled) mainHandler.removeCallbacks(tickRunnable)
        tickScheduled = mainHandler.postDelayed(tickRunnable, delay.coerceAtLeast(16L))
    }

    private fun cancelTick() {
        if (tickScheduled) mainHandler.removeCallbacks(tickRunnable)
        tickScheduled = false
    }

    private fun syncMonitor(context: Context) {
        if (!screenInteractive) return
        monitor.sync(context, compiled.metrics, config.graph.usesCharging)
        updateCharging(monitor.readings.charging)
    }

    private fun updateCharging(charging: Boolean) {
        if (isCharging == charging) return
        isCharging = charging
        compiled = CustomClockCompiler.compile(config.graph, charging)
    }

    private fun onClockReadings(readings: ClockReadings) {
        if (!config.enabled || !installed || !screenInteractive) return
        updateCharging(readings.charging)
        applyConfigToTracked()
    }

    private fun resolveTint(view: TextView): Int {
        val current = view.currentTextColor
        if (Color.alpha(current) > 20) return current
        return lastTintColor ?: Color.WHITE
    }

    private fun isDemoMode(view: TextView): Boolean {
        val ctrl = readObject(controllerField, view) ?: return false
        if (!controllerFieldsResolved) {
            controllerFieldsResolved = true
            demoModeField = HookBridge.findFieldOrNull(ctrl.javaClass, "mDemoMode")
        }
        val f = demoModeField ?: return false
        return runCatching { f.getBoolean(ctrl) }.getOrDefault(false)
    }

    private fun isTargetClock(view: TextView): Boolean {
        if (!view.isAttachedToWindow) return false
        ensureIds(view)
        val mode = clockModeField?.let { f -> runCatching { f.getInt(view) }.getOrNull() } ?: 0
        return StatusBarClockSecondsHook.isEligibleClock(view.id, clockId, keyguardClockId, mode)
    }

    private fun ensureIds(view: View) {
        if (idsResolved) return
        val res = view.resources ?: return
        clockId = res.getIdentifier("clock", "id", SYSUI_PKG)
        keyguardClockId = res.getIdentifier("keyguard_clock", "id", SYSUI_PKG)
        bigTimeId = res.getIdentifier("big_time", "id", SYSUI_PKG)
        idsResolved = clockId != 0 || keyguardClockId != 0
    }

    private fun restoreAllClocks() {
        val entries = tracked.entries.toList()
        tracked.clear()
        var restored = false
        for ((view, entry) in entries) {
            view.removeOnAttachStateChangeListener(entry.attachListener)
            view.minWidth = entry.originalMinWidth
            view.maxWidth = entry.originalMaxWidth
            view.setWillNotDraw(entry.originalWillNotDraw)
            val lp = view.layoutParams
            if (lp != null && lp.width != entry.originalLpWidth) {
                lp.width = entry.originalLpWidth
                view.layoutParams = lp
            }
            if (view.isAttachedToWindow) {
                runCatching { updateTimeMethod?.invoke(view) }
                view.requestLayout()
                view.invalidate()
            }
            restored = true
        }
        if (restored) onClockLayoutChanged()
    }

    private fun readObject(field: Field?, target: Any): Any? =
        if (field == null) null else runCatching { field.get(target) }.getOrNull()

    companion object {
        private const val SYSUI_PKG = "com.android.systemui"
        private const val CLS_MIUI_CLOCK = "com.android.systemui.statusbar.views.MiuiClock"
    }
}
