package com.hyperlyric.status.lyric.hook

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import com.hyperlyric.status.common.hook.HookBridge
import com.hyperlyric.status.common.systemui.DarkAreaResolver
import com.hyperlyric.status.common.systemui.LYRIC_VIEW_TAG
import com.hyperlyric.status.common.systemui.NotificationAreaVisibility
import com.hyperlyric.status.common.systemui.PhoneNotificationArea
import com.hyperlyric.status.common.systemui.StatusBarTextTint
import com.hyperlyric.status.common.systemui.coordinator.SystemUiBindings
import com.hyperlyric.status.lyric.island.IslandAvoidanceMode
import com.hyperlyric.status.lyric.island.LeftIslandClickAction
import com.hyperlyric.status.lyric.model.LyricConfig
import com.hyperlyric.status.lyric.model.LyricLine
import com.hyperlyric.status.lyric.renderer.BilingualLyricView
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import com.hyperlyric.status.lyric.media.needsArtwork
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Boot-safe, minimal-footprint HyperOS 4 (Android 17) SystemUI status bar hook.
 *
 * Stage 1 (installed inside SystemUIApplicationImpl.onCreate):
 *   - Captures MiuiPhoneStatusBarView reference via a single 61-insn hook
 *     with ZERO view mutations, ZERO IPC, and ZERO allocations during boot.
 *
 * Stage 2 (installed strictly AFTER user unlock + settle delay):
 *   - MiuiClock.updateClockVisibility() (30 insns) -> clock GONE replacement & shade/fullscreen sync
 *   - MiuiClock.onDarkChanged / onLightDarkTintChanged (20 insns each) -> exact HyperOS dual-tone & tint inversion
 *   - StatusBarIslandControllerImpl$IslandStateHandler.islandUpdate(Z, Z) (33 insns) ->
 *     authoritative real-time HyperIsland visibility + exact screen pixel Rect avoidance
 */
class HyperOsStatusBarHook(
    private val classLoader: ClassLoader,
    private val onStatusChanged: () -> Unit
) {

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile var statusBarBound: Boolean = false; private set
    @Volatile var clockHooked: Boolean = false; private set
    @Volatile var darkHooked: Boolean = false; private set
    @Volatile var islandHooked: Boolean = false; private set
    @Volatile var mediaIslandTakeoverHooked: Boolean = false; private set
    @Volatile var islandDebugInfo: String = "未连接"; private set
    @Volatile var widthDebugInfo: String = ""; private set
    private var lastSafeWidthSource = LyricWidthSource.ESTIMATE
    private var systemIconAreaRef: WeakReference<View>? = null
    private var cutoutSpaceRef: WeakReference<View>? = null
    private val widthLocation = IntArray(2)
    @Volatile var lastError: String = ""; private set

    var onBarDetached: (() -> Unit)? = null
    var onStatusBarAttached: ((ViewGroup) -> Unit)? = null
    var onTintUpdated: ((Int) -> Unit)? = null
    var onIslandChanged: ((Boolean, Rect) -> Unit)? = null
    var notifGridWidthProvider: (() -> Int)? = null
    var onNotificationAreaAvailable: (() -> Unit)? = null
    var onBeforeStatusBarDraw: (() -> Unit)? = null
    var onLeftIslandClicked: (() -> Unit)? = null
    var onLyricDisplayChanged: (() -> Unit)? = null
    var onClockVisibilityChanged: ((TextView) -> Unit)? = null
    private var screenInteractive = true

    @Volatile private var stage2Activated: Boolean = false
    private var islandListenerRegistered: Boolean = false
    private var islandControllerRef: WeakReference<Any>? = null
    private var registeredIslandProxy: Any? = null
    private var mediaIslandControllerRef: WeakReference<Any>? = null
    private var lastMediaHolderRef: WeakReference<Any>? = null
    private var lastMediaDummyHolderRef: WeakReference<Any>? = null
    private var lastMediaDataRef: WeakReference<Any>? = null
    @Volatile private var lastSuppressedMediaKey: String = ""

    private var lastArtwork: Bitmap? = null
    private var lastAccentColor: Int = 0xFFFFB240.toInt()
    private var lastPlaybackActive: Boolean = false
    private val leftIslandOvershoot = OvershootInterpolator(1.15f)
    private val gentleEaseOut = PathInterpolator(0.22f, 1f, 0.36f, 1f)

    // Non-invasive tap detector on PhoneStatusBarView.dispatchTouchEvent for Left Super Island clicks
    private var tapArmed: Boolean = false
    private var tapDownX: Float = 0f
    private var tapDownY: Float = 0f
    private var tapDownMs: Long = 0L
    private var cachedTouchSlopPx: Float = 24f
    private val tapLocBuf = IntArray(2)

    private var capturedStatusBarRef: WeakReference<ViewGroup>? = null
    private var leftContainerRef: WeakReference<LinearLayout>? = null
    private var clockRef: WeakReference<TextView>? = null
    private var notifAreaRef: WeakReference<View>? = null
    private var lyricViewRef: WeakReference<BilingualLyricView>? = null
    private var getTintMethod: Method? = null
    private var isInAreasMethod: Method? = null
    private var darkIntensityMethod: Method? = null
    private val hookGroups = StatusBarHookGroups()
    private var boundBar: WeakReference<ViewGroup>? = null
    private var stopWidthWatch: (() -> Unit)? = null
    private val pendingBarBinding = PendingBarBinding<ViewGroup>(
        post = { mainHandler.post(it) },
        remove = { mainHandler.removeCallbacks(it) },
        bind = ::bindCaptured
    )

    private fun bindCaptured(bar: ViewGroup) {
        if (!stage2Activated || bar !== capturedStatusBarRef?.get() || !bar.isAttachedToWindow) return
        pendingBarBinding.cancel(bar) // An immediate config/retry bind supersedes the queued one.
        bindBar(bar)
    }
    private val barLifecycle = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) {
            if (v === boundBar?.get()) releaseBar()
        }
    }

    private var config = LyricConfig(enabled = false)
    private var lyricWantsVisible: Boolean = false
    private var appliedSlotState = LyricSlot.HIDDEN
    private var hasClockPolicyFields: Boolean = false
    private var systemClockDesiredVisibility: Int = View.VISIBLE
    private var systemClockVisible: Boolean = true
    private var externalClockVisible = false
    private var lyricClockOppositeSides = false
    private val effectiveHideClockWithLyric get() = config.hideClock && !lyricClockOppositeSides
    private val hideClockWithLyrics get() = effectiveHideClockWithLyric || externalClockVisible

    // SystemUI remains the source of visibility; a replacement clock never changes lyric eligibility.
    fun setExternalClockVisible(visible: Boolean) {
        if (externalClockVisible == visible) return
        externalClockVisible = visible
        applyVisibilityImmediate(animate = false)
        refreshSafeWidth()
        recalculateIslandAvoidance()
    }

    /** Keep the clock visible during lyrics when status bar ordering places them on opposite sides. */
    fun setClockAndLyricOppositeSides(opposite: Boolean) {
        runOnMain {
            if (lyricClockOppositeSides == opposite) return@runOnMain
            lyricClockOppositeSides = opposite
            applyVisibilityImmediate(animate = false)
            refreshSafeWidth()
            recalculateIslandAvoidance()
        }
    }

    private val notifVisibility = NotificationAreaVisibility()
    private val notifLayoutListener = View.OnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
        // An outgoing lyric stays VISIBLE during its exit fade. Keep the notification area
        // suppressed only when the lyric currently owns the slot (or holds it across a shade hide).
        if (v === notifAreaRef?.get() && v.visibility == View.VISIBLE) {
            syncNotifAreaVisibility(computeShouldShowLyric() || shouldHoldLyricSlot())
        }
    }
    private var islandShowing: Boolean = false
    private val islandRect = Rect()
    private var lyricIslandShowing: Boolean = false
    private val lyricIslandRect = Rect()
    private var lyricIslandReleasePending: Boolean = false
    private var hadIslandBeforeClockHide: Boolean = false
    private var wasHiddenByIslandBeforeClockHide: Boolean = false
    private val savedIslandRectBeforeClockHide = Rect()
    private var islandTooTight: Boolean = false
    private var lastAppliedTint: Int = Color.WHITE
    private var visibilityAnimGen: Int = 0
    private var visibilityAnimTarget: Boolean? = null
    private var visibilityAnimDeadlineMs: Long = 0L

    private fun activeVisibilityAnimTarget(): Boolean? {
        val target = visibilityAnimTarget ?: return null
        if (SystemClock.uptimeMillis() > visibilityAnimDeadlineMs) {
            visibilityAnimTarget = null
            visibilityAnimDeadlineMs = 0L
            return null
        }
        return target
    }

    private fun isLyricHiddenByIsland(showing: Boolean): Boolean =
        showing && (config.islandAvoidanceMode == IslandAvoidanceMode.HIDE || islandTooTight)

    private fun shouldHoldLyricSlot(): Boolean =
        IslandTransitionPolicy.shouldHoldLyricSlotWhileClockInvisible(
            lyricEnabled = config.enabled && lyricViewRef?.get()?.lyricSlotState == LyricSlot.AVAILABLE,
            lyricWantsVisible = lyricWantsVisible,
            hiddenByIsland = isLyricHiddenByIsland(lyricIslandShowing) ||
                (hadIslandBeforeClockHide && wasHiddenByIslandBeforeClockHide),
            systemDesiredClockVisibility = systemClockDesiredVisibility
        )

    private fun isStatusBarSceneVisible(): Boolean {
        if (!screenInteractive) return false
        val left = leftContainerRef?.get() ?: return false
        val bar = boundBar?.get()
        return left.isShown && left.alpha > 0.02f && (bar == null || bar.alpha > 0.02f)
    }

    private fun cancelPendingLyricIslandRelease() {
        if (!lyricIslandReleasePending) return
        lyricIslandReleasePending = false
        mainHandler.removeCallbacks(lyricIslandReleaseRunnable)
    }

    private fun scheduleLyricIslandRelease(delayMs: Long) {
        mainHandler.removeCallbacks(lyricIslandReleaseRunnable)
        lyricIslandReleasePending = true
        mainHandler.postDelayed(lyricIslandReleaseRunnable, delayMs)
    }

    private val lyricIslandReleaseRunnable: Runnable = Runnable {
        lyricIslandReleasePending = false
        if (hasClockPolicyFields && stage2Activated && config.enabled) {
            val toggled = clockRef?.get()?.let { syncSystemClockVisibility(readSystemClockVisibility(it)) } ?: false
            if (toggled && !systemClockVisible) {
                if (lyricWantsVisible || lyricViewRef?.get()?.visibility == View.VISIBLE) {
                    applyVisibilityImmediate(animate = config.animateClockSwitch, gentle = true)
                }
                return@Runnable
            }
        }
        if (!stage2Activated || !config.enabled || !systemClockVisible || islandShowing || !lyricIslandShowing) {
            return@Runnable
        }
        lyricIslandShowing = false
        lyricIslandRect.setEmpty()
        recalculateIslandAvoidance(animateWidth = config.animateClockSwitch)
        if (lyricWantsVisible || lyricViewRef?.get()?.visibility == View.VISIBLE) {
            applyVisibilityImmediate(animate = config.animateClockSwitch, gentle = true)
        }
        onStatusChanged()
    }

    private fun onSystemClockHidden() {
        cancelPendingLyricIslandRelease()
        if (!config.enabled) {
            hadIslandBeforeClockHide = false
            wasHiddenByIslandBeforeClockHide = false
            savedIslandRectBeforeClockHide.setEmpty()
            return
        }
        val effectiveShowing = islandShowing || lyricIslandShowing
        hadIslandBeforeClockHide = effectiveShowing
        wasHiddenByIslandBeforeClockHide = isLyricHiddenByIsland(effectiveShowing)
        when {
            !islandRect.isEmpty -> savedIslandRectBeforeClockHide.set(islandRect)
            !lyricIslandRect.isEmpty -> savedIslandRectBeforeClockHide.set(lyricIslandRect)
            else -> savedIslandRectBeforeClockHide.setEmpty()
        }
    }

    private fun onSystemClockRestored() {
        cancelPendingLyricIslandRelease()
        if (!config.enabled) {
            hadIslandBeforeClockHide = false
            wasHiddenByIslandBeforeClockHide = false
            savedIslandRectBeforeClockHide.setEmpty()
            return
        }
        refreshIslandStateFromController()
        if (islandShowing) {
            lyricIslandShowing = true
            when {
                !islandRect.isEmpty -> lyricIslandRect.set(islandRect)
                !savedIslandRectBeforeClockHide.isEmpty -> lyricIslandRect.set(savedIslandRectBeforeClockHide)
                else -> lyricIslandRect.setEmpty()
            }
        } else if (IslandTransitionPolicy.shouldHoldPreviousIslandOnReturn(
                hadIslandBeforeHide = hadIslandBeforeClockHide,
                nowIslandShowing = false,
                hasSavedRect = !savedIslandRectBeforeClockHide.isEmpty,
                wasHiddenByIsland = wasHiddenByIslandBeforeClockHide
            )
        ) {
            lyricIslandShowing = true
            lyricIslandRect.set(savedIslandRectBeforeClockHide)
            scheduleLyricIslandRelease(IslandTransitionPolicy.SHADE_RETURN_ISLAND_HOLD_MS)
        } else {
            lyricIslandShowing = false
            lyricIslandRect.setEmpty()
        }
        hadIslandBeforeClockHide = false
        wasHiddenByIslandBeforeClockHide = false
        val stillVisible = lyricViewRef?.get()?.let { it.visibility == View.VISIBLE && it.width > 0 } == true
        recalculateIslandAvoidance(animateWidth = config.animateClockSwitch && stillVisible)
    }

    private fun syncSystemClockVisibility(desired: Int): Boolean {
        val prevVisible = systemClockVisible
        systemClockDesiredVisibility = desired
        val nowVisible = (desired == View.VISIBLE)
        systemClockVisible = nowVisible
        if (prevVisible && !nowVisible) {
            onSystemClockHidden()
            return true
        }
        if (!prevVisible && nowVisible) {
            onSystemClockRestored()
            return true
        }
        return false
    }

    private inline fun runOnMain(crossinline block: () -> Unit) {
        if (Looper.myLooper() === Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post { block() }
        }
    }

    private val islandSettleRecalcRunnable = Runnable {
        refreshIslandStateFromController()
        val prevTooTight = islandTooTight
        val animate = config.animateClockSwitch && systemClockVisible
        val lyricView = lyricViewRef?.get()
        if (islandShowing) {
            cancelPendingLyricIslandRelease()
            val prevEffective = lyricIslandShowing
            lyricIslandShowing = true
            if (!islandRect.isEmpty) lyricIslandRect.set(islandRect)
            if (systemClockVisible || lyricView?.visibility != View.VISIBLE) {
                recalculateIslandAvoidance(animateWidth = animate)
            }
            if (lyricWantsVisible || lyricView?.visibility == View.VISIBLE) {
                applyVisibilityImmediate(
                    animate = animate && (prevEffective != lyricIslandShowing || prevTooTight != islandTooTight),
                    gentle = true
                )
            }
        } else if (!lyricIslandReleasePending && (systemClockVisible || lyricView?.visibility != View.VISIBLE)) {
            val prevEffective = lyricIslandShowing
            lyricIslandShowing = false
            lyricIslandRect.setEmpty()
            recalculateIslandAvoidance(animateWidth = animate)
            if (lyricWantsVisible || lyricView?.visibility == View.VISIBLE) {
                applyVisibilityImmediate(
                    animate = animate && (prevEffective != lyricIslandShowing || prevTooTight != islandTooTight),
                    gentle = true
                )
            }
        }
    }

    /**
     * Stage 1: Lightweight status bar capture hook (does NOT modify any UI during boot).
     */
    private var captureHooked = false

    fun installCaptureHook() {
        if (captureHooked) return
        val sbCls = findClassOrNull("com.android.systemui.statusbar.phone.MiuiPhoneStatusBarView")
            ?: findClassOrNull("com.android.systemui.statusbar.phone.PhoneStatusBarView")
            ?: return

        try {
            val ok = HookBridge.hookAfter(sbCls, "onAttachedToWindow") { thisObj, _ ->
                val view = thisObj as? ViewGroup ?: return@hookAfter
                capturedStatusBarRef = WeakReference(view)
                if (stage2Activated) pendingBarBinding.schedule(view)
            }
            if (ok) {
                captureHooked = true
                HookBridge.log("Stage 1 capture hook installed on ${sbCls.simpleName}.onAttachedToWindow")
            }
        } catch (t: Throwable) {
            recordError("installCaptureHook", t)
        }
    }

    /**
     * Stage 2: Called strictly AFTER boot completes & user unlocks.
     */
    private fun resolveTintMethods() {
        val dispatcher = findClassOrNull("com.android.systemui.plugins.DarkIconDispatcher")
        val ext = findClassOrNull("com.android.systemui.statusbar.DarkIconDispatcherExt")
        getTintMethod = DarkAreaResolver.find(dispatcher, "getTint", Integer.TYPE)
        isInAreasMethod = DarkAreaResolver.find(dispatcher, "isInAreas")
        darkIntensityMethod = DarkAreaResolver.find(ext, "getDarkIntensity", java.lang.Float.TYPE)
    }

    private fun bindBar(bar: ViewGroup) {
        if (boundBar?.get() === bar && (!config.enabled || lyricViewRef?.get()?.isAttachedToWindow == true)) {
            onStatusBarAttached?.invoke(bar)
            return
        }
        releaseBar()
        boundBar = WeakReference(bar)
        bar.addOnAttachStateChangeListener(barLifecycle)
        statusBarBound = true
        systemIconAreaRef = findViewByName(bar, "system_icon_area")?.let { WeakReference(it) }
        cutoutSpaceRef = findViewByName(bar, "cutout_space_view")?.let { WeakReference(it) }
        if (config.enabled) attachLyricView(bar)
        // The clock is also the tint source and capsule replacement target without lyrics.
        if (clockRef?.get() == null) {
            val clock = findViewByName(bar, "clock") as? TextView
            if (clock != null) {
                clockRef = WeakReference(clock)
                hasClockPolicyFields = HookBridge.findFieldOrNull(clock.javaClass, "mPolicyVisibility") != null
                systemClockDesiredVisibility = readSystemClockVisibility(clock)
                systemClockVisible = systemClockDesiredVisibility == View.VISIBLE
                syncTintFromClock(clock)
            }
        }
        installTintReconciler(bar)
        bindLiveIslandController(bar)
        onStatusBarAttached?.invoke(bar)
        refreshSafeWidth()
        recalculateIslandAvoidance()
        if (externalClockVisible || lyricWantsVisible) applyVisibilityImmediate(animate = false)
        onStatusChanged()
    }

    private fun releaseBar() {
        val bar = boundBar?.get()
        if (bar != null) pendingBarBinding.cancel(bar)
        mainHandler.removeCallbacks(islandSettleRecalcRunnable)
        mainHandler.removeCallbacks(postDispatchTintReconcileRunnable)
        tintPosted.set(false)
        bar?.removeOnAttachStateChangeListener(barLifecycle)
        val tree = tintPreDrawOwner?.get()?.takeIf { it.isAlive } ?: bar?.viewTreeObserver
        tintPreDrawListener?.let { if (tree?.isAlive == true) tree.removeOnPreDrawListener(it) }
        tintPreDrawListener = null
        tintPreDrawOwner = null
        tintLayoutOwner?.get()?.removeOnLayoutChangeListener(tintLayoutListener)
        tintLayoutOwner = null
        textTint.reset()
        lastAppliedTint = 0
        val proxy = registeredIslandProxy
        val controller = islandControllerRef?.get()
        if (controller != null && proxy != null) runCatching {
            HookBridge.callMethod(controller, "removeOnIslandStatusChangedListener", proxy)
        }
        islandListenerRegistered = false
        registeredIslandProxy = null
        islandControllerRef = null
        releaseLyricView()
        clockRef?.get()?.let { clock ->
            if (externalClockVisible || lyricWantsVisible) {
                applyClockVisibility(clock, systemClockDesiredVisibility, false)
            }
        }
        clockRef = null
        systemIconAreaRef = null
        cutoutSpaceRef = null
        if (boundBar != null) {
            boundBar = null
            statusBarBound = false
            onBarDetached?.invoke()
            onStatusChanged()
        }
    }

    private fun releaseLyricView() {
        bindNotificationArea(null)
        stopWidthWatch?.invoke()
        stopWidthWatch = null
        cancelPendingLyricIslandRelease()
        appliedSlotState = LyricSlot.HIDDEN
        visibilityAnimGen++
        visibilityAnimTarget = null
        visibilityAnimDeadlineMs = 0L
        hadIslandBeforeClockHide = false
        wasHiddenByIslandBeforeClockHide = false
        savedIslandRectBeforeClockHide.setEmpty()
        lyricIslandShowing = false
        lyricIslandRect.setEmpty()
        lyricViewRef?.get()?.let { old ->
            old.onDisplayChanged = null
            old.animate().cancel()
            old.cancelWidthAnimation()
            old.setPlaybackActive(false)
            old.setMediaVisuals(null, 0xFFFFB240.toInt())
            old.clearContent()
            (old.parent as? ViewGroup)?.removeView(old)
        }
        lyricViewRef = null
        leftContainerRef = null
        widthDebugInfo = ""
    }

    private fun hookClockVisibility() {
        val clockCls = findClassOrNull("com.android.systemui.statusbar.views.MiuiClock") ?: return
        hasClockPolicyFields = HookBridge.findFieldOrNull(clockCls, "mPolicyVisibility") != null

        try {
            clockHooked = if (hasClockPolicyFields) {
                HookBridge.hookBeforeSkip(clockCls, "updateClockVisibility") { thisObj, _ ->
                    try {
                        val view = thisObj as? TextView ?: return@hookBeforeSkip false
                        if (!adoptClockIfCurrent(view)) return@hookBeforeSkip false
                        val desired = readSystemClockVisibility(view)
                        val clockToggled = syncSystemClockVisibility(desired)
                        val shouldShowLyric = lyricViewRef?.get() != null && computeShouldShowLyric()
                        val holdSlot = shouldHoldLyricSlot()
                        val target = ClockVisibilityPolicy.resolveTargetClockVisibility(
                            externalClockVisible = externalClockVisible,
                            shouldShowLyric = shouldShowLyric || holdSlot,
                            hideClockWithLyric = effectiveHideClockWithLyric,
                            systemDesiredVisibility = desired
                        )
                        val animate = config.animateClockSwitch && clockToggled
                        if (target != desired || lyricWantsVisible || lyricViewRef?.get()?.visibility == View.VISIBLE) {
                            applyVisibilityImmediate(animate = animate, gentle = clockToggled)
                        }
                        val holdClockGone = IslandTransitionPolicy.shouldHoldClockGoneWhileHiding(
                            hideClockWithLyrics = hideClockWithLyrics,
                            hidingAnimated = (activeVisibilityAnimTarget() == false),
                            systemDesiredVisibility = desired
                        )
                        target != desired || holdClockGone
                    } catch (_: Throwable) {
                        false
                    }
                }
            } else {
                HookBridge.hookAfter(clockCls, "updateClockVisibility") { thisObj, _ ->
                    try {
                        val view = thisObj as? TextView ?: return@hookAfter
                        if (!adoptClockIfCurrent(view)) return@hookAfter
                        val clockToggled = syncSystemClockVisibility(view.visibility)
                        if (externalClockVisible || lyricWantsVisible || lyricViewRef?.get()?.visibility == View.VISIBLE) {
                            applyVisibilityImmediate(
                                animate = config.animateClockSwitch && clockToggled,
                                gentle = clockToggled
                            )
                        }
                    } catch (_: Throwable) {
                    }
                }
            }
        } catch (t: Throwable) {
            recordError("hookMiuiClock.updateClockVisibility", t)
        }
    }

    private fun hookSharedTint() {
        val clockCls = findClassOrNull("com.android.systemui.statusbar.views.MiuiClock")
        try {
            // Note: In HyperOS 4 DarkIconDispatcherImpl.applyIconTint(), BOTH onDarkChanged() AND
            // onLightDarkTintChanged(lightColor, darkColor, useTint) are called sequentially.
            // Both mutate MiuiClock fields and call updateLightDarkTint$2; we unify both via syncTintFromClock().
            val ok1 = clockCls != null && HookBridge.hookAfter(
                clockCls,
                "onDarkChanged",
                ArrayList::class.java,
                Float::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!
            ) { thisObj, _ ->
                try {
                    val view = thisObj as? TextView ?: return@hookAfter
                    if (!adoptClockIfCurrent(view)) return@hookAfter
                    syncTintFromClock(view, preferVisibleSample = false)
                    schedulePostDispatchTintReconcile()
                } catch (_: Throwable) {
                }
            }

            val ok2 = clockCls != null && HookBridge.hookAfter(
                clockCls,
                "onLightDarkTintChanged",
                Int::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!,
                Boolean::class.javaPrimitiveType!!
            ) { thisObj, _ ->
                try {
                    val view = thisObj as? TextView ?: return@hookAfter
                    if (!adoptClockIfCurrent(view)) return@hookAfter
                    syncTintFromClock(view, preferVisibleSample = false)
                    schedulePostDispatchTintReconcile()
                } catch (_: Throwable) {
                }
            }
            val dispatcherImplCls = findClassOrNull("com.android.systemui.statusbar.phone.DarkIconDispatcherImpl")
            val ok3 = if (dispatcherImplCls != null) {
                HookBridge.hookAfter(dispatcherImplCls, "applyIconTint") { _, _ ->
                    try {
                        // Clock callbacks already applied the immediate color. Coalesce all sibling
                        // sampling, including repeated main-thread dispatches, into one posted pass.
                        schedulePostDispatchTintReconcile()
                    } catch (_: Throwable) {
                    }
                }
            } else {
                false
            }
            darkHooked = ok1 || ok2 || ok3
        } catch (t: Throwable) {
            recordError("hookMiuiClock.dark", t)
        }
    }

    /**
     * Hooks StatusBarIslandControllerImpl$IslandStateHandler.islandUpdate(boolean, boolean) (33 insns).
     * This is the exact single dispatch point called by DynamicIslandController on every show, hide,
     * and capsule resize, holding both `islandShowing: Boolean` and `islandRect: Rect` (screen coords).
     */
    private fun hookIslandStateHandlerMinimal() {
        val handlerCls = findClassOrNull(
            "com.android.systemui.statusbar.StatusBarIslandControllerImpl\$IslandStateHandler"
        ) ?: return

        try {
            val ok = HookBridge.hookAfter(
                handlerCls,
                "islandUpdate",
                Boolean::class.javaPrimitiveType!!,
                Boolean::class.javaPrimitiveType!!
            ) { thisObj, _ ->
                try {
                    val showing = getBooleanFieldOrDefault(thisObj, "islandShowing", false)
                    val rectObj = getObjectFieldOrNull(thisObj, "islandRect") as? Rect
                    val rectCopy = if (rectObj != null) Rect(rectObj) else Rect()
                    runOnMain {
                        if (stage2Activated && !islandListenerRegistered) onIslandStateUpdated(showing, rectCopy)
                    }
                } catch (_: Throwable) {
                }
            }
            if (ok) {
                islandHooked = true
                HookBridge.log("Stage 2 hooked IslandStateHandler.islandUpdate for exact HyperIsland avoidance")
            }
        } catch (t: Throwable) {
            recordError("hookIslandStateHandlerMinimal", t)
        }
    }

    /**
     * Hooks MiuiIslandMediaControllerImpl.addDynamicIslandView(...) AFTER user unlock so when
     * Left Super Island Lyric Mode + native music takeover is enabled, the duplicate centered
     * native Music Super Island is suppressed cleanly while ALL other apps' Super Islands
     * (takeout, timer, taxi, call, charge) continue working untouched.
     */
    private fun hookMediaIslandTakeoverMinimal() {
        val mediaCtrlCls = findClassOrNull(
            "com.android.systemui.statusbar.notification.mediaisland.MiuiIslandMediaControllerImpl"
        ) ?: return
        val holderCls = findClassOrNull(
            "com.android.systemui.statusbar.notification.mediaisland.MiuiIslandMediaViewHolder"
        ) ?: return
        val mediaDataCls = findClassOrNull(
            "com.android.systemui.media.controls.shared.model.MediaData"
        ) ?: return

        try {
            val ok = HookBridge.hookBeforeSkip(
                mediaCtrlCls,
                "addDynamicIslandView",
                holderCls,
                holderCls,
                mediaDataCls
            ) { thisObj, args ->
                if (thisObj != null) {
                    mediaIslandControllerRef = WeakReference(thisObj)
                    lastMediaHolderRef = args.getOrNull(0)?.let { WeakReference(it) }
                    lastMediaDummyHolderRef = args.getOrNull(1)?.let { WeakReference(it) }
                    lastMediaDataRef = args.getOrNull(2)?.let { WeakReference(it) }
                }
                val suppress = shouldSuppressNativeMusicIsland()
                if (suppress && thisObj != null) {
                    suppressExistingNativeMusicIsland(thisObj, force = false)
                }
                suppress
            }
            if (ok) {
                mediaIslandTakeoverHooked = true
                HookBridge.log("Stage 2 hooked MiuiIslandMediaControllerImpl.addDynamicIslandView for Left Island takeover")
            }
        } catch (t: Throwable) {
            recordError("hookMediaIslandTakeoverMinimal", t)
        }
    }

    private fun shouldSuppressNativeMusicIsland(): Boolean =
        config.enabled && config.leftIsland.enabled && config.leftIsland.takeoverNativeMusicIsland

    private fun suppressExistingNativeMusicIsland(ctrl: Any, force: Boolean) {
        try {
            val key = getObjectFieldOrNull(ctrl, "currentKey") as? String
            if (key.isNullOrBlank()) return
            if (!force && key == lastSuppressedMediaKey) return
            val pluginCtrl = getObjectFieldOrNull(ctrl, "dynamicIslandPluginController") ?: return
            lastSuppressedMediaKey = key
            HookBridge.callMethod(pluginCtrl, "removeDynamicIslandView", key, false)
            HookBridge.log("Suppressed duplicate center Music Super Island (key=$key)")
        } catch (_: Throwable) {
        }
    }

    /**
     * Hooks lightweight PhoneStatusBarView.dispatchTouchEvent(MotionEvent) (17 insns) AFTER user unlock
     * to detect crisp taps on the Left Super Island lyric capsule without interfering with HyperOS
     * status bar pull-down gestures (Notification Shade / Control Center).
     */
    private fun hookStatusBarTapMinimal() {
        val sbCls = findClassOrNull("com.android.systemui.statusbar.phone.PhoneStatusBarView")
            ?: findClassOrNull("com.android.systemui.statusbar.phone.MiuiPhoneStatusBarView")
            ?: return

        try {
            HookBridge.hookAfter(sbCls, "dispatchTouchEvent", MotionEvent::class.java) { thisObj, args ->
                try {
                    if (!config.enabled || !config.leftIsland.enabled ||
                        config.leftIsland.clickAction == LeftIslandClickAction.NONE
                    ) {
                        tapArmed = false
                        return@hookAfter
                    }
                    val sb = thisObj as? View ?: return@hookAfter
                    if (sb !== capturedStatusBarRef?.get()) return@hookAfter
                    val lv = lyricViewRef?.get() ?: return@hookAfter
                    if (lv.visibility != View.VISIBLE || lv.width <= 0) {
                        tapArmed = false
                        return@hookAfter
                    }
                    val ev = args.getOrNull(0) as? MotionEvent ?: return@hookAfter
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            lv.getLocationOnScreen(tapLocBuf)
                            val density = lv.resources.displayMetrics.density
                            val pad = 5f * density
                            val rx = ev.rawX
                            val ry = ev.rawY
                            val inside = rx >= (tapLocBuf[0] - pad) &&
                                rx <= (tapLocBuf[0] + lv.width + pad) &&
                                ry >= 0f &&
                                ry <= (tapLocBuf[1] + lv.height + pad)
                            if (inside) {
                                cachedTouchSlopPx = ViewConfiguration.get(lv.context).scaledTouchSlop.toFloat()
                                tapArmed = true
                                tapDownX = rx
                                tapDownY = ry
                                tapDownMs = ev.eventTime
                            } else {
                                tapArmed = false
                            }
                        }
                        MotionEvent.ACTION_MOVE -> {
                            if (tapArmed) {
                                if (abs(ev.rawX - tapDownX) > cachedTouchSlopPx ||
                                    abs(ev.rawY - tapDownY) > cachedTouchSlopPx
                                ) {
                                    tapArmed = false
                                }
                            }
                        }
                        MotionEvent.ACTION_CANCEL -> tapArmed = false
                        MotionEvent.ACTION_UP -> {
                            if (tapArmed) {
                                tapArmed = false
                                val dur = ev.eventTime - tapDownMs
                                if (dur in 0L..380L &&
                                    abs(ev.rawX - tapDownX) <= cachedTouchSlopPx &&
                                    abs(ev.rawY - tapDownY) <= cachedTouchSlopPx
                                ) {
                                    mainHandler.post { onLeftIslandClicked?.invoke() }
                                }
                            }
                        }
                    }
                } catch (_: Throwable) {
                }
            }
            HookBridge.log("Stage 2 hooked PhoneStatusBarView.dispatchTouchEvent for Left Island tap interaction")
        } catch (t: Throwable) {
            recordError("hookStatusBarTapMinimal", t)
        }
    }

    /**
     * Opens HyperOS 4 Control Center directly via ControlCenterImpl.expand(true),
     * falling back to Android StatusBarManager.expandSettingsPanel().
     */
    fun openHyperOsControlCenter(context: Context): Boolean {
        try {
            val mediaCtrl = mediaIslandControllerRef?.get()
            val pluginCtrl = getObjectFieldOrNull(mediaCtrl, "dynamicIslandPluginController")
            val controlCenter = getObjectFieldOrNull(pluginCtrl, "controlCenter")
            if (controlCenter != null) {
                HookBridge.callMethod(controlCenter, "expand", true)
                return true
            }
        } catch (_: Throwable) {
        }
        return try {
            val sbm = context.getSystemService("statusbar") ?: return false
            try {
                HookBridge.callMethod(sbm, "expandSettingsPanel")
                true
            } catch (_: Throwable) {
                HookBridge.callMethod(sbm, "expandSettingsPanel", null)
                true
            }
        } catch (t: Throwable) {
            HookBridge.logError("openHyperOsControlCenter failed", t)
            false
        }
    }

    private fun restoreNativeMusicIslandIfCached() {
        lastSuppressedMediaKey = ""
        val ctrl = mediaIslandControllerRef?.get() ?: return
        val h1 = lastMediaHolderRef?.get() ?: getObjectFieldOrNull(ctrl, "miuiPlayerHolder") ?: return
        val h2 = lastMediaDummyHolderRef?.get() ?: getObjectFieldOrNull(ctrl, "miuiDummyPlayerHolder") ?: return
        val md = lastMediaDataRef?.get() ?: getObjectFieldOrNull(ctrl, "topMediaData") ?: return
        try {
            HookBridge.callMethod(ctrl, "addDynamicIslandView", h1, h2, md)
            HookBridge.log("Restored native center Music Super Island after disabling takeover")
        } catch (_: Throwable) {
        }
    }

    private fun attachLyricView(statusBar: ViewGroup) {
        if (!config.enabled) return
        releaseLyricView()
        try {
            val leftContainer = findViewByName(statusBar, "phone_status_bar_left_container") as? LinearLayout
                ?: return
            val clock = findViewByName(leftContainer, "clock") as? TextView
                ?: findViewByName(statusBar, "clock") as? TextView
                ?: return
            for (i in leftContainer.childCount - 1 downTo 0) {
                if (leftContainer.getChildAt(i).tag == LYRIC_VIEW_TAG) {
                    leftContainer.removeViewAt(i)
                }
            }

            val lyricView = BilingualLyricView(statusBar.context).apply {
                tag = LYRIC_VIEW_TAG
                visibility = View.GONE
                setBaseTypeface(clock.typeface)
                applyConfig(config)
                setMediaVisuals(lastArtwork, lastAccentColor)
                setPlaybackActive(lastPlaybackActive)
                setScreenInteractive(this@HyperOsStatusBarHook.screenInteractive)
                // Keep non-clickable so PhoneStatusBarView pull-down gesture is never blocked;
                // taps are handled cleanly via PhoneStatusBarView.dispatchTouchEvent hook.
                isClickable = false
            }

            val clockLp = clock.layoutParams as? ViewGroup.MarginLayoutParams
            val density = statusBar.resources.displayMetrics.density
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginStart = clockLp?.marginStart ?: (2 * density).roundToInt()
                marginEnd = (4 * density).roundToInt()
            }

            val clockIndex = leftContainer.indexOfChild(clock)
            val insertIndex = if (clockIndex >= 0) clockIndex + 1 else 0
            leftContainer.addView(lyricView, insertIndex, lp)

            watchWidthLayout(lyricView)
            leftContainerRef = WeakReference(leftContainer)
            clockRef = WeakReference(clock)
            bindNotificationArea(PhoneNotificationArea.resolve(statusBar)?.area)
            lyricViewRef = WeakReference(lyricView)
            lyricView.onDisplayChanged = {
                if (lyricViewRef?.get() === lyricView) onLyricDisplayChanged?.invoke()
            }

            systemClockDesiredVisibility = readSystemClockVisibility(clock)
            systemClockVisible = (systemClockDesiredVisibility == View.VISIBLE)
            lyricIslandShowing = islandShowing
            lyricIslandRect.set(islandRect)

            textTint.reset()
            lastAppliedTint = 0 // The new lyric view has not received any tint yet.
            syncTintFromClock(clock)
            HookBridge.log("Stage 2 attached BilingualLyricView into phone_status_bar_left_container (idx=$insertIndex)")
        } catch (t: Throwable) {
            recordError("attachLyricView", t)
        }
    }

    /**
     * Locates the live StatusBarIslandControllerImpl instance directly from MiuiPhoneStatusBarView's
     * NotificationIconContainerInject._islandMonitor or MiuiStatusIconContainer._islandMonitor,
     * immediately reads current islandShowing + islandRect (never missing pre-existing islands!),
     * and registers an official OnIslandStatusChangedListener dynamic proxy natively.
     */
    private fun bindLiveIslandController(statusBar: ViewGroup) {
        try {
            var controller: Any? = null

            // Path 1: MiuiPhoneStatusBarView.mNotificationIconAreaInner -> mInject -> _islandMonitor -> islandController
            val notifInner = getObjectFieldOrNull(statusBar, "mNotificationIconAreaInner")
            val notifInject = getObjectFieldOrNull(notifInner, "mInject")
            val notifMonitor = getObjectFieldOrNull(notifInject, "_islandMonitor")
            controller = getObjectFieldOrNull(notifMonitor, "islandController")

            // Path 2: MiuiPhoneStatusBarView.mStatusBarStatusIcons -> _islandMonitor -> islandController
            if (controller == null) {
                val statusIcons = getObjectFieldOrNull(statusBar, "mStatusBarStatusIcons")
                val iconMonitor = getObjectFieldOrNull(statusIcons, "_islandMonitor")
                controller = getObjectFieldOrNull(iconMonitor, "islandController")
            }

            // Path 3: Recursive scan of statusBar view tree for any view holding _islandMonitor or mInject._islandMonitor
            if (controller == null) {
                controller = findIslandControllerInTree(statusBar)
            }

            if (controller == null) {
                islandDebugInfo = "待命中 (未找到 controller，走 Hook 兜底)"
                return
            }

            // Prefer one authoritative event source. The proxy is only for ROMs without islandUpdate.
            if (islandHooked && !islandListenerRegistered) {
                islandControllerRef = WeakReference(controller)
                syncInitialIslandStateFromController(controller)
                return
            }
            // Avoid duplicate registration on same controller instance
            if (islandListenerRegistered && islandControllerRef?.get() === controller) {
                syncInitialIslandStateFromController(controller)
                return
            }

            // Unregister previous proxy if statusBar was re-created
            val prevCtrl = islandControllerRef?.get()
            val prevProxy = registeredIslandProxy
            if (prevCtrl != null && prevProxy != null) {
                try {
                    HookBridge.callMethod(prevCtrl, "removeOnIslandStatusChangedListener", prevProxy)
                } catch (_: Throwable) {
                }
            }

            val listenerIface = findClassOrNull("com.android.systemui.statusbar.OnIslandStatusChangedListener")
            if (listenerIface != null) {
                val proxy = Proxy.newProxyInstance(
                    classLoader,
                    arrayOf(listenerIface)
                ) { p, method, args ->
                    when (method.name) {
                        "hashCode" -> System.identityHashCode(p)
                        "equals" -> p === args?.getOrNull(0)
                        "toString" -> "HyperLyricIslandListener"
                        "onIslandStatusChanged" -> {
                            val showing = (args?.getOrNull(0) as? Boolean) ?: false
                            mainHandler.post { if (registeredIslandProxy === p) onIslandStatusOnlyUpdated(showing) }
                            null
                        }
                        "onIslandSizeChanged" -> {
                            val rectObj = args?.getOrNull(0) as? Rect
                            val copy = if (rectObj != null) Rect(rectObj) else Rect()
                            mainHandler.post { if (registeredIslandProxy === p) onIslandRectOnlyUpdated(copy) }
                            null
                        }
                        else -> null
                    }
                }
                HookBridge.callMethod(controller, "addOnIslandStatusChangedListener", proxy)
                islandControllerRef = WeakReference(controller)
                registeredIslandProxy = proxy
                islandListenerRegistered = true
                HookBridge.log("Registered native OnIslandStatusChangedListener proxy on live StatusBarIslandControllerImpl")
            }

            syncInitialIslandStateFromController(controller)
        } catch (t: Throwable) {
            recordError("bindLiveIslandController", t)
        }
    }

    private fun findIslandControllerInTree(view: View): Any? {
        val directMon = getObjectFieldOrNull(view, "_islandMonitor")
        getObjectFieldOrNull(directMon, "islandController")?.let { return it }
        val inj = getObjectFieldOrNull(view, "mInject")
        val injMon = getObjectFieldOrNull(inj, "_islandMonitor")
        getObjectFieldOrNull(injMon, "islandController")?.let { return it }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findIslandControllerInTree(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun refreshIslandStateFromController() {
        val ctrl = islandControllerRef?.get() ?: return
        val stateHandler = getObjectFieldOrNull(ctrl, "islandStateHandler") ?: return
        val prevShowing = islandShowing
        val prevRect = Rect(islandRect)
        islandShowing = getBooleanFieldOrDefault(stateHandler, "islandShowing", islandShowing)
        val rectObj = getObjectFieldOrNull(stateHandler, "islandRect") as? Rect
        if (!islandShowing) {
            islandRect.setEmpty()
        } else if (rectObj != null) {
            islandRect.set(rectObj)
        }
        if (prevShowing != islandShowing || prevRect != islandRect) {
            dispatchingIslandChange = true
            try {
                onIslandChanged?.invoke(islandShowing, Rect(islandRect))
            } finally {
                dispatchingIslandChange = false
            }
        }
    }

    private fun syncInitialIslandStateFromController(controller: Any) {
        try {
            val stateHandler = getObjectFieldOrNull(controller, "islandStateHandler") ?: return
            val showing = getBooleanFieldOrDefault(stateHandler, "islandShowing", false)
            val rectObj = getObjectFieldOrNull(stateHandler, "islandRect") as? Rect
            val copy = if (rectObj != null) Rect(rectObj) else Rect()
            onIslandStateUpdated(showing, copy)
        } catch (_: Throwable) {
        }
    }

    private fun onIslandStatusOnlyUpdated(showing: Boolean) {
        val rectCopy = if (!showing) {
            Rect()
        } else {
            // Pull freshest rect directly from islandStateHandler if available
            val ctrl = islandControllerRef?.get()
            val handler = getObjectFieldOrNull(ctrl, "islandStateHandler")
            val liveRect = getObjectFieldOrNull(handler, "islandRect") as? Rect
            if (liveRect != null && !liveRect.isEmpty) Rect(liveRect) else Rect(islandRect)
        }
        onIslandStateUpdated(showing, rectCopy)
    }

    private fun onIslandRectOnlyUpdated(rect: Rect) {
        // Read authoritative islandShowing from islandStateHandler so a trailing size callback
        // after island dismiss NEVER resurrects islandShowing = true!
        val ctrl = islandControllerRef?.get()
        val handler = getObjectFieldOrNull(ctrl, "islandStateHandler")
        val authoritativeShowing = if (handler != null) {
            getBooleanFieldOrDefault(handler, "islandShowing", islandShowing)
        } else {
            islandShowing
        }
        onIslandStateUpdated(authoritativeShowing, rect)
    }

    private fun onIslandStateUpdated(showing: Boolean, rect: Rect) {
        if (hasClockPolicyFields && stage2Activated && config.enabled) {
            clockRef?.get()?.let { syncSystemClockVisibility(readSystemClockVisibility(it)) }
        }
        val stateChanged = (islandShowing != showing)
        val rectChanged = (islandRect != rect)
        val lyricNeedsSync = stage2Activated && config.enabled && showing &&
            (!lyricIslandShowing || (!rect.isEmpty && rect != lyricIslandRect))
        if (!stateChanged && !rectChanged && !lyricNeedsSync) return

        val prevTooTight = islandTooTight
        islandShowing = showing
        islandRect.set(rect)
        if (stateChanged || rectChanged) {
            dispatchingIslandChange = true
            try {
                onIslandChanged?.invoke(showing, Rect(rect))
            } finally {
                dispatchingIslandChange = false
            }
        }

        val lyricView = lyricViewRef?.get()
        if (stage2Activated && config.enabled && lyricView != null) {
            val isFadingOut = activeVisibilityAnimTarget() == false
            if (showing) {
                cancelPendingLyricIslandRelease()
                if (systemClockVisible || !isFadingOut) {
                    val prevEffective = lyricIslandShowing
                    lyricIslandShowing = true
                    // Keep the prior non-empty rect briefly if HyperOS fires showing=true before rect settles.
                    if (!rect.isEmpty) lyricIslandRect.set(rect)
                    if (systemClockVisible || lyricView.visibility != View.VISIBLE) {
                        recalculateIslandAvoidance(animateWidth = config.animateClockSwitch && systemClockVisible)
                    }
                    if (lyricWantsVisible || lyricView.visibility == View.VISIBLE) {
                        val visibilityFactorChanged = (prevEffective != lyricIslandShowing) ||
                            (prevTooTight != islandTooTight) || !systemClockVisible
                        applyVisibilityImmediate(
                            animate = config.animateClockSwitch && visibilityFactorChanged,
                            gentle = true
                        )
                    }
                    if (!systemClockVisible && lyricView.visibility != View.VISIBLE) {
                        recalculateIslandAvoidance(animateWidth = false)
                    }
                }
            } else {
                val defer = IslandTransitionPolicy.shouldDeferIslandRelease(
                    wasLyricIslandShowing = lyricIslandShowing,
                    nowIslandShowing = false,
                    systemClockVisible = systemClockVisible
                )
                if (defer) {
                    if (!lyricIslandReleasePending) {
                        scheduleLyricIslandRelease(IslandTransitionPolicy.ISLAND_RELEASE_DEBOUNCE_MS)
                    }
                } else {
                    cancelPendingLyricIslandRelease()
                    if (systemClockVisible || !isFadingOut) {
                        val prevEffective = lyricIslandShowing
                        lyricIslandShowing = false
                        lyricIslandRect.setEmpty()
                        // Never snap-widen a lyric that is currently visible and about to fade out into the shade.
                        if (systemClockVisible || lyricView.visibility != View.VISIBLE) {
                            recalculateIslandAvoidance(animateWidth = config.animateClockSwitch && systemClockVisible)
                        }
                        if (lyricWantsVisible || lyricView.visibility == View.VISIBLE) {
                            val visibilityFactorChanged = (prevEffective != lyricIslandShowing) ||
                                (prevTooTight != islandTooTight) || !systemClockVisible
                            applyVisibilityImmediate(
                                animate = config.animateClockSwitch && visibilityFactorChanged,
                                gentle = true
                            )
                        }
                        if (!systemClockVisible && lyricView.visibility != View.VISIBLE) {
                            recalculateIslandAvoidance(animateWidth = false)
                        }
                    }
                }
            }
        }

        if (stateChanged || rectChanged || prevTooTight != islandTooTight) {
            onStatusChanged()
        }

        mainHandler.removeCallbacks(islandSettleRecalcRunnable)
        if (showing) {
            mainHandler.postDelayed(islandSettleRecalcRunnable, 280L)
            mainHandler.postDelayed(islandSettleRecalcRunnable, 650L)
        }
    }

    private var dispatchingIslandChange: Boolean = false
    private var externalLyricMaxWidthPx: Int? = null
    private var externalLyricIslandMaxWidthPx: Int? = null
    private var lastExternalIslandBudgetPx: Int? = null

    internal fun setExternalLyricBudget(restingMaxPx: Int?, islandMaxPx: Int?) {
        val normResting = restingMaxPx?.coerceAtLeast(0)
        val normIsland = if (normResting != null) islandMaxPx?.coerceAtLeast(0) else null
        if (normResting == null) {
            lastExternalIslandBudgetPx = null
        } else if (normIsland != null) {
            lastExternalIslandBudgetPx = normIsland
        }
        val restingChanged = externalLyricMaxWidthPx != normResting
        val islandChanged = externalLyricIslandMaxWidthPx != normIsland
        if (!restingChanged && !islandChanged) return
        externalLyricMaxWidthPx = normResting
        externalLyricIslandMaxWidthPx = normIsland
        if (restingChanged) {
            refreshSafeWidth()
        }
        // When called synchronously from onIslandChanged inside onIslandStateUpdated /
        // refreshIslandStateFromController, the caller immediately runs recalculateIslandAvoidance
        // and applyVisibilityImmediate with full debounce and width-animation handling.
        if (dispatchingIslandChange) return
        val lyricView = lyricViewRef?.get() ?: return
        val fadingOut = !systemClockVisible && lyricView.visibility == View.VISIBLE
        if (!fadingOut) {
            val prevTooTight = islandTooTight
            val animateW = config.animateClockSwitch && systemClockVisible && islandChanged && lyricIslandShowing
            recalculateIslandAvoidance(animateWidth = animateW)
            if ((prevTooTight != islandTooTight || appliedSlotState != lyricView.lyricSlotState) &&
                (lyricWantsVisible || lyricView.visibility == View.VISIBLE)
            ) {
                applyVisibilityImmediate(animate = config.animateClockSwitch && systemClockVisible, gentle = true)
            }
        }
    }

    private fun recalculateIslandAvoidance(animateWidth: Boolean = false) {
        val lyricView = lyricViewRef?.get() ?: return
        val leftContainer = leftContainerRef?.get() ?: return
        val density = leftContainer.resources.displayMetrics.density
        val modeTag = if (islandListenerRegistered) "直连" else "Hook"

        if (!lyricIslandShowing) {
            islandTooTight = false
            lastExternalIslandBudgetPx = null
            lyricView.setIslandConstraint(active = false, maxWidthPx = Int.MAX_VALUE, animate = animateWidth)
            val takeoverTag = if (shouldSuppressNativeMusicIsland() && mediaIslandTakeoverHooked) " · 已接管左置音乐岛" else ""
            islandDebugInfo = "未显示 ($modeTag$takeoverTag)"
            return
        }

        if (config.islandAvoidanceMode == IslandAvoidanceMode.NONE) {
            // NONE skips native avoidance. An ordered zone can still have no drawable slot.
            val orderedLimit = externalLyricIslandMaxWidthPx ?: lastExternalIslandBudgetPx
            islandTooTight = orderedLimit != null && orderedLimit < lyricView.minimumSlotPx
            lyricView.setIslandConstraint(active = false, maxWidthPx = Int.MAX_VALUE, animate = animateWidth)
            islandDebugInfo = "显示中 [${lyricIslandRect.left},${lyricIslandRect.right}] · 已关闭避让"
            return
        }

        if (config.islandAvoidanceMode == IslandAvoidanceMode.HIDE) {
            islandTooTight = false
            lyricView.setIslandConstraint(active = true, maxWidthPx = Int.MAX_VALUE, animate = animateWidth)
            islandDebugInfo = "显示中 [${lyricIslandRect.left},${lyricIslandRect.right}] · 已暂隐歌词"
            return
        }

        // Unified status bar ordering provides both the resting safe width and the live
        // island-constrained width for whichever side holds the lyric, preserving smooth
        // BilingualLyricView width animations and the same minimum as native placement.
        val extResting = externalLyricMaxWidthPx
        if (extResting != null) {
            val extIsland = externalLyricIslandMaxWidthPx ?: lastExternalIslandBudgetPx
            if (extIsland != null) {
                val minReadableWidthPx = lyricView.minimumSlotPx
                val gapDp = (extIsland / density).roundToInt()
                if (extIsland < minReadableWidthPx) {
                    islandTooTight = true
                    lyricView.setIslandConstraint(active = true, maxWidthPx = minReadableWidthPx, animate = animateWidth)
                    islandDebugInfo = "显示中 [${lyricIslandRect.left}..${lyricIslandRect.right}] 空间仅 ${gapDp}dp · 自动暂隐"
                } else {
                    islandTooTight = false
                    lyricView.setIslandConstraint(active = true, maxWidthPx = extIsland, animate = animateWidth)
                    islandDebugInfo = "显示中 [${lyricIslandRect.left}..${lyricIslandRect.right}] · 避让限宽 ${gapDp}dp"
                }
                return
            }
            if (lyricIslandRect.isEmpty || lyricIslandRect.width() <= 0) {
                val fallbackW = (leftContainer.resources.displayMetrics.widthPixels * 0.25f)
                    .roundToInt()
                    .coerceAtMost(extResting)
                islandTooTight = false
                lyricView.setIslandConstraint(active = true, maxWidthPx = fallbackW, animate = animateWidth)
                islandDebugInfo = "显示中 (等待矩形) · 缩窄至 ${(fallbackW / density).roundToInt()}dp"
                return
            }
            islandTooTight = false
            lyricView.setIslandConstraint(active = false, maxWidthPx = Int.MAX_VALUE, animate = animateWidth)
            return
        }

        // IslandAvoidanceMode.SHRINK: compute exact pixel gap between lyric start and HyperIsland rect
        if (lyricIslandRect.isEmpty || lyricIslandRect.width() <= 0) {
            val fallbackW = (leftContainer.resources.displayMetrics.widthPixels * 0.25f).roundToInt()
            islandTooTight = false
            lyricView.setIslandConstraint(active = true, maxWidthPx = fallbackW, animate = animateWidth)
            islandDebugInfo = "显示中 (等待矩形) · 缩窄至 ${(fallbackW / density).roundToInt()}dp"
            return
        }

        val loc = IntArray(2)
        val leftLoc = IntArray(2)
        leftContainer.getLocationOnScreen(leftLoc)
        // Strip transient IslandStretchAnimation translationX so width math matches HyperOS's own
        // NotificationContainerIslandMonitor (getLocationInWindowWithoutTransform).
        val baseLeftX = (leftLoc[0] - leftContainer.translationX).roundToInt()
        val lp = lyricView.layoutParams as? ViewGroup.MarginLayoutParams
        val isRtl = leftContainer.layoutDirection == View.LAYOUT_DIRECTION_RTL

        val notifArea = notifAreaRef?.get()
        val notifBeforeLyric = notifArea != null && notifArea.parent === leftContainer &&
            leftContainer.indexOfChild(notifArea) in 0 until leftContainer.indexOfChild(lyricView)
        val leadingNotifPx = if (!config.hideNotificationIcons && notifBeforeLyric && notifArea.visibility != View.GONE) {
            val nlp = notifArea.layoutParams as? ViewGroup.MarginLayoutParams
            notifArea.measuredWidth.coerceAtLeast(notifArea.width) +
                (nlp?.marginStart ?: 0) + (nlp?.marginEnd ?: 0)
        } else {
            0
        }

        val lyricStartX = if (hideClockWithLyrics) {
            // When hideClock is enabled, clock is GONE; if notifications are ordered ahead of
            // clock/lyric, advance past them instead of anchoring at leftContainer's edge.
            baseLeftX + leftContainer.paddingLeft + leadingNotifPx + (lp?.marginStart ?: 0)
        } else if (lyricView.visibility == View.VISIBLE && lyricView.width > 0) {
            lyricView.getLocationOnScreen(loc)
            (loc[0] - leftContainer.translationX).roundToInt()
        } else {
            val clock = clockRef?.get()
            val clockBeforeLyric = clock != null && clock.parent === leftContainer &&
                leftContainer.indexOfChild(clock) in 0 until leftContainer.indexOfChild(lyricView)
            val clockW = if (clockBeforeLyric && clock.visibility == View.VISIBLE) clock.width else 0
            baseLeftX + leftContainer.paddingLeft + leadingNotifPx + clockW + (lp?.marginStart ?: 0)
        }

        val safetyMarginPx = (4f * density).roundToInt()
        val minReadableWidthPx = lyricView.minimumSlotPx
        val coexistReservePx = if (!config.hideNotificationIcons && !notifBeforeLyric && notifArea?.parent === leftContainer) {
            val gridW = notifGridWidthProvider?.invoke() ?: 0
            if (gridW > 0) gridW + (6f * density).roundToInt() else 0
        } else {
            0
        }

        val gapPx = (if (!isRtl) {
            lyricIslandRect.left - lyricStartX - safetyMarginPx
        } else {
            val lyricEndX = baseLeftX + leftContainer.width - leftContainer.paddingRight - leadingNotifPx
            lyricEndX - lyricIslandRect.right - safetyMarginPx
        }) - coexistReservePx

        val gapDp = (gapPx / density).roundToInt()
        if (gapPx < minReadableWidthPx) {
            islandTooTight = true
            lyricView.setIslandConstraint(active = true, maxWidthPx = minReadableWidthPx, animate = animateWidth)
            islandDebugInfo = "显示中 [${lyricIslandRect.left}..${lyricIslandRect.right}] 空间仅 ${gapDp}dp · 自动暂隐"
        } else {
            islandTooTight = false
            lyricView.setIslandConstraint(active = true, maxWidthPx = gapPx, animate = animateWidth)
            islandDebugInfo = "显示中 [${lyricIslandRect.left}..${lyricIslandRect.right}] · 避让限宽 ${gapDp}dp"
        }
    }

    private fun watchWidthLayout(lyric: BilingualLyricView) {
        val refresh = Runnable {
            if (!lyric.isAttachedToWindow || lyricViewRef?.get() !== lyric) return@Runnable
            val previous = widthDebugInfo
            val wasTooTight = islandTooTight
            refreshSafeWidth()
            val fadingOut = !systemClockVisible && lyric.visibility == View.VISIBLE
            if ((islandShowing || lyricIslandShowing) && !fadingOut) {
                val animateW = config.animateClockSwitch && systemClockVisible && lyric.isAnimatingWidth()
                recalculateIslandAvoidance(animateWidth = animateW)
                updateWidthDebugInfo()
            }
            // The host still lays out when the lyric is GONE. Re-evaluate both edges of the
            // threshold, including ordinary non-island layouts and physical parent probes.
            if (lyricWantsVisible && (wasTooTight != islandTooTight || appliedSlotState != lyric.lyricSlotState)) {
                applyVisibilityImmediate(animate = config.animateClockSwitch && systemClockVisible, gentle = true)
            }
            if (previous != widthDebugInfo) onStatusChanged()
        }
        val layoutListener = ViewTreeObserver.OnGlobalLayoutListener {
            if (lyricViewRef?.get() !== lyric) return@OnGlobalLayoutListener
            // The same phone bar can change frames even with lyrics idle or the old frame GONE.
            boundBar?.get()?.let { bar ->
                val host = PhoneNotificationArea.resolve(bar)?.area
                if (host !== notifAreaRef?.get()) {
                    bindNotificationArea(host)
                    syncNotifAreaVisibility(computeShouldShowLyric() || shouldHoldLyricSlot())
                }
            }
            if (lyricWantsVisible || lyric.visibility == View.VISIBLE) {
                mainHandler.removeCallbacks(refresh)
                mainHandler.post(refresh)
            }
        }
        val attachListener = object : View.OnAttachStateChangeListener {
            private var observer: ViewTreeObserver? = null

            override fun onViewAttachedToWindow(v: View) {
                v.viewTreeObserver.also { observer = it }.addOnGlobalLayoutListener(layoutListener)
            }

            override fun onViewDetachedFromWindow(v: View) {
                (observer?.takeIf { it.isAlive } ?: v.viewTreeObserver).removeOnGlobalLayoutListener(layoutListener)
                observer = null
                mainHandler.removeCallbacks(refresh)
            }
        }
        lyric.addOnAttachStateChangeListener(attachListener)
        stopWidthWatch = {
            lyric.removeOnAttachStateChangeListener(attachListener)
            attachListener.onViewDetachedFromWindow(lyric)
        }
        if (lyric.isAttachedToWindow) attachListener.onViewAttachedToWindow(lyric)
    }

    private fun refreshSafeWidth() {
        val container = leftContainerRef?.get() ?: return
        val lyric = lyricViewRef?.get() ?: return
        val ext = externalLyricMaxWidthPx
        if (ext != null) {
            lyric.setAvailableSafeWidthPx(ext, ordered = true)
            updateWidthDebugInfo()
            return
        }
        val parent = container.parent as? ViewGroup ?: return
        val metrics = container.resources.displayMetrics
        val density = metrics.density
        val lp = container.layoutParams as? LinearLayout.LayoutParams
        val rtl = parent.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val parentLaidOut = parent.isLaidOut && parent.width > 0
        val containerStart = if (!parentLaidOut || !container.isLaidOut) {
            parent.paddingStart + (lp?.marginStart ?: 0)
        } else if (rtl) parent.width - container.right else container.left
        val lyricLp = lyric.layoutParams as? ViewGroup.MarginLayoutParams
        var leadingSpace = container.paddingStart + (lyricLp?.marginStart ?: 0)
        for (i in 0 until container.indexOfChild(lyric)) {
            val child = container.getChildAt(i)
            if (child.visibility == View.GONE || (hideClockWithLyrics && child === clockRef?.get()) ||
                (config.hideNotificationIcons && child === notifAreaRef?.get())
            ) continue
            val childLp = child.layoutParams as? ViewGroup.MarginLayoutParams
            leadingSpace += child.measuredWidth + (childLp?.marginStart ?: 0) + (childLp?.marginEnd ?: 0)
        }

        // Use the physical inset for wrap layouts: a sibling spacer's position can itself follow the lyric.
        val cutoutStart = if (parentLaidOut) {
            val spacer = cutoutSpaceRef?.get()?.takeIf {
                it.parent === parent && it.visibility == View.VISIBLE && it.width > 0 && it.isLaidOut &&
                    lp != null && (lp.width > 0 || (lp.width == 0 && lp.weight > 0f))
            }
            if (spacer != null) {
                if (rtl) parent.width - spacer.right else spacer.left
            } else {
                parent.getLocationInWindow(widthLocation)
                val parentX = widthLocation[0]
                val parentY = widthLocation[1]
                parent.rootWindowInsets?.displayCutout?.boundingRects?.asSequence()
                    ?.filter { it.top < parentY + parent.height && it.bottom > parentY }
                    ?.filter { if (rtl) parent.width - (it.left - parentX) > containerStart else it.right - parentX > containerStart }
                    ?.map { if (rtl) parent.width - (it.right - parentX) else it.left - parentX }
                    ?.minOrNull()
            }
        } else null
        val iconStart = if (parentLaidOut) {
            systemIconAreaRef?.get()?.let { firstSystemIconStart(it, parent, rtl) }
        } else null
        val notifArea = notifAreaRef?.get()
        val notifBeforeLyric = notifArea != null && notifArea.parent === container &&
            container.indexOfChild(notifArea) in 0 until container.indexOfChild(lyric)
        // The fullscreen frame is already counted by firstSystemIconStart, not a left sibling.
        val gridW = if (!config.hideNotificationIcons && !notifBeforeLyric && notifArea?.parent === container) {
            notifGridWidthProvider?.invoke() ?: 0
        } else {
            0
        }
        val result = resolveLyricWidthBudget(
            layoutWidth = lp?.width ?: ViewGroup.LayoutParams.WRAP_CONTENT,
            weight = lp?.weight ?: 0f,
            allocatedWidth = container.width.takeIf { parentLaidOut && container.isLaidOut },
            containerStart = containerStart,
            parentEnd = (if (parentLaidOut) parent.width else metrics.widthPixels) - parent.paddingEnd,
            estimatedWidth = ((if (parentLaidOut) parent.width else metrics.widthPixels) * 0.44f).roundToInt(),
            cutoutStart = cutoutStart,
            iconStart = iconStart,
            reservedWidth = leadingSpace + container.paddingEnd + (lyricLp?.marginEnd ?: 0) +
                (6 * density).roundToInt() + (if (gridW > 0) gridW + (6 * density).roundToInt() else 0),
        )
        lastSafeWidthSource = result.source
        lyric.setAvailableSafeWidthPx(result.pixels)
        updateWidthDebugInfo()
    }

    // system_icon_area is MATCH_PARENT on this SystemUI. Its own start follows the lyric;
    // use the position of its on-screen icons, not the start or total width of the wrapper.
    private fun firstSystemIconStart(root: View, parent: ViewGroup, rtl: Boolean): Int? {
        parent.getLocationInWindow(widthLocation)
        val parentX = widthLocation[0]
        var first: Int? = null
        fun visit(view: View) {
            if (config.hideNotificationIcons && view === notifAreaRef?.get()) return
            if (!view.isLaidOut || view.visibility != View.VISIBLE || view.alpha <= 0.01f || view.width <= 0) return
            if (view is ViewGroup && view.childCount > 0) {
                for (i in 0 until view.childCount) visit(view.getChildAt(i))
                return
            }
            if (view === root) return
            view.getLocationInWindow(widthLocation)
            val x = widthLocation[0] - parentX
            val start = if (rtl) parent.width - x - view.width else x
            first = minOf(first ?: start, start)
        }
        visit(root)
        return first
    }

    private fun updateWidthDebugInfo() {
        val lyric = lyricViewRef?.get() ?: return
        val container = leftContainerRef?.get() ?: return
        val density = lyric.resources.displayMetrics.density
        fun dp(px: Int) = if (px == Int.MAX_VALUE) "∞" else "${(px / density).roundToInt()}dp"
        val lp = container.layoutParams as? LinearLayout.LayoutParams
        val lpTag = when (lp?.width) {
            -2 -> "wrap"
            -1 -> "match"
            0 -> "0/weight=${lp.weight}"
            else -> lp?.width?.let { dp(it) } ?: "?"
        }
        widthDebugInfo = "设定${config.maxWidthDp}dp · 安全${dp(lyric.debugSafeWidthPx)}（${lastSafeWidthSource.label}）" +
            " · 岛限${if (lyric.debugIslandActive) dp(lyric.debugIslandMaxPx) else "无"}" +
            " · 父级${dp(lyric.debugParentWidthPx)} · 实际${if (lyric.visibility == View.VISIBLE) dp(lyric.width) else "未显示"}" +
            " · 容器${dp(container.width)} / $lpTag"
    }

    fun refreshCoexistenceLayout() {
        runOnMain {
            refreshSafeWidth()
            val lyricView = lyricViewRef?.get()
            val fadingOut = !systemClockVisible && lyricView?.visibility == View.VISIBLE
            val animateW = config.animateClockSwitch && systemClockVisible && (lyricView?.isAnimatingWidth() == true)
            if ((islandShowing || lyricIslandShowing) && !fadingOut) {
                recalculateIslandAvoidance(animateWidth = animateW)
            }
            if (lyricWantsVisible || lyricView?.visibility == View.VISIBLE) {
                applyVisibilityImmediate(animate = false)
            }
        }
    }

    /**
     * Exact replica of MiuiClock.updateLightDarkTint$2, using lyricView / leftContainer bounds
     * so tint inversion works identically even while MiuiClock itself is View.GONE.
     */
    private fun syncTintFromClock(
        clockView: TextView,
        preferVisibleSample: Boolean = true
    ) {
        try {
            val areas = getObjectFieldOrNull(clockView, "mAreas") as? ArrayList<*>
            val darkIntensity = getFloatFieldOrDefault(clockView, "mDarkIntensity", 0f)
            val tint = getIntFieldOrDefault(clockView, "mTint", clockView.currentTextColor)
            val lightColor = getIntFieldOrDefault(clockView, "mLightColor", 0xFF000000.toInt())
            val darkColor = getIntFieldOrDefault(clockView, "mDarkColor", Color.WHITE)
            val useTint = getBooleanFieldOrDefault(clockView, "mUseTint", false)

            val lyricView = lyricViewRef?.get()
            val leftContainer = leftContainerRef?.get()
            val statusBar = capturedStatusBarRef?.get()
            val systemIcons = systemIconAreaRef?.get()
            // Never pass a 0-width GONE clockView to DarkIconDispatcher.isInAreas(),
            // because `2 * intersect > view.width` (0 > 0) is always false and forces 0f intensity.
            val targetView: View = when {
                lyricView != null && lyricView.visibility == View.VISIBLE && lyricView.width > 0 -> lyricView
                leftContainer != null && leftContainer.width > 0 -> leftContainer
                statusBar != null && statusBar.width > 0 -> statusBar
                systemIcons != null && systemIcons.width > 0 -> systemIcons
                else -> clockView
            }

            val resolvedColor: Int = if (useTint) {
                when {
                    areas == null || areas.isEmpty() -> tint.takeIf { it != 0 } ?: clockView.currentTextColor
                    getTintMethod != null -> {
                        (getTintMethod?.invoke(null,
                            areas,
                            targetView,
                            tint
                        ) as? Int)?.takeIf { it != 0 } ?: tint
                    }
                    else -> tint
                }
            } else {
                // HyperOS 4 default dual-tone mode:
                // MiuiClock.updateLightDarkTint$2 checks DarkIconDispatcherExt.getDarkIntensity(mAreas, view, mDarkIntensity) > 0f
                val effectiveIntensity: Float = when {
                    areas == null || areas.isEmpty() -> darkIntensity
                    darkIntensityMethod != null -> {
                        try {
                            (darkIntensityMethod?.invoke(null,
                                areas,
                                targetView,
                                darkIntensity
                            ) as? Float) ?: darkIntensity
                        } catch (_: Throwable) {
                            darkIntensity
                        }
                    }
                    isInAreasMethod != null -> {
                        try {
                            val inAreas = (isInAreasMethod?.invoke(null,
                                areas,
                                targetView
                            ) as? Boolean) ?: true
                            if (inAreas) darkIntensity else 0f
                        } catch (_: Throwable) {
                            darkIntensity
                        }
                    }
                    else -> darkIntensity
                }
                // Exact HyperOS 4 MiuiClock.updateLightDarkTint$2 logic:
                // mLightColor = light-mode (white background) icon color (DARK/BLACK text)
                // mDarkColor  = dark-mode (dark background) icon color (WHITE text)
                // If darkIntensity > 0f -> mLightColor (dark text), else -> mDarkColor (white text)!
                if (effectiveIntensity > 0f) lightColor else darkColor
            }

            // Mid-dispatch (MiuiClock.onDarkChanged), sibling TextViews like NetworkSpeedView
            // may still hold the previous color; trust resolvedColor immediately and let the
            // post-dispatch pass reconcile any custom-theme override without waiting for a later draw.
            val sampled = if (preferVisibleSample) sampleVisibleSystemTextColor() else null
            val finalColor = ClockVisibilityPolicy.resolveStatusBarTint(
                resolvedColor = resolvedColor,
                visibleSampleColor = sampled,
                fallbackColor = clockView.currentTextColor,
                preferVisibleSample = preferVisibleSample
            )
            applyTintColor(finalColor)
        } catch (_: Throwable) {
            val fallback = clockView.currentTextColor
            if (fallback != 0) applyTintColor(fallback)
        }
    }

    // A newly enabled client cannot rely on a new event: unchanged tint/geometry is filtered out.
    internal fun sendCurrentSignals(onTint: (Int) -> Unit, onIsland: (Boolean, Rect) -> Unit) {
        if (!stage2Activated) return
        if (lastAppliedTint != 0) onTint(lastAppliedTint)
        if (islandShowing) onIsland(true, Rect(islandRect))
    }

    private fun applyTintColor(color: Int) {
        if (color == 0 || color == lastAppliedTint) return
        lastAppliedTint = color
        lyricViewRef?.get()?.setTintColor(color)
        onTintUpdated?.invoke(color)
    }

    /**
     * Theme-proof clock tracking. A theme can re-inflate the status bar (new MiuiClock instance) or
     * recolor the clock without going through the MiuiClock.onDarkChanged path we hook. Accept the
     * callback if the view is the clock of the currently captured status bar, and re-bind clockRef.
     */
    private fun adoptClockIfCurrent(view: TextView): Boolean {
        if (view === clockRef?.get()) return true
        val sb = capturedStatusBarRef?.get() ?: return false
        val clockId = view.resources.getIdentifier("clock", "id", "com.android.systemui")
        if (clockId == 0 || view.id != clockId || !view.isAttachedToWindow) return false
        if (sb.findViewById<View>(clockId) !== view) return false
        clockRef = WeakReference(view)
        textTint.reset()
        return true
    }

    private val textTint = StatusBarTextTint()
    private var tintPreDrawListener: ViewTreeObserver.OnPreDrawListener? = null
    private var tintPreDrawOwner: WeakReference<ViewTreeObserver>? = null
    private val tintPosted = AtomicBoolean(false)
    private var tintLayoutDirty = false
    private var nextTintCheck = 0L
    private val tintLayoutListener = View.OnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
        if (r - l != oldR - oldL || b - t != oldB - oldT) tintLayoutDirty = true
    }
    private var tintLayoutOwner: WeakReference<View>? = null
    private val postDispatchTintReconcileRunnable = Runnable {
        tintPosted.set(false)
        reconcileTintAfterDispatch()
    }

    private fun reconcileTintAfterDispatch() {
        tintLayoutDirty = false
        val clock = clockRef?.get()
        if (clock != null && clock.isAttachedToWindow) {
            syncTintFromClock(clock, preferVisibleSample = true)
        } else {
            reconcileTintWithClock(cachedOnly = false)
        }
    }

    private fun schedulePostDispatchTintReconcile() {
        // Both clock callbacks and applyIconTint share this tail pass. The clock itself is still
        // applied synchronously, without reading a sibling that may not have received its tint yet.
        if (tintPosted.compareAndSet(false, true)) mainHandler.post(postDispatchTintReconcileRunnable)
    }

    private fun installTintReconciler(statusBar: ViewGroup) {
        try {
            tintPreDrawOwner?.get()?.let { old ->
                tintPreDrawListener?.let { l -> if (old.isAlive) old.removeOnPreDrawListener(l) }
            }
            tintLayoutOwner?.get()?.removeOnLayoutChangeListener(tintLayoutListener)
            val area = systemIconAreaRef?.get() ?: statusBar
            area.addOnLayoutChangeListener(tintLayoutListener)
            tintLayoutOwner = WeakReference(area)
            tintLayoutDirty = true
            val listener = ViewTreeObserver.OnPreDrawListener {
                if (screenInteractive) {
                    try {
                        if (!config.enabled && externalClockVisible && clockRef?.get()?.visibility == View.VISIBLE) {
                            applyVisibilityImmediate(false)
                        }
                        onBeforeStatusBarDraw?.invoke()
                    } catch (_: Throwable) {
                        // A vendor view must never interrupt SystemUI drawing.
                    }
                }
                if (screenInteractive && !tintPosted.get()) {
                    if (tintLayoutDirty) {
                        tintLayoutDirty = false
                        reconcileTintWithClock(cachedOnly = false)
                    } else if ((textTint.hasReference || !config.enabled) && SystemClock.uptimeMillis() >= nextTintCheck) {
                        // Custom themes sometimes update a TextView directly, outside the dispatcher.
                        nextTintCheck = SystemClock.uptimeMillis() + 500L
                        if (config.enabled) reconcileTintWithClock(cachedOnly = true) else reconcileTintAfterDispatch()
                    }
                }
                true
            }
            val vto = statusBar.viewTreeObserver
            vto.addOnPreDrawListener(listener)
            tintPreDrawListener = listener
            tintPreDrawOwner = WeakReference(vto)
        } catch (t: Throwable) {
            recordError("installTintReconciler", t)
        }
    }

    private fun reconcileTintWithClock(cachedOnly: Boolean) {
        try {
            val shown = if (cachedOnly) textTint.cachedColor() else sampleVisibleSystemTextColor()
            if (shown != null) applyTintColor(shown)
        } catch (_: Throwable) {
        }
    }

    private fun sampleVisibleSystemTextColor(): Int? =
        textTint.sample(systemIconAreaRef?.get(), clock = clockRef?.get())

    private fun syncHookGroups(plan: SystemUiBindings): Boolean = hookGroups.update(
        plan,
        tintAndIsland = {
            resolveTintMethods()
            hookSharedTint()
            hookIslandStateHandlerMinimal()
        },
        clockVisibility = ::hookClockVisibility,
        lyricOnly = {
            hookMediaIslandTakeoverMinimal()
            hookStatusBarTapMinimal()
        }
    )

    internal fun needsInstallRetry(plan: SystemUiBindings): Boolean =
        (plan.needsBar && !captureHooked) || hookGroups.needsRetry(plan)

    internal fun retryInstallation(plan: SystemUiBindings) {
        if (!needsInstallRetry(plan)) return
        runOnMain {
            try {
                val hadCapture = captureHooked
                if (plan.needsBar && !captureHooked) installCaptureHook()
                val groupsChanged = syncHookGroups(plan)
                val captureAdded = !hadCapture && captureHooked
                if (plan.needsBar && (groupsChanged || captureAdded)) capturedStatusBarRef?.get()?.let(::bindCaptured)
                if (groupsChanged || captureAdded) onStatusChanged()
            } catch (t: Throwable) {
                recordError("retryInstallation", t)
            }
        }
    }

    internal fun updateConfig(newConfig: LyricConfig, plan: SystemUiBindings, rebind: Boolean) {
        runOnMain {
            try {
                val prevSuppress = shouldSuppressNativeMusicIsland()
                val wasEnabled = config.enabled
                stage2Activated = plan.needsBar
                config = newConfig
                if (!config.needsArtwork) updateMediaVisuals(null, 0xFFFFB240.toInt())
                if (wasEnabled && !config.enabled) {
                    lyricWantsVisible = false
                    lastPlaybackActive = false
                    tapArmed = false
                    applyVisibilityImmediate(false)
                    mediaIslandTakeoverHooked = false
                    if (plan.needsBar) releaseLyricView()
                }
                if (!plan.needsBar) {
                    pendingBarBinding.cancelAll()
                    releaseBar()
                }
                syncHookGroups(plan)
                if (!plan.needsClockVisibility) clockHooked = false
                if (!plan.needsBar) {
                    darkHooked = false
                    islandHooked = false
                    if (islandShowing) onIslandStateUpdated(false, Rect())
                }
                if (plan.needsBar && rebind) capturedStatusBarRef?.get()?.let(::bindCaptured)
                val nowSuppress = shouldSuppressNativeMusicIsland()

                val lv = lyricViewRef?.get()
                lv?.applyConfig(newConfig)
                lv?.isClickable = false

                if (!prevSuppress && nowSuppress) {
                    mediaIslandControllerRef?.get()?.let { suppressExistingNativeMusicIsland(it, force = true) }
                } else if (prevSuppress && !nowSuppress) {
                    restoreNativeMusicIslandIfCached()
                }

                refreshSafeWidth()
                recalculateIslandAvoidance()
                if (lyricWantsVisible || lv?.visibility == View.VISIBLE || notifVisibility.hiddenByLyrics) {
                    applyVisibilityImmediate(animate = false)
                }
                onStatusChanged()
            } catch (t: Throwable) {
                recordError("updateConfig", t)
            }
        }
    }

    fun updateMediaVisuals(artwork: Bitmap?, accentColor: Int) {
        runOnMain {
            try {
                if (!config.needsArtwork && artwork != null) return@runOnMain
                if (lastArtwork === artwork && lastAccentColor == accentColor) return@runOnMain
                lastArtwork = artwork
                lastAccentColor = accentColor
                lyricViewRef?.get()?.setMediaVisuals(artwork, accentColor)
            } catch (_: Throwable) {
            }
        }
    }

    fun setPlaybackActive(playing: Boolean) {
        runOnMain {
            try {
                lastPlaybackActive = playing
                lyricViewRef?.get()?.setPlaybackActive(playing)
            } catch (_: Throwable) {
            }
        }
    }

    fun setLyricVisible(visible: Boolean) {
        runOnMain {
            try {
                val lv = lyricViewRef?.get()
                if (lyricWantsVisible == visible) {
                    if (!visible && notifVisibility.hiddenByLyrics) syncNotifAreaVisibility(false)
                    // Self-heal if lyricWantsVisible is already true but view got left hidden/faded
                    // (e.g. after a transient multi-app Super Island resize).
                    if (visible && lv != null && activeVisibilityAnimTarget() == null &&
                        (lv.visibility != View.VISIBLE || lv.alpha < 0.99f)
                    ) {
                        refreshIslandStateFromController()
                        if (systemClockVisible || lv.visibility != View.VISIBLE) {
                            recalculateIslandAvoidance()
                        }
                        applyVisibilityImmediate(animate = false)
                    }
                    return@runOnMain
                }
                lyricWantsVisible = visible
                if (visible) {
                    clockRef?.get()?.let { syncTintFromClock(it) }
                    refreshSafeWidth()
                    recalculateIslandAvoidance()
                }
                applyVisibilityImmediate(animate = config.animateClockSwitch)
            } catch (_: Throwable) {
            }
        }
    }

    fun updateLyricContent(
        main: String,
        sub: String,
        durationMs: Long,
        animate: Boolean,
        lineIndex: Int,
        isTimed: Boolean
    ) {
        runOnMain {
            try {
                val view = lyricViewRef?.get() ?: return@runOnMain
                view.updateLyricLine(main, sub, durationMs, animate, lineIndex, isTimed)
                if (lyricWantsVisible && view.lyricSlotState != appliedSlotState) {
                    applyVisibilityImmediate(animate = false)
                }
            } catch (_: Throwable) {
            }
        }
    }

    fun updateTrackLines(lines: List<LyricLine>, startIndex: Int) {
        runOnMain {
            try {
                lyricViewRef?.get()?.setTrackLinesForVerticalMode(lines, startIndex)
            } catch (_: Throwable) {
            }
        }
    }

    fun updateLineProgress(progress: Float, isTimed: Boolean, charProgress: Float = -1f) {
        runOnMain {
            try {
                lyricViewRef?.get()?.updateLineProgress(progress, isTimed, charProgress)
            } catch (_: Throwable) {
            }
        }
    }

    fun clearLyric() {
        runOnMain {
            try {
                lyricWantsVisible = false
                lyricViewRef?.get()?.clearContent()
                applyVisibilityImmediate(animate = config.animateClockSwitch)
            } catch (_: Throwable) {
            }
        }
    }

    fun isLyricActuallyShown(): Boolean = screenInteractive && computeShouldShowLyric() &&
        lyricViewRef?.get()?.isDisplaying() == true

    /** Only the lyric itself may be hidden for the intro. No polling under a hidden parent,
     * unbound bar, invisible window, fullscreen app or Super Island suppression. */
    fun canShowFirstLine(): Boolean {
        val host = leftContainerRef?.get() ?: return false
        return screenInteractive && host.isShown && host.windowVisibility == View.VISIBLE &&
            lyricViewRef?.get()?.isAttachedToWindow == true && canShowLyricInScene()
    }

    fun needsContinuousProgress(): Boolean = lyricViewRef?.get()?.needsContinuousProgress() == true

    fun setScreenInteractive(interactive: Boolean) {
        runOnMain {
            try {
                screenInteractive = interactive
                if (interactive) tintLayoutDirty = true
                lyricViewRef?.get()?.setScreenInteractive(interactive)
            } catch (_: Throwable) {
            }
        }
    }

    private fun readSystemClockVisibility(clock: TextView): Int {
        if (!hasClockPolicyFields) return clock.visibility
        val policy = getIntFieldOrDefault(clock, "mPolicyVisibility", View.VISIBLE)
        val multiTask = getIntFieldOrDefault(clock, "mMultiTaskVisibility", View.VISIBLE)
        return ClockVisibilityPolicy.resolveMiuiClockVisibility(policy, multiTask)
    }

    private fun computeShouldShowLyric(): Boolean = lyricWantsVisible && canShowLyricInScene() &&
        lyricViewRef?.get()?.lyricSlotState == LyricSlot.AVAILABLE

    private fun canShowLyricInScene(): Boolean =
        config.enabled && systemClockVisible && !isLyricHiddenByIsland(lyricIslandShowing)

    private fun applyClockVisibility(clock: TextView, targetVisibility: Int, animateFadeIn: Boolean) {
        if (clock.visibility == targetVisibility) return
        clock.animate().cancel()
        clock.visibility = targetVisibility
        onClockVisibilityChanged?.invoke(clock)
        if (targetVisibility == View.VISIBLE) {
            if (animateFadeIn) {
                clock.alpha = 0f
                clock.animate().alpha(1f).setDuration(200L).start()
            } else {
                clock.alpha = 1f
            }
        }
    }

    private fun applyVisibilityImmediate(animate: Boolean, gentle: Boolean = false) {
        val clock = clockRef?.get() ?: return
        val lyricView = lyricViewRef?.get()
        val clockToggled = if (hasClockPolicyFields) {
            syncSystemClockVisibility(readSystemClockVisibility(clock))
        } else {
            false
        }
        appliedSlotState = lyricView?.lyricSlotState ?: LyricSlot.HIDDEN
        val probeParent = lyricWantsVisible && canShowLyricInScene() && appliedSlotState == LyricSlot.PROBE_PARENT
        val hiddenVisibility = if (probeParent) View.INVISIBLE else View.GONE
        val effectiveAnimate = animate || (clockToggled && config.enabled && config.animateClockSwitch)
        val effectiveGentle = gentle || clockToggled
        val shouldShowLyric = lyricView != null && computeShouldShowLyric()
        val suppressSlot = shouldShowLyric || shouldHoldLyricSlot()
        val targetClockVis = ClockVisibilityPolicy.resolveTargetClockVisibility(
            externalClockVisible = externalClockVisible,
            shouldShowLyric = suppressSlot,
            hideClockWithLyric = effectiveHideClockWithLyric,
            systemDesiredVisibility = systemClockDesiredVisibility
        )
        val currentlyVisible = lyricView != null && lyricView.visibility == View.VISIBLE
        val transition = IslandTransitionPolicy.resolveVisibilityTransition(
            shouldShow = shouldShowLyric,
            currentlyVisible = currentlyVisible,
            animatingTargetVisible = activeVisibilityAnimTarget(),
            animate = effectiveAnimate,
            sceneVisible = appliedSlotState == LyricSlot.AVAILABLE && isStatusBarSceneVisible(),
            currentAlpha = lyricView?.alpha ?: 0f
        )

        if (transition == IslandTransitionPolicy.VisibilityTransition.NONE) {
            if (lyricView != null && !currentlyVisible && lyricView.visibility != hiddenVisibility) {
                lyricView.visibility = hiddenVisibility
            }
            val holdClockGone = IslandTransitionPolicy.shouldHoldClockGoneWhileHiding(
                hideClockWithLyrics = hideClockWithLyrics,
                hidingAnimated = (activeVisibilityAnimTarget() == false),
                systemDesiredVisibility = systemClockDesiredVisibility
            )
            applyClockVisibility(
                clock,
                if (holdClockGone) View.GONE else targetClockVis,
                animateFadeIn = false
            )
            syncNotifAreaVisibility(suppressSlot)
            return
        }

        val gen = ++visibilityAnimGen
        val view = lyricView ?: return
        when (transition) {
            IslandTransitionPolicy.VisibilityTransition.SHOW_IMMEDIATE,
            IslandTransitionPolicy.VisibilityTransition.SHOW_ANIMATE -> {
                applyClockVisibility(clock, targetClockVis, animateFadeIn = false)
                // ALWAYS cancel any in-flight hide animation even when visibility is still VISIBLE,
                // otherwise a stale withEndAction would hide lyricView after an island morph settles!
                view.animate().cancel()
                val wasHidden = view.visibility != View.VISIBLE
                if (wasHidden) {
                    view.visibility = View.VISIBLE
                    syncTintFromClock(clock)
                }
                if (transition == IslandTransitionPolicy.VisibilityTransition.SHOW_ANIMATE) {
                    val duration = if (effectiveGentle) {
                        IslandTransitionPolicy.GENTLE_SHOW_DURATION_MS
                    } else if (config.leftIsland.enabled) {
                        260L
                    } else {
                        220L
                    }
                    visibilityAnimTarget = true
                    visibilityAnimDeadlineMs = SystemClock.uptimeMillis() + duration + 120L
                    val finishShow = Runnable {
                        if (visibilityAnimGen == gen) {
                            visibilityAnimTarget = null
                            visibilityAnimDeadlineMs = 0L
                        }
                    }
                    if (config.leftIsland.enabled) {
                        view.pivotX = 0f
                        view.pivotY = (view.height.takeIf { it > 0 } ?: 60) * 0.5f
                        if (wasHidden) {
                            val startScale = if (effectiveGentle) IslandTransitionPolicy.GENTLE_START_SCALE else 0.78f
                            view.alpha = 0f
                            view.scaleX = startScale
                            view.scaleY = startScale
                            view.translationY = 0f
                        }
                        view.animate()
                            .alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                            .setDuration(duration)
                            .setInterpolator(if (effectiveGentle) gentleEaseOut else leftIslandOvershoot)
                            .withEndAction(finishShow)
                            .start()
                    } else {
                        if (wasHidden) {
                            val shift = 4f * view.resources.displayMetrics.density
                            view.alpha = 0f
                            view.scaleX = 1f
                            view.scaleY = 1f
                            view.translationY = shift
                        }
                        view.animate()
                            .alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                            .setDuration(duration)
                            .setInterpolator(gentleEaseOut)
                            .withEndAction(finishShow)
                            .start()
                    }
                } else {
                    visibilityAnimTarget = null
                    visibilityAnimDeadlineMs = 0L
                    view.alpha = 1f
                    view.scaleX = 1f
                    view.scaleY = 1f
                    view.translationY = 0f
                }
            }

            IslandTransitionPolicy.VisibilityTransition.HIDE_IMMEDIATE,
            IslandTransitionPolicy.VisibilityTransition.HIDE_ANIMATE -> {
                view.animate().cancel()
                if (transition == IslandTransitionPolicy.VisibilityTransition.HIDE_ANIMATE) {
                    val duration = if (effectiveGentle) {
                        IslandTransitionPolicy.GENTLE_HIDE_DURATION_MS
                    } else if (config.leftIsland.enabled) {
                        190L
                    } else {
                        180L
                    }
                    visibilityAnimTarget = false
                    visibilityAnimDeadlineMs = SystemClock.uptimeMillis() + duration + 120L
                    val finishHide = Runnable {
                        if (visibilityAnimGen == gen) {
                            visibilityAnimTarget = null
                            visibilityAnimDeadlineMs = 0L
                            view.visibility = View.GONE
                            view.alpha = 1f
                            view.scaleX = 1f
                            view.scaleY = 1f
                            view.translationY = 0f
                            view.cancelWidthAnimation()
                            if (!systemClockVisible) {
                                lyricIslandShowing = islandShowing
                                lyricIslandRect.set(islandRect)
                                recalculateIslandAvoidance(animateWidth = false)
                            }
                            val finalSuppress = computeShouldShowLyric() || shouldHoldLyricSlot()
                            clockRef?.get()?.let { c ->
                                val finalClockVis = ClockVisibilityPolicy.resolveTargetClockVisibility(
                                    externalClockVisible = externalClockVisible,
                                    shouldShowLyric = finalSuppress,
                                    hideClockWithLyric = effectiveHideClockWithLyric,
                                    systemDesiredVisibility = systemClockDesiredVisibility
                                )
                                applyClockVisibility(c, finalClockVis, animateFadeIn = false)
                            }
                            syncNotifAreaVisibility(finalSuppress)
                        }
                    }
                    if (config.leftIsland.enabled) {
                        val endScale = if (effectiveGentle) IslandTransitionPolicy.GENTLE_END_SCALE else 0.76f
                        view.pivotX = 0f
                        view.pivotY = (view.height.takeIf { it > 0 } ?: 60) * 0.5f
                        view.animate()
                            .alpha(0f).scaleX(endScale).scaleY(endScale)
                            .setDuration(duration)
                            .setInterpolator(gentleEaseOut)
                            .withEndAction(finishHide)
                            .start()
                    } else {
                        val shift = 4f * view.resources.displayMetrics.density
                        view.animate()
                            .alpha(0f).translationY(-shift)
                            .setDuration(duration)
                            .setInterpolator(gentleEaseOut)
                            .withEndAction(finishHide)
                            .start()
                    }
                    val holdClockGone = IslandTransitionPolicy.shouldHoldClockGoneWhileHiding(
                        hideClockWithLyrics = hideClockWithLyrics,
                        hidingAnimated = true,
                        systemDesiredVisibility = systemClockDesiredVisibility
                    )
                    applyClockVisibility(
                        clock,
                        if (holdClockGone) View.GONE else targetClockVis,
                        animateFadeIn = !holdClockGone && effectiveAnimate
                    )
                } else {
                    visibilityAnimTarget = null
                    visibilityAnimDeadlineMs = 0L
                    view.visibility = hiddenVisibility
                    view.alpha = 1f
                    view.scaleX = 1f
                    view.scaleY = 1f
                    view.translationY = 0f
                    view.cancelWidthAnimation()
                    if (!systemClockVisible) {
                        lyricIslandShowing = islandShowing
                        lyricIslandRect.set(islandRect)
                        recalculateIslandAvoidance(animateWidth = false)
                    }
                    val finalClockVis = ClockVisibilityPolicy.resolveTargetClockVisibility(
                        externalClockVisible = externalClockVisible,
                        shouldShowLyric = shouldShowLyric || shouldHoldLyricSlot(),
                        hideClockWithLyric = effectiveHideClockWithLyric,
                        systemDesiredVisibility = systemClockDesiredVisibility
                    )
                    applyClockVisibility(
                        clock,
                        finalClockVis,
                        animateFadeIn = effectiveAnimate && !effectiveGentle
                    )
                }
            }

            IslandTransitionPolicy.VisibilityTransition.NONE -> Unit
        }

        syncNotifAreaVisibility(shouldShowLyric || shouldHoldLyricSlot())
    }

    private fun bindNotificationArea(next: ViewGroup?) {
        val old = notifAreaRef?.get()
        old?.removeOnLayoutChangeListener(notifLayoutListener)
        // Release only a GONE we own, without leaking ownership to a system-hidden frame.
        if (old != null) syncNotifAreaVisibility(false)
        else notifVisibility.resolve(View.GONE, false, false)
        notifAreaRef = next?.let { WeakReference<View>(it) }
        next?.addOnLayoutChangeListener(notifLayoutListener)
    }

    private fun syncNotifAreaVisibility(lyricShowing: Boolean) {
        val notifArea = notifAreaRef?.get() ?: return
        val wasHidden = notifVisibility.hiddenByLyrics
        val target = notifVisibility.resolve(notifArea.visibility, lyricShowing, config.hideNotificationIcons)
        if (notifArea.visibility != target) notifArea.visibility = target
        if (wasHidden && !notifVisibility.hiddenByLyrics) onNotificationAreaAvailable?.invoke()
    }

    private fun findViewByName(root: View, idName: String): View? {
        val id = root.resources.getIdentifier(idName, "id", "com.android.systemui")
        return if (id != 0) root.findViewById(id) else null
    }

    private fun findClassOrNull(name: String): Class<*>? =
        HookBridge.findClassOrNull(name, classLoader)

    private fun getObjectFieldOrNull(obj: Any?, fieldName: String): Any? =
        HookBridge.getObjectFieldOrNull(obj, fieldName)

    private fun getBooleanFieldOrDefault(obj: Any?, fieldName: String, default: Boolean): Boolean =
        HookBridge.getBooleanField(obj, fieldName, default)

    private fun getIntFieldOrDefault(obj: Any?, fieldName: String, default: Int): Int =
        HookBridge.getIntField(obj, fieldName, default)

    private fun getFloatFieldOrDefault(obj: Any?, fieldName: String, default: Float): Float =
        HookBridge.getFloatField(obj, fieldName, default)

    private fun recordError(where: String, t: Throwable) {
        lastError = "$where: ${t.message}"
        HookBridge.logError(where, t)
        onStatusChanged()
    }
}
