package com.hyperlyric.status.statusbarorder.hook

import android.content.Context
import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import com.hyperlyric.status.common.hook.HookBridge
import com.hyperlyric.status.statusbarorder.model.BarSide
import com.hyperlyric.status.statusbarorder.model.MirrorClockSlot
import com.hyperlyric.status.statusbarorder.model.StatusBarItem
import com.hyperlyric.status.statusbarorder.model.StatusBarOrderConfig
import com.hyperlyric.status.statusbarorder.model.StatusBarOrderPlanner
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.WeakHashMap
import kotlin.math.roundToInt

internal data class ClockAnchor(
    val targetLeftPx: Int,
    val side: BarSide,
    val contentsWidth: Int,
    val mirrorSlot: MirrorClockSlot? = null
)

/**
 * Keeps HyperOS 4's NotificationHeaderExpandController aligned with a repositioned status bar
 * clock during shade pull-down transitions, and restores native coordinates on unified-mode exit.
 */
internal class NotificationHeaderClockSync(
    private val isUnifiedInstalled: () -> Boolean,
    private val isMainThread: () -> Boolean,
    private val config: () -> StatusBarOrderConfig,
    private val isKeyguardBar: (View) -> Boolean,
    private val findAncestorDualZoneBar: (View) -> ViewGroup?,
    private val findDualZoneContents: (ViewGroup) -> ViewGroup?,
    private val sumAncestorTranslationX: (View) -> Float,
    private val isClockAnimating: (View) -> Boolean,
    private val seenDualBars: () -> Set<ViewGroup>
) {
    var controllerClass: Class<*>? = null; private set
    var updateLocationMethod: Method? = null; private set
    private var updateTranslationXMethod: Method? = null
    private var clockControllerField: Field? = null
    private var realClockLocationField: Field? = null
    private var notificationTxField: Field? = null
    private var progressField: Field? = null
    private var contextField: Field? = null
    private var headerLazyField: Field? = null
    private var clockControllerStatusClockField: Field? = null
    private var lazyGetMethod: Method? = null
    private var headerSwitchingField: Field? = null
    private var headerBigTimeField: Field? = null
    private var headerDateTimeField: Field? = null

    private val anchors = WeakHashMap<View, ClockAnchor>()
    private val seenControllers = WeakHashMap<Any, Boolean>()
    private var lastSyncedClockRef: WeakReference<View>? = null
    private var lastSyncedClockScreenX = NO_EXPECTED_LEFT
    private var syncing = false
    private var pendingRefresh: OneShotHeaderRefresh? = null
    private val tmpLoc = IntArray(2)

    val hasControllers: Boolean get() = seenControllers.isNotEmpty()

    fun resolve(loader: ClassLoader) {
        if (controllerClass != null) return
        val cls = HookBridge.findClassOrNull(CLS_NOTIFICATION_HEADER_EXPAND_CONTROLLER, loader) ?: return
        controllerClass = cls
        updateLocationMethod = HookBridge.findMethodOrNull(cls, "updateNotificationLocation")
        updateTranslationXMethod = HookBridge.findMethodOrNull(cls, "updateTranslationX")
        clockControllerField = HookBridge.findFieldOrNull(cls, "miuiPhoneStatusBarClockController")
        realClockLocationField = HookBridge.findFieldOrNull(cls, "realClockLocation")
        notificationTxField = HookBridge.findFieldOrNull(cls, "notificationTranslationX")
        progressField = HookBridge.findFieldOrNull(cls, "progress")
        contextField = HookBridge.findFieldOrNull(cls, "context")
        headerLazyField = HookBridge.findFieldOrNull(cls, "headerController")
        HookBridge.findClassOrNull(CLS_PHONE_STATUS_BAR_CLOCK_CONTROLLER, loader)?.let { cc ->
            clockControllerStatusClockField = HookBridge.findFieldOrNull(cc, "statusBarClock")
        }
        HookBridge.findClassOrNull(CLS_DAGGER_LAZY, loader)?.let { lazyCls ->
            lazyGetMethod = HookBridge.findMethodOrNull(lazyCls, "get")
        }
        HookBridge.findClassOrNull(CLS_COMBINED_HEADER_CONTROLLER, loader)?.let { chc ->
            headerSwitchingField = HookBridge.findFieldOrNull(chc, "switching")
            headerBigTimeField = HookBridge.findFieldOrNull(chc, "notificationBigTime")
            headerDateTimeField = HookBridge.findFieldOrNull(chc, "notificationDateTime")
        }
    }

    fun anchorOf(clock: View): ClockAnchor? = anchors[clock]

    fun setAnchor(clock: View, anchor: ClockAnchor) {
        anchors[clock] = anchor
    }

    fun mirrorSlotOf(clock: View): MirrorClockSlot? = anchors[clock]?.mirrorSlot

    fun clearAnchor(clock: View) {
        anchors.remove(clock)
        if (lastSyncedClockRef?.get() === clock) {
            lastSyncedClockRef = null
            lastSyncedClockScreenX = NO_EXPECTED_LEFT
        }
    }

    fun clearAllAnchors() {
        anchors.clear()
        lastSyncedClockRef = null
        lastSyncedClockScreenX = NO_EXPECTED_LEFT
    }

    fun cancelPendingRefresh() {
        pendingRefresh?.dispose()
        pendingRefresh = null
    }

    fun onLocationUpdated(controller: Any) {
        seenControllers[controller] = true
        if (syncing) return
        val clock = readStatusBarClock(controller) ?: return
        val intendedScreenX = resolveIntendedClockScreenX(clock) ?: return
        syncing = true
        try {
            applyAnchoredClock(controller, intendedScreenX)
            lastSyncedClockRef = WeakReference(clock)
            lastSyncedClockScreenX = intendedScreenX
        } finally {
            syncing = false
        }
    }

    fun syncControllers(clock: View) {
        if (syncing || !isUnifiedInstalled() || !config().isActive) return
        val intendedScreenX = resolveIntendedClockScreenX(clock) ?: return
        if (lastSyncedClockRef?.get() === clock && lastSyncedClockScreenX == intendedScreenX) return
        lastSyncedClockRef = WeakReference(clock)
        lastSyncedClockScreenX = intendedScreenX
        syncing = true
        try {
            for (controller in seenControllers.keys.toList()) {
                if (readStatusBarClock(controller) !== clock) continue
                applyAnchoredClock(controller, intendedScreenX)
            }
        } finally {
            syncing = false
        }
    }

    fun scheduleNativeRefresh() {
        cancelPendingRefresh()
        if (seenControllers.isEmpty()) return
        val host: View = seenDualBars().firstOrNull {
            it.isAttachedToWindow && !isKeyguardBar(it)
        } ?: seenControllers.keys.firstNotNullOfOrNull {
            readStatusBarClock(it)?.takeIf(View::isAttachedToWindow)
        } ?: return
        pendingRefresh = OneShotHeaderRefresh(host) { fired ->
            if (pendingRefresh === fired) pendingRefresh = null
            refreshNative()
        }
    }

    private fun readStatusBarClock(controller: Any): View? {
        val cc = readObject(clockControllerField, controller) ?: return null
        return readObject(clockControllerStatusClockField, cc) as? View
    }

    private fun resolveIntendedClockScreenX(clock: View): Int? {
        val cfg = config()
        if (!isUnifiedInstalled() || !cfg.isActive || !clock.isAttachedToWindow) return null
        val anchor = anchors[clock] ?: return null
        val bar = findAncestorDualZoneBar(clock) ?: return null
        if (isKeyguardBar(bar)) return null
        val contents = findDualZoneContents(bar) ?: return null
        if (!contents.isAttachedToWindow) return null
        contents.getLocationOnScreen(tmpLoc)
        return StatusBarOrderPlanner.resolveAnchoredClockScreenX(
            contentsScreenLeftPx = tmpLoc[0],
            contentsAncestorTranslationX = sumAncestorTranslationX(contents),
            contentsWidthPx = contents.width,
            anchorTargetLeftPx = anchor.targetLeftPx,
            anchorContentsWidthPx = anchor.contentsWidth,
            anchorSideMatches = anchor.side == cfg.sideOf(StatusBarItem.CLOCK)
        )
    }

    private fun applyAnchoredClock(controller: Any, intendedScreenX: Int) {
        val updateTx = updateTranslationXMethod
        val loc = readObject(realClockLocationField, controller) as? IntArray
        if (updateTx != null && loc != null && loc.size >= 2 && loc[0] != intendedScreenX) {
            loc[0] = intendedScreenX
            runCatching { updateTx.invoke(controller) }
        }
        applyHeaderClockTranslationX(controller)
    }

    private fun applyHeaderClockTranslationX(controller: Any) {
        val notifTxField = notificationTxField ?: return
        val switchingField = headerSwitchingField ?: return
        val ctx = readObject(contextField, controller) as? Context ?: return
        val isPortrait = ctx.resources?.configuration?.orientation == Configuration.ORIENTATION_PORTRAIT
        val lazy = readObject(headerLazyField, controller) ?: return
        val lazyGet = lazyGetMethod ?: HookBridge.findMethodOrNull(lazy.javaClass, "get")
            ?.also { lazyGetMethod = it } ?: return
        val header = runCatching { lazyGet.invoke(lazy) }.getOrNull() ?: return
        val isSwitching = readBoolean(switchingField, header)
        val progress = readFloat(progressField, controller, -1f)
        val notifTx = readInt(notifTxField, controller, 0)
        val targetTx = StatusBarOrderPlanner.computeShadeHeaderClockTranslationX(
            notificationTranslationXPx = notifTx,
            progress = progress,
            isPortrait = isPortrait,
            isSwitching = isSwitching
        ) ?: return
        val bigTime = readObject(headerBigTimeField, header) as? View ?: return
        if (bigTime.width <= 0) return
        if (bigTime.translationX != targetTx) bigTime.translationX = targetTx
        val dateTime = readObject(headerDateTimeField, header) as? View
        if (dateTime != null && dateTime.translationX != targetTx) dateTime.translationX = targetTx
    }

    private fun refreshNative() {
        if (isUnifiedInstalled() || syncing || !isMainThread()) return
        val updateLoc = updateLocationMethod ?: return
        val updateTx = updateTranslationXMethod
        syncing = true
        try {
            for (controller in seenControllers.keys.toList()) {
                val clock = readStatusBarClock(controller) ?: continue
                if (!clock.isAttachedToWindow || clock.visibility == View.GONE || clock.width <= 0) continue
                val flipTx = if (isClockAnimating(clock)) clock.translationX else 0f
                runCatching { updateLoc.invoke(controller) }
                if (flipTx != 0f && updateTx != null) {
                    val loc = readObject(realClockLocationField, controller) as? IntArray
                    if (loc != null && loc.size >= 2) {
                        loc[0] -= flipTx.roundToInt()
                        runCatching { updateTx.invoke(controller) }
                    }
                }
                applyHeaderClockTranslationX(controller)
            }
        } finally {
            syncing = false
        }
    }

    private fun readObject(field: Field?, target: Any): Any? =
        if (field == null) null else runCatching { field.get(target) }.getOrNull()

    private fun readBoolean(field: Field?, target: Any): Boolean =
        if (field == null) false else runCatching { field.getBoolean(target) }.getOrNull() ?: false

    private fun readInt(field: Field?, target: Any, default: Int): Int =
        if (field == null) default else runCatching { field.getInt(target) }.getOrNull() ?: default

    private fun readFloat(field: Field?, target: Any, default: Float): Float =
        if (field == null) default else runCatching { field.getFloat(target) }.getOrNull() ?: default

    companion object {
        private const val CLS_NOTIFICATION_HEADER_EXPAND_CONTROLLER =
            "com.android.systemui.controlcenter.shade.NotificationHeaderExpandController"
        private const val CLS_PHONE_STATUS_BAR_CLOCK_CONTROLLER =
            "com.android.systemui.statusbar.policy.MiuiPhoneStatusBarClockController"
        private const val CLS_COMBINED_HEADER_CONTROLLER =
            "com.android.systemui.controlcenter.shade.CombinedHeaderController"
        private const val CLS_DAGGER_LAZY = "dagger.Lazy"
    }
}
