package com.hyperlyric.status.common.systemui

import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.inspector.WindowInspector
import android.widget.TextView
import com.hyperlyric.status.common.hook.HookBridge
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Calendar
import java.util.TimeZone
import java.util.WeakHashMap

/**
 * Main-thread-only seconds display for HyperOS 4 status bar [MiuiClock] instances.
 *
 * Design guarantees:
 * - Zero hooks, timers, or listeners when disabled.
 * - Status bar mode 0 plus the two MiuiNotificationHeaderView clocks only.
 *   Header clocks share the ticker; date_time, pad_clock and demo text are left alone.
 * - Formats directly from current wall clock (avoiding HyperOS's own `fmt_time_24hour_minute_second`
 *   `"H:mm:s"` and `fmt_time_12hour_minute_second` `"h:mm:ms"` resource typos, and avoiding stale
 *   minute rollback across `23:59:59 -> 00:00:00`).
 * - Applies tabular figures (`tnum`) to prevent per-second width jitter and restores the original
 *   `fontFeatureSettings` and native clock text immediately when disabled.
 * - Stops the 1-second timer completely while the screen is off or all tracked clocks are hidden,
 *   using a lightweight pre-draw wake listener only while interactive and attached so the first
 *   visible frame after closing the shade already shows the exact current second.
 */
internal class StatusBarClockSecondsHook(
    private val onClockLayoutChanged: () -> Unit = {},
    private val nowProvider: () -> Long = System::currentTimeMillis
) {
    private class TrackedClock(
        val originalFontFeature: String?,
        val attachListener: View.OnAttachStateChangeListener
    ) {
        var padHour: Boolean = false
        var wakeListener: WakeOnVisibleListener? = null
    }

    private inner class WakeOnVisibleListener(view: TextView) : ViewTreeObserver.OnPreDrawListener {
        private val viewRef = WeakReference(view)
        private val vtoRef = WeakReference(view.viewTreeObserver)
        private var disposed = false

        init {
            val tree = vtoRef.get()?.takeIf { it.isAlive }
            if (tree != null) tree.addOnPreDrawListener(this) else disposed = true
        }

        override fun onPreDraw(): Boolean {
            if (disposed || !enabled || !screenInteractive) {
                dispose()
                return true
            }
            val view = viewRef.get()
            if (view == null || !view.isAttachedToWindow) {
                dispose()
                return true
            }
            if (view.visibility == View.VISIBLE && view.windowVisibility == View.VISIBLE && view.isShown) {
                refreshVisibleClocks()
            }
            return true
        }

        fun isAliveFor(view: TextView): Boolean = !disposed && viewRef.get() === view && vtoRef.get()?.isAlive == true

        fun dispose() {
            if (disposed) return
            disposed = true
            val original = vtoRef.get()?.takeIf { it.isAlive }
            val tree = original ?: viewRef.get()?.viewTreeObserver?.takeIf { it.isAlive }
            tree?.removeOnPreDrawListener(this)
            vtoRef.clear()
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val hooks = HookBridge.Hooks()
    private val tracked = WeakHashMap<TextView, TrackedClock>()
    private val calendar = Calendar.getInstance()
    private val formatBuf = StringBuilder(8)
    private val tickRunnable = Runnable { refreshVisibleClocks() }

    private var enabled = false
    private var installed = false
    private var screenInteractive = true
    private var tickScheduled = false
    private var updatingNative = false

    internal var clockClass: Class<*>? = null
    private var updateTimeMethod: Method? = null
    private var clockModeField: Field? = null
    private var controllerField: Field? = null
    private var is24Field: Field? = null
    private var demoModeField: Field? = null
    private var controllerFieldsResolved = false

    private var idsResolved = false
    private var clockId = 0
    private var keyguardClockId = 0
    private var bigTimeId = 0
    private var horizontalTimeId = 0

    internal val hooked: Boolean get() = installed
    internal val attached: Boolean get() = enabled && installed && tracked.keys.any { it.isAttachedToWindow }
    internal val needsInstallRetry: Boolean get() = enabled && !installed

    private inline fun runOnMain(crossinline block: () -> Unit) {
        if (isMainThread()) block() else mainHandler.post { block() }
    }

    fun update(loader: ClassLoader, nextEnabled: Boolean) {
        runOnMain {
            if (nextEnabled == enabled && !needsInstallRetry) return@runOnMain
            enabled = nextEnabled
            if (!nextEnabled) {
                cancelTick()
                hooks.clear()
                installed = false
                restoreAllClocks()
                return@runOnMain
            }
            if (!installed) {
                installed = hooks.installChecked { installHooks(loader) }
                if (!installed) return@runOnMain
            }
            discoverAttachedClocks()
            refreshVisibleClocks()
        }
    }

    fun attachToStatusBar(bar: ViewGroup) {
        runOnMain {
            if (!enabled || !installed || !bar.isAttachedToWindow) return@runOnMain
            val cls = clockClass ?: return@runOnMain
            scanViewTree(bar, cls)
            refreshVisibleClocks()
        }
    }

    fun setScreenInteractive(interactive: Boolean) {
        runOnMain {
            if (screenInteractive == interactive) return@runOnMain
            screenInteractive = interactive
            if (!enabled || !installed) return@runOnMain
            if (interactive) {
                refreshVisibleClocks()
            } else {
                cancelTick()
                clearAllWakeListeners()
            }
        }
    }

    fun onUserPresent() {
        runOnMain {
            if (enabled && installed && screenInteractive) refreshVisibleClocks()
        }
    }

    fun onClockVisibilityChanged(view: TextView) {
        runOnMain {
            if (!enabled || !installed) return@runOnMain
            if (!isTargetClock(view)) return@runOnMain
            val entry = tracked[view] ?: track(view)
            if (view.visibility == View.VISIBLE && view.windowVisibility == View.VISIBLE &&
                view.isShown && screenInteractive
            ) {
                val now = nowProvider()
                if (!isDemoMode(view) && applySeconds(view, entry, now)) onClockLayoutChanged()
                syncScheduling(now)
            } else {
                syncScheduling(nowProvider())
            }
        }
    }

    internal fun reset() {
        cancelTick()
        clearAllWakeListeners()
        tracked.clear()
        hooks.clear()
        enabled = false
        installed = false
        screenInteractive = true
        updatingNative = false
        clockClass = null
        updateTimeMethod = null
        clockModeField = null
        controllerField = null
        is24Field = null
        demoModeField = null
        controllerFieldsResolved = false
        idsResolved = false
        clockId = 0
        keyguardClockId = 0
        bigTimeId = 0
        horizontalTimeId = 0
    }

    private fun installHooks(loader: ClassLoader): Boolean {
        val cls = clockClass ?: HookBridge.findClassOrNull(CLS_MIUI_CLOCK, loader)?.also { clockClass = it }
            ?: return false
        val updateTime = HookBridge.findMethodOrNull(cls, "updateTime")
        if (updateTime?.declaringClass != cls) return false
        updateTimeMethod = updateTime
        clockModeField = HookBridge.findFieldOrNull(cls, "mClockMode")
        controllerField = HookBridge.findFieldOrNull(cls, "mMiuiStatusBarClockController")

        val okUpdate = HookBridge.hookAfter(cls, "updateTime") { thisObj, _ ->
            val view = thisObj as? TextView ?: return@hookAfter
            onUpdateTime(view)
        }
        if (!okUpdate) return false

        if (HookBridge.findMethodOrNull(cls, "updateClockVisibility")?.declaringClass == cls) {
            HookBridge.hookAfter(cls, "updateClockVisibility") { thisObj, _ ->
                val view = thisObj as? TextView ?: return@hookAfter
                if (enabled && isMainThread() && isTargetClock(view)) {
                    onClockVisibilityChanged(view)
                }
            }
        }
        return true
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
            if (isTargetClock(view) && !tracked.containsKey(view)) track(view)
            return
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                view.getChildAt(i)?.let { scanViewTree(it, cls) }
            }
        }
    }

    private fun onUpdateTime(view: TextView) {
        if (!enabled || updatingNative || !isMainThread()) return
        if (!isTargetClock(view)) {
            if (tracked.containsKey(view)) restoreAndUntrack(view)
            return
        }
        val entry = tracked[view] ?: track(view)
        observePadHour(entry, view.text)
        if (isDemoMode(view)) return
        val now = nowProvider()
        val lengthChanged = applySeconds(view, entry, now)
        if (lengthChanged) onClockLayoutChanged()
        if (screenInteractive) syncScheduling(now)
    }

    private fun track(view: TextView): TrackedClock {
        tracked[view]?.let { return it }
        val originalFeature = view.fontFeatureSettings
        val tabular = withTabularNums(originalFeature)
        if (tabular != originalFeature) view.fontFeatureSettings = tabular
        val weak = WeakReference(view)
        val listener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                if (enabled && installed && screenInteractive) refreshVisibleClocks()
            }
            override fun onViewDetachedFromWindow(v: View) {
                val target = weak.get() ?: return
                val existing = tracked.remove(target) ?: return
                untrackDetached(target, existing)
                if (enabled && installed) syncScheduling(nowProvider())
            }
        }
        view.addOnAttachStateChangeListener(listener)
        return TrackedClock(originalFeature, listener).also {
            observePadHour(it, view.text)
            tracked[view] = it
        }
    }

    private fun refreshVisibleClocks() {
        cancelTick()
        if (!enabled || !installed || !screenInteractive) {
            clearAllWakeListeners()
            return
        }
        val now = nowProvider()
        var lengthChanged = false
        for ((view, entry) in tracked.entries.toList()) {
            if (!view.isAttachedToWindow) {
                untrackDetached(view, entry)
                continue
            }
            if (!isTargetClock(view)) {
                restoreAndUntrack(view)
                lengthChanged = true
                continue
            }
            if (isDemoMode(view)) continue
            if (view.visibility == View.VISIBLE && view.windowVisibility == View.VISIBLE && view.isShown) {
                if (applySeconds(view, entry, now)) lengthChanged = true
            }
        }
        syncScheduling(nowProvider())
        if (lengthChanged) onClockLayoutChanged()
    }

    private fun syncScheduling(nowMs: Long) {
        if (!enabled || !installed || !screenInteractive) {
            cancelTick()
            clearAllWakeListeners()
            return
        }
        var anyVisible = false
        var anyHiddenAttached = false
        for ((view, entry) in tracked.entries.toList()) {
            if (!view.isAttachedToWindow) {
                untrackDetached(view, entry)
                continue
            }
            if (view.visibility == View.VISIBLE && view.windowVisibility == View.VISIBLE && view.isShown) {
                anyVisible = true
            } else {
                anyHiddenAttached = true
            }
        }
        if (anyVisible) {
            clearAllWakeListeners()
            scheduleTick(nextSecondDelayMs(nowMs))
        } else {
            cancelTick()
            if (anyHiddenAttached) {
                for ((view, entry) in tracked.entries.toList()) {
                    if (view.isAttachedToWindow && entry.wakeListener?.isAliveFor(view) != true) {
                        entry.wakeListener?.dispose()
                        entry.wakeListener = WakeOnVisibleListener(view)
                    }
                }
            }
        }
    }

    private fun applySeconds(view: TextView, entry: TrackedClock, nowMs: Long): Boolean {
        val is24 = resolveIs24(view)
        val tz = TimeZone.getDefault()
        if (calendar.timeZone.id != tz.id) calendar.timeZone = tz
        calendar.timeInMillis = nowMs
        val time = formatWithSeconds(
            hour24 = calendar.get(Calendar.HOUR_OF_DAY),
            minute = calendar.get(Calendar.MINUTE),
            second = calendar.get(Calendar.SECOND),
            is24Hour = is24,
            padHour = entry.padHour,
            buffer = formatBuf
        )
        val prev = view.text?.toString().orEmpty()
        val header = view.id == bigTimeId || view.id == horizontalTimeId
        val next = if (header) replaceHeaderTime(prev, time) else time
        if (prev == next) return false
        view.text = next
        // Header wrap_content is measured by SystemUI, not by status-bar icon ordering.
        return !header && prev.length != next.length
    }

    private fun observePadHour(entry: TrackedClock, nativeText: CharSequence?) {
        detectPadHour(nativeText)?.let { entry.padHour = it }
    }

    private fun resolveController(view: TextView): Any? {
        val ctrl = readObject(controllerField, view) ?: return null
        if (!controllerFieldsResolved) {
            controllerFieldsResolved = true
            val ctrlCls = ctrl.javaClass
            is24Field = HookBridge.findFieldOrNull(ctrlCls, "mIs24")
            demoModeField = HookBridge.findFieldOrNull(ctrlCls, "mDemoMode")
        }
        return ctrl
    }

    private fun resolveIs24(view: TextView): Boolean {
        val ctrl = resolveController(view)
        val field = is24Field
        if (ctrl != null && field != null) {
            runCatching { return field.getBoolean(ctrl) }
        }
        return runCatching { DateFormat.is24HourFormat(view.context) }.getOrDefault(true)
    }

    private fun isDemoMode(view: TextView): Boolean {
        val ctrl = resolveController(view) ?: return false
        val field = demoModeField ?: return false
        return runCatching { field.getBoolean(ctrl) }.getOrDefault(false)
    }

    private fun isTargetClock(view: TextView): Boolean {
        if (!view.isAttachedToWindow) return false
        ensureIds(view)
        val mode = clockModeField?.let { f -> runCatching { f.getInt(view) }.getOrNull() }
        if (isEligibleClock(view.id, clockId, keyguardClockId, mode ?: 0)) return true
        if (mode == null || (view.id != bigTimeId && view.id != horizontalTimeId)) return false
        return isNotificationClock(view.id, bigTimeId, horizontalTimeId, mode, view.parent?.javaClass?.name)
    }

    private fun ensureIds(view: View) {
        if (idsResolved) return
        val res = view.resources ?: return
        clockId = res.getIdentifier("clock", "id", SYSUI_PKG)
        keyguardClockId = res.getIdentifier("keyguard_clock", "id", SYSUI_PKG)
        bigTimeId = res.getIdentifier("big_time", "id", SYSUI_PKG)
        horizontalTimeId = res.getIdentifier("horizontal_time", "id", SYSUI_PKG)
        idsResolved = clockId != 0 || keyguardClockId != 0 || bigTimeId != 0 || horizontalTimeId != 0
    }

    private fun restoreAllClocks() {
        val entries = tracked.entries.toList()
        tracked.clear()
        var restoredAny = false
        for ((view, entry) in entries) {
            restoreEntry(view, entry)
            restoredAny = true
        }
        if (restoredAny) onClockLayoutChanged()
    }

    private fun restoreAndUntrack(view: TextView) {
        val entry = tracked.remove(view) ?: return
        restoreEntry(view, entry)
    }

    private fun restoreEntry(view: TextView, entry: TrackedClock) {
        entry.wakeListener?.dispose()
        entry.wakeListener = null
        view.removeOnAttachStateChangeListener(entry.attachListener)
        if (view.fontFeatureSettings != entry.originalFontFeature) {
            view.fontFeatureSettings = entry.originalFontFeature
        }
        if (view.isAttachedToWindow) {
            updatingNative = true
            try {
                runCatching { updateTimeMethod?.invoke(view) }
            } finally {
                updatingNative = false
            }
        }
    }

    private fun untrackDetached(view: TextView, entry: TrackedClock) {
        entry.wakeListener?.dispose()
        entry.wakeListener = null
        view.removeOnAttachStateChangeListener(entry.attachListener)
        if (view.fontFeatureSettings != entry.originalFontFeature) {
            view.fontFeatureSettings = entry.originalFontFeature
        }
        tracked.remove(view)
    }

    private fun clearAllWakeListeners() {
        for (entry in tracked.values) {
            entry.wakeListener?.dispose()
            entry.wakeListener = null
        }
    }

    private fun scheduleTick(delayMs: Long) {
        if (tickScheduled) mainHandler.removeCallbacks(tickRunnable)
        tickScheduled = mainHandler.postDelayed(tickRunnable, delayMs)
    }

    private fun cancelTick() {
        if (tickScheduled) mainHandler.removeCallbacks(tickRunnable)
        tickScheduled = false
    }

    private fun readObject(field: Field?, target: Any): Any? =
        if (field == null) null else runCatching { field.get(target) }.getOrNull()

    private fun isMainThread(): Boolean = Looper.myLooper() === Looper.getMainLooper()

    companion object {
        private const val SYSUI_PKG = "com.android.systemui"
        private const val CLS_MIUI_CLOCK = "com.android.systemui.statusbar.views.MiuiClock"

        internal fun isEligibleClock(viewId: Int, clockId: Int, keyguardClockId: Int, clockMode: Int): Boolean {
            if (clockMode != 0 || viewId == View.NO_ID) return false
            return (clockId != 0 && viewId == clockId) || (keyguardClockId != 0 && viewId == keyguardClockId)
        }

        internal fun isNotificationClock(
            viewId: Int, bigId: Int, horizontalId: Int, mode: Int, parentName: String?
        ): Boolean {
            if (viewId <= 0 || parentName != "com.android.systemui.qs.MiuiNotificationHeaderView") return false
            return (viewId == bigId && mode == 0) || (viewId == horizontalId && mode == 2)
        }

        /** horizontal_time can contain AM/PM, non-breaking spaces and a date on either side. */
        internal fun replaceHeaderTime(native: String, time: String): String {
            val colon = native.indexOf(':')
            if (colon < 1) return native
            var start = colon
            while (start > 0 && native[start - 1].isDigit()) start--
            if (colon - start !in 1..2) return native
            var end = colon + 1
            while (end < native.length && native[end].isDigit()) end++
            if (end != colon + 3) return native
            if (native.getOrNull(end) == ':') {
                val seconds = ++end
                while (end < native.length && native[end].isDigit()) end++
                if (end != seconds + 2 || native.getOrNull(end) == ':') return native
            }
            if (start == 0 && end == native.length) return time
            return native.replaceRange(start, end, time)
        }

        internal fun nextSecondDelayMs(nowMs: Long): Long = 1000L - Math.floorMod(nowMs, 1000L)

        internal fun formatWithSeconds(
            hour24: Int,
            minute: Int,
            second: Int,
            is24Hour: Boolean,
            padHour: Boolean,
            buffer: StringBuilder = StringBuilder(8)
        ): String {
            val h = if (is24Hour) {
                hour24.coerceIn(0, 23)
            } else {
                val mod = Math.floorMod(hour24, 12)
                if (mod == 0) 12 else mod
            }
            val m = minute.coerceIn(0, 59)
            val s = second.coerceIn(0, 59)
            buffer.setLength(0)
            if (padHour && h < 10) buffer.append('0')
            buffer.append(h).append(':')
            if (m < 10) buffer.append('0')
            buffer.append(m).append(':')
            if (s < 10) buffer.append('0')
            buffer.append(s)
            return buffer.toString()
        }

        /** Infers whether the native status bar clock pads single-digit hours (`08:05` vs `8:05`). */
        internal fun detectPadHour(nativeText: CharSequence?): Boolean? {
            if (nativeText.isNullOrBlank()) return null
            val colon = nativeText.indexOf(':')
            if (colon <= 0) return null
            var start = colon - 1
            while (start >= 0 && nativeText[start] in '0'..'9') start--
            val digitStart = start + 1
            val count = colon - digitStart
            return when {
                count == 2 && nativeText[digitStart] == '0' -> true
                count == 1 -> false
                else -> null
            }
        }

        internal fun withTabularNums(existing: String?): String {
            if (existing.isNullOrBlank()) return "tnum"
            val hasTnum = existing.split(',').any { raw ->
                val token = raw.trim()
                token == "tnum" || token.startsWith("tnum ")
            }
            return if (hasTnum) existing else "$existing, tnum"
        }
    }
}
