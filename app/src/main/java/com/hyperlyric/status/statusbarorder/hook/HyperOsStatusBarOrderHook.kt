package com.hyperlyric.status.statusbarorder.hook

import android.animation.ValueAnimator
import android.graphics.Rect
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.LinearLayout
import android.widget.TextView
import com.hyperlyric.status.combinedstatus.model.CombinedStyle
import com.hyperlyric.status.common.hook.HookBridge
import com.hyperlyric.status.common.systemui.IOS26_PART_VIEW_TAG
import com.hyperlyric.status.common.systemui.IconClipMask
import com.hyperlyric.status.common.systemui.Ios26SplitParts
import com.hyperlyric.status.common.systemui.LYRIC_VIEW_TAG
import com.hyperlyric.status.common.systemui.LyricSlotInfo
import com.hyperlyric.status.common.systemui.NOTIF_GRID_VIEW_TAG
import com.hyperlyric.status.common.systemui.NativeNetworkLabelStore
import com.hyperlyric.status.common.systemui.NotificationGridSlot
import com.hyperlyric.status.common.systemui.PhoneNotificationArea
import com.hyperlyric.status.common.systemui.minimumLyricSlotPx
import com.hyperlyric.status.statusbarorder.model.BarSide
import com.hyperlyric.status.statusbarorder.model.IslandSlotMotion
import com.hyperlyric.status.statusbarorder.model.LayoutPieceInput
import com.hyperlyric.status.statusbarorder.model.LayoutPieceOutput
import com.hyperlyric.status.statusbarorder.model.NativeNotificationDemand
import com.hyperlyric.status.statusbarorder.model.PhoneIconLayout
import com.hyperlyric.status.statusbarorder.model.ZoneBounds
import com.hyperlyric.status.statusbarorder.model.StatusBarItem
import com.hyperlyric.status.statusbarorder.model.StatusBarOrderConfig
import com.hyperlyric.status.statusbarorder.model.StatusBarOrderPlanner
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.IdentityHashMap
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Main-thread-only adaptive ordering hook for HyperOS 4 status bars.
 *
 * Two execution tiers (zero hooks when `!config.enabled` or `config.isDefault`):
 * 1. **Fast path** (`!needsUnifiedLayout`): same-side reordering without splitting `5G`/`signal` or
 *    `iOS 26`. Preserves native Folme animations and uses minimal hooks (`mChildren` swap scoped to
 *    `onMeasure`/`onLayout` and always restored in `finally`, `bringChildToFront` for left container).
 * 2. **Unified dual-zone path** (`needsUnifiedLayout`): handles cross-cutout moves (left <-> right),
 *    independent `NETWORK_TYPE` (`5G`/`5GA`/`4G`) vs `MOBILE_SIGNAL` splitting, and split `iOS 26`
 *    views without ever detaching or reparenting system views. Uses `offsetLeftAndRight` +
 *    `IconClipMask` + `ViewTreeObserver.OnGlobalLayoutListener` on `status_bar_contents` /
 *    `keyguard_status_bar_content`, and cleanly restores all state on exit.
 */
internal class HyperOsStatusBarOrderHook(
    private val onLeftLayoutChanged: () -> Unit,
    private val onLyricMaxWidthChanged: (restingMaxPx: Int?, islandMaxPx: Int?) -> Unit,
    private val onNotifMaxWidthChanged: (Int?) -> Unit,
    private val splitPartsProvider: (ViewGroup) -> Ios26SplitParts?,
    private val onNativeNetworkLabelChanged: () -> Unit = {},
    private val onBatteryVisibilityChanged: (View, Boolean) -> Unit = { _, _ -> }
) {
    private data class SavedNotifLp(val width: Int, val weight: Float)
    private data class SavedClip(val clipChildren: Boolean, val clipToPadding: Boolean)
    private class SavedIslandMonitor(val monitor: Any)
    private class SavedFlipTx(val view: View, val tx: Float)
    private class TrackedClockY(
        var appliedDy: Int = 0,
        var expectedTop: Int = NO_EXPECTED_TOP
    )
    private class TrackedClockTextSize(
        var nativePx: Float,
        var appliedPx: Float
    )
    private inner class TrackedNetworkLabel(
        textView: TextView,
        var nativeText: CharSequence,
        var appliedText: String? = null,
        var applying: Boolean = false
    ) : TextWatcher, View.OnAttachStateChangeListener {
        val viewRef = WeakReference(textView)
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) = releaseNetworkLabel(v as TextView)
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            if (applying || !networkLabelHooksInstalled || !isMainThread()) return
            onNativeNetworkTextChanged(this, s)
        }
        override fun afterTextChanged(s: Editable?) = Unit
    }
    private class SavedClockMargin(
        val left: Int,
        val right: Int,
        val start: Int,
        val end: Int,
        val isRelative: Boolean
    )
    private class StandaloneClockOffset(
        val barRef: WeakReference<ViewGroup>,
        val listener: View.OnLayoutChangeListener,
        var savedMargin: SavedClockMargin? = null,
        var usingMarginX: Boolean = false,
        var appliedDx: Int = 0,
        var appliedDy: Int = 0,
        var expectedLeft: Int = NO_EXPECTED_LEFT,
        var expectedTop: Int = NO_EXPECTED_TOP
    )
    private class DualZoneViews(
        val leftContainer: ViewGroup?,
        val clock: View?,
        val lyricView: View?,
        val notifArea: ViewGroup?,
        val batteryContainer: ViewGroup?,
        val statusIcon: ViewGroup?,
        val battery: View?
    )

    private data class CollectedPiece(
        val view: View,
        val item: StatusBarItem,
        val width: Int,
        val isNativeIcon: Boolean = false,
        val iconSlot: String? = null,
        val isIos26Part: Boolean = false,
        val tightSubPiece: Boolean = false,
        val isLyric: Boolean = false,
        val isNotif: Boolean = false,
        val isPlaceholder: Boolean = false,
        val minWidth: Int = 0
    )

    private var config = StatusBarOrderConfig()
    private var combinedEnabled = false
    private var combinedStyle = CombinedStyle.RING
    private var nativeNetworkInShade = false

    private val leftFastHooks = HookBridge.Hooks()
    private val rightFastHooks = HookBridge.Hooks()
    private val unifiedHooks = HookBridge.Hooks()
    private val clockOffsetHooks = HookBridge.Hooks()
    private val networkLabelHooks = HookBridge.Hooks()
    private var leftFastInstalled = false
    private var rightFastInstalled = false
    private var unifiedInstalled = false
    private var clockOffsetInstalled = false
    private var networkLabelHooksInstalled = false
    private var layingOut = false
    private var applyingStandaloneClockOffset = false

    private var islandShowing = false
    private val islandRect = Rect()
    private var islandMotionUntil = 0L
    private var lastReportedLyricRestingBudget: Int? = null
    private var lastReportedLyricIslandBudget: Int? = null
    private var lastReportedNotifBudget: Int? = null
    private var notifBudgetArea: WeakReference<ViewGroup>? = null
    private var notifTarget: WeakReference<View>? = null
    private var lastNotifBudgetPx = -1
    private val nativeNotificationDemand = WeakHashMap<ViewGroup, NativeNotificationDemand>()

    private val seenLeftContainers = WeakHashMap<ViewGroup, Boolean>()
    private val seenBatteryContainers = WeakHashMap<ViewGroup, Boolean>()
    private val seenIconContainers = WeakHashMap<ViewGroup, Boolean>()
    private val seenDualBars = WeakHashMap<ViewGroup, Boolean>()
    // false = discovered, true = listening for this particular mobile host to be rebuilt.
    private val seenMobileViews = WeakHashMap<ViewGroup, Boolean>()
    // The TextView owns the watcher. Even a vendor Spanned snapshot may indirectly reference it.
    private val trackedNetworkLabels = WeakHashMap<TextView, WeakReference<TrackedNetworkLabel>>()
    private val mobileLayout = View.OnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
        if (networkLabelHooksInstalled && v is ViewGroup) trackMobileViewLabels(v)
    }
    private val mobileAttachment = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) = releaseMobileHost(v as ViewGroup)
    }
    private val globalLayoutBindings = WeakHashMap<ViewGroup, DualZoneGuardBinding>()
    private val pendingSingleLayouts = WeakHashMap<ViewGroup, OneShotHeaderRefresh>()
    private val savedNotifLp = WeakHashMap<View, SavedNotifLp>()
    private val savedClip = WeakHashMap<ViewGroup, SavedClip>()
    private val savedClockClip = WeakHashMap<ViewGroup, SavedClip>()
    private val standaloneClockOffsets = WeakHashMap<View, StandaloneClockOffset>()
    private val unifiedClockOffsetsY = WeakHashMap<View, TrackedClockY>()
    private val trackedClockSizes = WeakHashMap<TextView, TrackedClockTextSize>()
    private val shiftedViews = WeakHashMap<View, Boolean>()
    private val lastPlacedLeft = WeakHashMap<View, Int>()
    private val scratchAdjusted = IdentityHashMap<View, Boolean>()
    private val lastFastBatteryLeft = WeakHashMap<View, Int>()
    private val splitMobileParents = WeakHashMap<ViewGroup, Boolean>()
    private class OrderClip(owner: ViewGroup, view: View) {
        val owner = WeakReference(owner)
        val mask = IconClipMask(view, yieldOnChange = true)
        var hidden = false
        var suppressedBattery = false
    }
    private val orderClips = WeakHashMap<View, OrderClip>()
    private val clipAttachment = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) = releaseOrderClip(v)
    }
    private val barAdjustedViews = WeakHashMap<ViewGroup, MutableList<WeakReference<View>>>()
    private val swappedContainers = IdentityHashMap<ViewGroup, Boolean>()
    private val flipAnimator = HorizontalFlipAnimator()
    private val headerClockSync = NotificationHeaderClockSync(
        isUnifiedInstalled = { unifiedInstalled },
        isMainThread = ::isMainThread,
        config = { config },
        isKeyguardBar = { keyguardBarCls?.isInstance(it) == true },
        findAncestorDualZoneBar = ::findAncestorDualZoneBar,
        findDualZoneContents = ::findDualZoneContents,
        sumAncestorTranslationX = ::sumAncestorTranslationX,
        isClockAnimating = flipAnimator::isAnimating,
        seenDualBars = { seenDualBars.keys }
    )
    private val pendingPreDrawFlips = ArrayList<OneShotPreDrawFlip>(4)
    private var animateUntilUptimeMs = 0L

    // Main-thread reusable buffers to avoid per-layout heap churn.
    private val scratchLeftBlocks = ArrayList<StatusBarItem?>(8)
    private val scratchRightBlocks = ArrayList<StatusBarItem>(16)
    private var scratchViews = arrayOfNulls<View>(32)
    private val tmpLoc = IntArray(2)
    private val tmpClipRect = Rect()

    private val slotMethods = HashMap<Class<*>, Method?>()
    private val slotFields = HashMap<Class<*>, Field?>()
    private val iconVisibleMethods = HashMap<Class<*>, Method?>()
    private val iconBlockedMethods = HashMap<Class<*>, Method?>()
    private val getVisibleStateMethods = HashMap<Class<*>, Method?>()
    private val setVisibleStateMethods = HashMap<Class<*>, Method?>()

    private val mChildrenField: Field? by lazy {
        HookBridge.findFieldOrNull(ViewGroup::class.java, "mChildren")
    }
    private val setMeasuredMethod: Method? by lazy {
        HookBridge.findMethodOrNull(View::class.java, "setMeasuredDimension", Integer.TYPE, Integer.TYPE)
    }

    private var batteryContainerCls: Class<*>? = null
    private var iconContainerCls: Class<*>? = null
    private var phoneBarCls: Class<*>? = null
    private var keyguardBarCls: Class<*>? = null
    private var notifContainerCls: Class<*>? = null
    private var folmeStateCls: Class<*>? = null
    private var ccFakeIconsCls: Class<*>? = null
    private var mobileViewCls: Class<*>? = null

    private var mStatusIconField: Field? = null
    private var mBatteryField: Field? = null
    private var mIsHideBatteryField: Field? = null
    private var mPrivacyStateField: Field? = null
    private var mHomePrivacyContainerField: Field? = null
    private var islandMonitorField: Field? = null
    private var ignoredSlotsField: Field? = null
    private var reloadField: Field? = null
    private var iconSpacingField: Field? = null
    private var needsUnderflowField: Field? = null
    private var folmeTranslationXField: Field? = null
    private var resetToTranslationXMethod: Method? = null
    private var visibleStateField: Field? = null
    private var layoutTranslationXField: Field? = null
    private var getViewStateFallback: Method? = null
    private var stateFieldsResolved = false
    private var loggedMissingChildrenField = false

    private var idsResolved = false
    private var viewStateTagId = 0
    private var statusBarContentsId = 0
    private var keyguardContentsId = 0
    private var keyguardLeftSideId = 0
    private var keyguardCarrierId = 0
    private var keyguardAlarmId = 0
    private var keyguardClockId = 0
    private var leftContainerId = 0
    private var clockId = 0
    private var notifAreaId = 0
    private var operatorNameId = 0
    private var cutoutSpaceId = 0
    private var systemIconsId = 0
    private var systemIconsContainerId = 0
    private var mobileGroupId = 0
    private var mobileTypeSingleId = 0
    private var mobileSignalContainerId = 0
    private var mobileTypeId = 0
    private var mobileSpecial5gId = 0

    internal val isUnifiedInstalled: Boolean get() = unifiedInstalled

    internal val needsInstallRetry: Boolean
        get() = config.isActive && (
            (config.needsUnifiedLayout(combinedEnabled, combinedStyle) && !unifiedInstalled) ||
                (config.isLeftFastActive(combinedEnabled, combinedStyle) && !leftFastInstalled) ||
                (config.isRightFastActive(combinedEnabled, combinedStyle) && !rightFastInstalled) ||
                (config.isStandaloneClockOffsetActive(combinedEnabled, combinedStyle) && !clockOffsetInstalled) ||
                (config.isNetworkLabelMappingActive && !networkLabelHooksInstalled)
            )

    fun update(
        loader: ClassLoader,
        nextRaw: StatusBarOrderConfig,
        nextCombinedEnabled: Boolean,
        nextCombinedStyle: CombinedStyle,
        nextCombinedInShade: Boolean
    ) {
        val next = nextRaw.normalized()
        val nextNativeNetwork = nextCombinedEnabled && !nextCombinedInShade
        val prev = config
        val prevCombinedEnabled = combinedEnabled
        val prevCombinedStyle = combinedStyle
        val wasUnified = prev.isActive && prev.needsUnifiedLayout(prevCombinedEnabled, prevCombinedStyle)
        val nowUnified = next.isActive && next.needsUnifiedLayout(nextCombinedEnabled, nextCombinedStyle)
        val wantLeftFast = next.isLeftFastActive(nextCombinedEnabled, nextCombinedStyle)
        val wantRightFast = next.isRightFastActive(nextCombinedEnabled, nextCombinedStyle)
        val wantClockOffset = next.isStandaloneClockOffsetActive(nextCombinedEnabled, nextCombinedStyle)
        val wantNetworkLabels = next.isNetworkLabelMappingActive

        if (next == prev &&
            nextCombinedEnabled == prevCombinedEnabled &&
            nextCombinedStyle == prevCombinedStyle &&
            nextNativeNetwork == nativeNetworkInShade &&
            unifiedInstalled == nowUnified &&
            leftFastInstalled == wantLeftFast &&
            rightFastInstalled == wantRightFast &&
            clockOffsetInstalled == wantClockOffset
        ) {
            // A failed optional mapping must not replay a working layout or scan every window.
            if (networkLabelHooksInstalled != wantNetworkLabels) {
                resolveClasses(loader)
                syncNetworkLabelMapping(wantNetworkLabels)
            }
            return
        }

        val orderChanged = next.enabled != prev.enabled ||
            next.leftOrder != prev.leftOrder ||
            next.rightOrder != prev.rightOrder ||
            nextCombinedEnabled != prevCombinedEnabled ||
            nextCombinedStyle != prevCombinedStyle
        if (orderChanged && (wasUnified || nowUnified || wantLeftFast || wantRightFast ||
                prev.isLeftFastActive(prevCombinedEnabled, prevCombinedStyle) ||
                prev.isRightFastActive(prevCombinedEnabled, prevCombinedStyle))
        ) {
            animateUntilUptimeMs = SystemClock.uptimeMillis() + ORDER_ANIM_WINDOW_MS
        } else if (nowUnified && (prev.clockOffsetXDp != next.clockOffsetXDp ||
                prev.clockSizeScale != next.clockSizeScale)) {
            animateUntilUptimeMs = 0L
            flipAnimator.cancelAll(resetToZero = true)
        }

        config = next
        combinedEnabled = nextCombinedEnabled
        combinedStyle = nextCombinedStyle
        nativeNetworkInShade = nextNativeNetwork

        resolveClasses(loader)

        if ((nowUnified || wantClockOffset) && (!prev.isActive || seenDualBars.keys.none { it.isAttachedToWindow }) ||
            wantLeftFast && seenLeftContainers.keys.none { it.isAttachedToWindow } ||
            wantRightFast && seenBatteryContainers.keys.none { it.isAttachedToWindow } ||
            wantNetworkLabels && !prev.isNetworkLabelMappingActive && seenMobileViews.keys.none { it.isAttachedToWindow }
        ) {
            discoverGlobalViews()
        }

        syncNetworkLabelMapping(wantNetworkLabels)

        if (wasUnified && !nowUnified) {
            exitUnifiedMode(
                animate = orderChanged && shouldAnimateOrder(),
                restoreClockSize = !wantClockOffset
            )
        }

        if (nowUnified) {
            cancelPendingPreDrawFlips()
            headerClockSync.cancelPendingRefresh()
            if (prev.sideOf(StatusBarItem.CLOCK) != next.sideOf(StatusBarItem.CLOCK)) {
                headerClockSync.clearAllAnchors()
            }
            if (clockOffsetInstalled || standaloneClockOffsets.isNotEmpty()) {
                exitStandaloneClockOffset(restoreHorizontal = true, restoreVertical = true, restoreSize = false)
            }
            lastFastBatteryLeft.clear()
            if (leftFastInstalled || prev.isLeftFastActive(prevCombinedEnabled, prevCombinedStyle)) {
                leftFastHooks.clear()
                leftFastInstalled = false
                applyAllLeftContainers(StatusBarOrderConfig.DEFAULT_LEFT, active = false, animate = false)
            }
            if (rightFastInstalled || prev.isRightFastActive(prevCombinedEnabled, prevCombinedStyle)) {
                rightFastHooks.clear()
                rightFastInstalled = false
                resetAllRightSplits(animate = false)
            }
            if (wasUnified && prev.needsMobileSplit && !next.needsMobileSplit) {
                resetSplitMobileViews()
            }
            if (!unifiedInstalled) {
                unifiedInstalled = unifiedHooks.installChecked(::installUnifiedHooks)
                if (!unifiedInstalled) return
            }
            for (bar in seenDualBars.keys.toList()) {
                if (bar.isAttachedToWindow) registerDualZoneBar(bar)
            }
            cancelPendingPreDrawFlips()
            // Run unified layout first so old visual positions (including Folme translationX) are
            // captured for FLIP before the async onLayout pass resets child offsets.
            relayoutAllUnified()
            requestRightLayouts()
            return
        }

        // Fast path (or disabled / default / standalone clock offset).
        val wasLeftFast = prev.isLeftFastActive(prevCombinedEnabled, prevCombinedStyle)
        val leftToggledOff = wasLeftFast && !wantLeftFast
        val leftChanged = prev.leftOrder != next.leftOrder || wasLeftFast != wantLeftFast
        val leftJustInstalled = if (wantLeftFast && !leftFastInstalled) {
            leftFastInstalled = leftFastHooks.installChecked(::installLeftFastHooks)
            leftFastInstalled
        } else {
            if (!wantLeftFast && leftFastInstalled) {
                leftFastHooks.clear()
                leftFastInstalled = false
            }
            false
        }
        if (leftToggledOff || (wantLeftFast && leftFastInstalled && (leftChanged || leftJustInstalled))) {
            val targetLeft = if (wantLeftFast) next.leftOrder else StatusBarOrderConfig.DEFAULT_LEFT
            applyAllLeftContainers(targetLeft, active = wantLeftFast)
        }

        val wasRightFast = prev.isRightFastActive(prevCombinedEnabled, prevCombinedStyle)
        val rightToggledOff = wasRightFast && !wantRightFast
        val batteryReturnedLast = !prev.isBatteryLastOnRight && next.isBatteryLastOnRight
        val rightChanged = prev.rightOrder != next.rightOrder || wasRightFast != wantRightFast
        val rightJustInstalled = if (wantRightFast && !rightFastInstalled) {
            rightFastInstalled = rightFastHooks.installChecked(::installRightFastHooks)
            rightFastInstalled
        } else {
            if (!wantRightFast && rightFastInstalled) {
                rightFastHooks.clear()
                rightFastInstalled = false
            }
            false
        }
        if (rightToggledOff || (wantRightFast && rightFastInstalled && batteryReturnedLast)) {
            resetAllRightSplits()
        }
        if (rightToggledOff || (wantRightFast && rightFastInstalled && (rightChanged || rightJustInstalled))) {
            requestRightLayouts()
        }

        if (wantClockOffset) {
            if (!clockOffsetInstalled) {
                clockOffsetInstalled = clockOffsetHooks.installChecked(::installClockOffsetHooks)
            }
            if (clockOffsetInstalled) {
                applyAllStandaloneClockOffsets()
            }
        } else if (clockOffsetInstalled || standaloneClockOffsets.isNotEmpty() || trackedClockSizes.isNotEmpty()) {
            exitStandaloneClockOffset(restoreHorizontal = true, restoreVertical = true, restoreSize = true)
        }
    }

    fun attachToStatusBar(bar: ViewGroup) {
        if (!isMainThread() || !config.isActive) return
        ensureIds(bar)
        if (isDualZoneBar(bar)) {
            seenDualBars[bar] = true
        }
        if (unifiedInstalled) {
            if (networkLabelHooksInstalled) applyNetworkLabelsToTree(bar)
            if (isDualZoneBar(bar)) attachUnifiedBar(bar)
            return
        }
        if (networkLabelHooksInstalled) {
            applyNetworkLabelsToTree(bar)
        }
        if (leftFastInstalled && leftContainerId != 0) {
            (bar.findViewById<View>(leftContainerId) as? ViewGroup)?.let { left ->
                seenLeftContainers[left] = true
                if (config.isLeftFastActive(combinedEnabled, combinedStyle)) {
                    if (applyLeftContainer(left, config.leftOrder, active = true)) {
                        onLeftLayoutChanged()
                    }
                }
            }
        }
        if (rightFastInstalled && config.isRightFastActive(combinedEnabled, combinedStyle)) {
            discoverTree(bar)
        }
        if (clockOffsetInstalled && isDualZoneBar(bar)) {
            attachClockOffsetToBar(bar)
        }
    }

    fun onIslandUpdated(showing: Boolean, rect: Rect) {
        if (!isMainThread()) return
        if (islandShowing == showing && islandRect == rect) return
        islandShowing = showing
        islandRect.set(rect)
        if (unifiedInstalled) {
            // A common track for each side replaces independent reorder flights. Keep it
            // alive across the measurement passes caused by the final island callback.
            islandMotionUntil = SystemClock.uptimeMillis() + IslandSlotMotion.RELEASE_MS +
                IslandSlotMotion.MOVE_MS + IslandSlotMotion.FADE_MS + 80L
            animateUntilUptimeMs = 0L
            cancelPendingPreDrawFlips()
            flipAnimator.cancelAll(resetToZero = true)
            // The lyric hook reads the new island budget synchronously.
            relayoutAllUnified(OrderLayoutFrame.ISLAND)
        }
    }

    fun onSplitPartsUpdated() {
        if (!isMainThread() || !unifiedInstalled) return
        for (bar in seenDualBars.keys.toList()) {
            if (!bar.isAttachedToWindow) continue
            requestDualLayout(bar, OrderLayoutFrame.STRUCTURE)
            bar.postInvalidateOnAnimation()
        }
        for (bc in seenBatteryContainers.keys.toList()) {
            if (bc.isAttachedToWindow && findAncestorDualZoneBar(bc) == null) scheduleSingleLayout(bc)
        }
    }

    private fun resolveClasses(loader: ClassLoader) {
        if (iconContainerCls == null) {
            val cls = HookBridge.findClassOrNull(CLS_STATUS_ICON_CONTAINER, loader)
            iconContainerCls = cls
            if (cls != null) {
                islandMonitorField = HookBridge.findFieldOrNull(cls, "_islandMonitor")
                ignoredSlotsField = HookBridge.findFieldOrNull(cls, "ignoredSlots")
                reloadField = HookBridge.findFieldOrNull(cls, "reload")
                iconSpacingField = HookBridge.findFieldOrNull(cls, "iconSpacing")
                needsUnderflowField = HookBridge.findFieldOrNull(cls, "needsUnderflow")
            }
        }
        if (batteryContainerCls == null) {
            val cls = HookBridge.findClassOrNull(CLS_STATUS_BATTERY_CONTAINER, loader)
            batteryContainerCls = cls
            if (cls != null) {
                mStatusIconField = HookBridge.findFieldOrNull(cls, "mStatusIcon")
                mBatteryField = HookBridge.findFieldOrNull(cls, "mBattery")
                mIsHideBatteryField = HookBridge.findFieldOrNull(cls, "mIsHideBattery")
                mPrivacyStateField = HookBridge.findFieldOrNull(cls, "mPrivacyState")
                mHomePrivacyContainerField = HookBridge.findFieldOrNull(cls, "mHomePrivacyContainer")
            }
        }
        if (phoneBarCls == null) {
            phoneBarCls = HookBridge.findClassOrNull(CLS_PHONE_STATUS_BAR_VIEW, loader)
        }
        if (keyguardBarCls == null) {
            keyguardBarCls = HookBridge.findClassOrNull(CLS_KEYGUARD_STATUS_BAR_VIEW, loader)
        }
        if (notifContainerCls == null) {
            notifContainerCls = HookBridge.findClassOrNull(CLS_NOTIFICATION_ICON_CONTAINER, loader)
        }
        if (ccFakeIconsCls == null) {
            ccFakeIconsCls = HookBridge.findClassOrNull(CLS_CC_FAKE_ICONS, loader)
        }
        if (mobileViewCls == null) {
            mobileViewCls = HookBridge.findClassOrNull(CLS_MODERN_MOBILE_VIEW, loader)
        }
        headerClockSync.resolve(loader)
        if (folmeStateCls == null) {
            val cls = HookBridge.findClassOrNull(CLS_FOLME_VIEW_STATE, loader)
            folmeStateCls = cls
            if (cls != null) {
                folmeTranslationXField = HookBridge.findFieldOrNull(cls, "translationX")
                resetToTranslationXMethod = HookBridge.findMethodOrNull(
                    cls,
                    "resetToTranslationX",
                    java.lang.Float.TYPE,
                    View::class.java
                )
            }
        }
        if (!stateFieldsResolved) {
            val stateCls = HookBridge.findClassOrNull(CLS_NEW_STATUS_ICON_STATE, loader)
            if (stateCls != null) {
                visibleStateField = HookBridge.findFieldOrNull(stateCls, "visibleState")
                layoutTranslationXField = HookBridge.findFieldOrNull(stateCls, "layoutTranslationX")
            }
            val companionCls = HookBridge.findClassOrNull("$CLS_STATUS_ICON_CONTAINER\$Companion", loader)
            if (companionCls != null) {
                getViewStateFallback = HookBridge.findMethodOrNull(
                    companionCls,
                    "access\$getViewStateFromChild",
                    View::class.java
                )
            }
            stateFieldsResolved = stateCls != null && companionCls != null
        }
    }

    // -------------------------------------------------------------------------
    // Unified dual-zone / single-right / split-mobile / split-iOS-26 engine
    // -------------------------------------------------------------------------

    private fun installUnifiedHooks(): Boolean {
        val iconCls = iconContainerCls
        val batteryCls = batteryContainerCls
        var drivesLayout = false

        if (iconCls != null) {
            if (HookBridge.findMethodOrNull(iconCls, "enableAnimation\$1")?.declaringClass == iconCls) {
                HookBridge.hookReplace(iconCls, "enableAnimation\$1") { _, _ -> false }
            }
            val onLayout = HookBridge.findMethodOrNull(
                iconCls,
                "onLayout",
                java.lang.Boolean.TYPE,
                Integer.TYPE,
                Integer.TYPE,
                Integer.TYPE,
                Integer.TYPE
            )
            if (onLayout?.declaringClass == iconCls) {
                drivesLayout = HookBridge.hookAround(
                    iconCls,
                    "onLayout",
                    java.lang.Boolean.TYPE,
                    Integer.TYPE,
                    Integer.TYPE,
                    Integer.TYPE,
                    Integer.TYPE,
                    before = { target, _ ->
                        val container = target as? ViewGroup ?: return@hookAround null
                        if (!unifiedInstalled || !isMainThread()) return@hookAround null
                        trackIconContainer(container)
                        val prevMonitor = readObject(islandMonitorField, container)
                        if (prevMonitor != null && islandMonitorField != null) {
                            runCatching { islandMonitorField?.set(container, null) }
                            SavedIslandMonitor(prevMonitor)
                        } else {
                            NO_SWAP
                        }
                    },
                    after = { target, _, token ->
                        val container = target as? ViewGroup ?: return@hookAround
                        if (token is SavedIslandMonitor) {
                            runCatching { islandMonitorField?.set(container, token.monitor) }
                        }
                        if (!unifiedInstalled || !isMainThread()) return@hookAround
                        needsUnderflowField?.let { f -> runCatching { f.setBoolean(container, false) } }
                        val ignored = readIgnoredSlots(container)
                        for (i in 0 until container.childCount) {
                            val child = container.getChildAt(i) ?: continue
                            if (!flipAnimator.isAnimating(child)) {
                                val tx = child.translationX
                                if (tx != 0f) resetFolmeTranslationX(child, -tx)
                            }
                            if (isStatusIconLogicallyVisible(child, ignored)) {
                                ensureIconVisibleStateZero(child)
                            }
                        }
                        layoutForStatusIcon(container)
                    }
                ) || drivesLayout
            }
        }

        val fCls = folmeStateCls
        if (fCls != null &&
            HookBridge.findMethodOrNull(fCls, "applyToView", View::class.java, java.lang.Boolean.TYPE)
                ?.declaringClass == fCls
        ) {
            HookBridge.hookAround(
                fCls,
                "applyToView",
                View::class.java,
                java.lang.Boolean.TYPE,
                before = { target, args ->
                    if (!unifiedInstalled || !isMainThread()) return@hookAround null
                    val view = args.getOrNull(0) as? View ?: return@hookAround null
                    val parent = view.parent as? ViewGroup ?: return@hookAround null
                    val tracked = seenIconContainers.containsKey(parent) ||
                        (iconContainerCls?.isInstance(parent) == true).also { if (it) trackIconContainer(parent) }
                    if (!tracked) return@hookAround null
                    val animating = flipAnimator.isAnimating(view)
                    val savedTx = if (animating) view.translationX else 0f
                    if (target != null) {
                        folmeTranslationXField?.let { f -> runCatching { f.setFloat(target, 0f) } }
                    }
                    if (!animating) {
                        val tx = view.translationX
                        if (tx != 0f) resetFolmeTranslationX(view, -tx)
                    }
                    if (animating) SavedFlipTx(view, savedTx) else null
                },
                after = { _, _, token ->
                    val saved = token as? SavedFlipTx ?: return@hookAround
                    if (flipAnimator.isAnimating(saved.view)) {
                        saved.view.translationX = saved.tx
                    }
                }
            )
        }

        if (batteryCls != null &&
            HookBridge.findMethodOrNull(
                batteryCls,
                "onLayout",
                java.lang.Boolean.TYPE,
                Integer.TYPE,
                Integer.TYPE,
                Integer.TYPE,
                Integer.TYPE
            )?.declaringClass == batteryCls
        ) {
            drivesLayout = HookBridge.hookAfter(
                batteryCls,
                "onLayout",
                java.lang.Boolean.TYPE,
                Integer.TYPE,
                Integer.TYPE,
                Integer.TYPE,
                Integer.TYPE
            ) { target, _ ->
                val container = target as? ViewGroup ?: return@hookAfter
                if (!unifiedInstalled || !isMainThread()) return@hookAfter
                seenBatteryContainers[container] = true
                readStatusIcon(container)?.let { seenIconContainers[it] = true }
                layoutForBatteryContainer(container)
            } || drivesLayout
        }

        for (barCls in listOfNotNull(phoneBarCls, keyguardBarCls)) {
            if (HookBridge.findMethodOrNull(barCls, "onAttachedToWindow")?.declaringClass == barCls) {
                drivesLayout = HookBridge.hookAfter(barCls, "onAttachedToWindow") { target, _ ->
                    val bar = target as? ViewGroup ?: return@hookAfter
                    if (!unifiedInstalled || !isMainThread()) return@hookAfter
                    attachUnifiedBar(bar)
                } || drivesLayout
            }
        }

        // Animation, measurement and mirror observers are not sufficient to drive a layout.
        // If a ROM exposes only those, rollback rather than overriding its native behavior.
        if (!drivesLayout) return false

        val nicCls = notifContainerCls
        if (nicCls != null && setMeasuredMethod != null &&
            HookBridge.findMethodOrNull(nicCls, "onMeasure", Integer.TYPE, Integer.TYPE)?.declaringClass == nicCls
        ) {
            HookBridge.hookAfter(nicCls, "onMeasure", Integer.TYPE, Integer.TYPE) { target, _ ->
                val nic = target as? ViewGroup ?: return@hookAfter
                if (!unifiedInstalled || !isMainThread()) return@hookAfter
                clampNotificationIconContainer(nic, unified = true)
            }
        }

        // The same fake header switches between the phone and keyguard, sometimes
        // without changing its measured width or going through onLayout again.
        val fakeCls = ccFakeIconsCls
        if (fakeCls != null &&
            HookBridge.findMethodOrNull(fakeCls, "setStatusBarState", Integer.TYPE)?.declaringClass == fakeCls
        ) {
            HookBridge.hookAfter(fakeCls, "setStatusBarState", Integer.TYPE) { target, _ ->
                if (!unifiedInstalled || !isMainThread() || layingOut || !config.enabled) return@hookAfter
                val delegate = HookBridge.getObjectFieldOrNull(target, "delegate")
                val area = HookBridge.getObjectFieldOrNull(delegate, "statusBarArea") as? ViewGroup ?: return@hookAfter
                layoutSingleRightBar(area)
            }
        }

        val hecCls = headerClockSync.controllerClass
        if (hecCls != null && headerClockSync.updateLocationMethod?.declaringClass == hecCls) {
            // View.layout() fires OnLayoutChangeListener on MiuiClock before onGlobalLayout()
            // re-applies offsetLeftAndRight(), and offsetLeftAndRight() never re-fires it.
            // Keep NotificationHeaderExpandController anchored to the clock's resting unified X.
            HookBridge.hookAfter(hecCls, "updateNotificationLocation") { target, _ ->
                if (!unifiedInstalled || !isMainThread() || target == null) return@hookAfter
                headerClockSync.onLocationUpdated(target)
            }
        }

        return true
    }

    private fun exitUnifiedMode(animate: Boolean, restoreClockSize: Boolean = true) {
        unifiedHooks.clear()
        unifiedInstalled = false
        islandMotionUntil = 0L
        cancelPendingPreDrawFlips()

        for (binding in globalLayoutBindings.values.toList()) {
            binding.dispose()
        }
        globalLayoutBindings.clear()
        for (pending in pendingSingleLayouts.values.toList()) pending.dispose()
        pendingSingleLayouts.clear()

        for (view in orderClips.keys.toList()) releaseOrderClip(view)
        barAdjustedViews.clear()

        // Capture last visual positions of visible non-statusIcon views for return FLIP after relayout.
        val returnSnapshots = IdentityHashMap<ViewGroup, MutableList<Pair<WeakReference<View>, Float>>>()
        if (animate && ValueAnimator.areAnimatorsEnabled()) {
            for (view in shiftedViews.keys.toList()) {
                if (!view.isAttachedToWindow || !view.isShown || isStatusIconChild(view)) continue
                val visX = flipAnimator.visualLeftOf(view) ?: lastPlacedLeft[view]?.toFloat() ?: continue
                val dualBar = findAncestorDualZoneBar(view)
                val host = if (dualBar != null) findDualZoneContents(dualBar) else findAncestorBatteryContainer(view)
                if (host != null && host.isAttachedToWindow && host.isShown && offsetXToContents(view, host) != null) {
                    returnSnapshots.getOrPut(host) { ArrayList(6) }.add(WeakReference(view) to visX)
                }
            }
        }

        val parentsToRelayout = HashSet<ViewGroup>()
        for (statusIcon in seenIconContainers.keys.toList()) {
            val statusShown = animate && statusIcon.isAttachedToWindow && statusIcon.isShown &&
                ValueAnimator.areAnimatorsEnabled()
            val statusOffset = if (statusShown) {
                val dualBar = findAncestorDualZoneBar(statusIcon)
                if (dualBar != null) {
                    findDualZoneContents(dualBar)?.let { offsetXToContents(statusIcon, it) }
                } else {
                    statusIcon.left
                }
            } else {
                null
            }
            for (i in 0 until statusIcon.childCount) {
                val child = statusIcon.getChildAt(i) ?: continue
                val prevVis = if (statusOffset != null) {
                    flipAnimator.visualLeftOf(child) ?: lastPlacedLeft[child]?.toFloat()
                } else {
                    null
                }
                flipAnimator.cancel(child, resetToZero = true)
                if (child.left != 0) child.offsetLeftAndRight(-child.left)
                if (prevVis != null && statusOffset != null) {
                    val localVis = prevVis - statusOffset
                    resetFolmeTranslationX(child, localVis - child.translationX)
                }
            }
            reloadField?.let { f -> runCatching { f.setBoolean(statusIcon, true) } }
            parentsToRelayout.add(statusIcon)
        }
        flipAnimator.cancelAll(resetToZero = true)
        for (view in shiftedViews.keys.toList()) {
            val parent = view.parent as? ViewGroup
            if (parent != null) parentsToRelayout.add(parent)
        }
        shiftedViews.clear()
        for ((clock, state) in unifiedClockOffsetsY.entries.toList()) {
            if (state.appliedDy != 0 && state.expectedTop != NO_EXPECTED_TOP && clock.top == state.expectedTop) {
                clock.offsetTopAndBottom(-state.appliedDy)
            }
            (clock.parent as? ViewGroup)?.let { parentsToRelayout.add(it) }
        }
        unifiedClockOffsetsY.clear()
        if (restoreClockSize) {
            restoreAllClockTextSizes(parentsToRelayout)
        }
        lastPlacedLeft.clear()
        headerClockSync.clearAllAnchors()
        for (parent in splitMobileParents.keys.toList()) {
            parentsToRelayout.add(parent)
        }
        splitMobileParents.clear()

        for ((area, prev) in savedNotifLp.entries.toList()) {
            val lp = area.layoutParams as? LinearLayout.LayoutParams
            if (lp != null && (lp.width != prev.width || lp.weight != prev.weight)) {
                lp.width = prev.width
                lp.weight = prev.weight
                area.layoutParams = lp
            }
        }
        savedNotifLp.clear()

        for ((group, prev) in savedClip.entries.toList()) {
            if (group.clipChildren != prev.clipChildren) group.clipChildren = prev.clipChildren
            if (group.clipToPadding != prev.clipToPadding) group.clipToPadding = prev.clipToPadding
        }
        savedClip.clear()

        notifTarget = null
        lastNotifBudgetPx = -1
        nativeNotificationDemand.clear()
        emitLyricBudget(null, null)
        emitNotifBudget(null)

        for ((host, items) in returnSnapshots) {
            schedulePreDrawFlip(host, items)
        }

        for (parent in parentsToRelayout) {
            if (parent.isAttachedToWindow) {
                parent.forceLayout()
                parent.requestLayout()
            }
        }
        for (bar in seenDualBars.keys.toList()) {
            if (bar.isAttachedToWindow) {
                bar.forceLayout()
                bar.requestLayout()
            }
        }
        for (bc in seenBatteryContainers.keys.toList()) {
            if (bc.isAttachedToWindow) {
                bc.forceLayout()
                bc.requestLayout()
            }
        }
        headerClockSync.scheduleNativeRefresh()
    }

    private fun resetSplitMobileViews() {
        for (parent in splitMobileParents.keys.toList()) {
            for (i in 0 until parent.childCount) {
                val child = parent.getChildAt(i)
                flipAnimator.cancel(child, resetToZero = true)
                releaseOrderClip(child)
                shiftedViews.remove(child)
                lastPlacedLeft.remove(child)
            }
            if (parent.isAttachedToWindow) {
                parent.forceLayout()
                parent.requestLayout()
            }
        }
        splitMobileParents.clear()
    }

    private fun attachUnifiedBar(bar: ViewGroup) {
        seenDualBars[bar] = true
        if (globalLayoutBindings[bar] == null) discoverTree(bar)
        requestDualLayout(bar, OrderLayoutFrame.STRUCTURE)
    }

    private fun requestDualLayout(bar: ViewGroup, reason: Int) {
        if (!bar.isAttachedToWindow) return
        val existing = globalLayoutBindings[bar]
        if (existing == null || !existing.isAttached()) registerDualZoneBar(bar)
        val binding = globalLayoutBindings[bar]
        if (binding != null && binding.isAttached()) binding.invalidate(reason)
        else layoutDualZoneBar(bar)
    }

    private fun registerDualZoneBar(bar: ViewGroup) {
        val contents = findDualZoneContents(bar) ?: return
        val existing = globalLayoutBindings[bar]
        if (existing != null && existing.isAliveFor(contents)) return
        existing?.dispose()
        globalLayoutBindings[bar] = DualZoneGuardBinding(
            bar = bar,
            contents = contents,
            isActive = { unifiedInstalled && isMainThread() },
            isLayingOut = { layingOut },
            correctPosition = ::correctPosition,
            onRebind = ::registerDualZoneBar,
            onRelease = { host ->
                globalLayoutBindings.remove(host)
                releaseBarClips(host)
            },
            onRelayout = { layoutDualZoneBar(it) }
        )
    }

    private fun relayoutAllUnified(reason: Int = OrderLayoutFrame.STRUCTURE) {
        if (!unifiedInstalled || !isMainThread()) return
        val handledBatteryContainers = IdentityHashMap<ViewGroup, Boolean>()
        for (bar in seenDualBars.keys.toList()) {
            if (!bar.isAttachedToWindow) continue
            registerDualZoneBar(bar)
            globalLayoutBindings[bar]?.invalidate(reason)
            val bc = layoutDualZoneBar(bar)
            if (bc != null) handledBatteryContainers[bc] = true
        }
        for (bc in seenBatteryContainers.keys.toList()) {
            if (!bc.isAttachedToWindow || handledBatteryContainers.containsKey(bc)) continue
            if (findAncestorDualZoneBar(bc) != null) continue
            layoutSingleRightBar(bc)
        }
    }

    private fun layoutForStatusIcon(statusIcon: ViewGroup) {
        val bc = statusIcon.parent as? ViewGroup ?: return
        if (batteryContainerCls?.isInstance(bc) == true) {
            layoutForBatteryContainer(bc)
        }
    }

    private fun layoutForBatteryContainer(batteryContainer: ViewGroup) {
        val dualBar = findAncestorDualZoneBar(batteryContainer)
        if (dualBar != null) {
            seenDualBars[dualBar] = true
            requestDualLayout(dualBar, OrderLayoutFrame.GEOMETRY)
        } else {
            scheduleSingleLayout(batteryContainer)
        }
    }

    private fun scheduleSingleLayout(host: ViewGroup) {
        if (!host.isAttachedToWindow || pendingSingleLayouts[host]?.isPending == true) return
        if (!host.viewTreeObserver.isAlive) return layoutSingleRightBar(host)
        val ref = WeakReference(host)
        pendingSingleLayouts[host] = OneShotHeaderRefresh(host) {
            val current = ref.get() ?: return@OneShotHeaderRefresh
            pendingSingleLayouts.remove(current)
            if (unifiedInstalled && findAncestorDualZoneBar(current) == null) layoutSingleRightBar(current)
        }
        if (!host.isInLayout) host.postInvalidateOnAnimation()
    }

    private fun layoutDualZoneBar(bar: ViewGroup): ViewGroup? {
        if (layingOut || !bar.isAttachedToWindow) return null
        ensureIds(bar)
        val contents = findDualZoneContents(bar) ?: return null
        if (contents.width <= 0 || contents.height <= 0) return null
        val isKeyguard = keyguardBarCls?.isInstance(bar) == true
        val views = resolveDualZoneViews(bar, contents, isKeyguard)
        val frame = globalLayoutBindings[bar]?.frame
        frame?.begin(contents.drawingTime)
        views.batteryContainer?.let { seenBatteryContainers[it] = true }
        views.statusIcon?.let { seenIconContainers[it] = true }

        var syncedPhoneClock: View? = null
        var mirrorLayoutChanged = false
        layingOut = true
        try {
            val isRtl = contents.layoutDirection == View.LAYOUT_DIRECTION_RTL
            val density = contents.resources.displayMetrics.density
            val gapPx = (3f * density).roundToInt()

            disableDualZoneClipping(bar, contents, isKeyguard, views)
            applyClockTextSize(views.clock, activeClockSizeScale())
            val island = islandInContentsX(contents)
            val base = computeDualZoneBounds(
                contents, isKeyguard, isRtl, gapPx, density, views.batteryContainer, island
            )
            val restingBase = if (island == null) {
                base
            } else {
                computeDualZoneBounds(
                    contents, isKeyguard, isRtl, gapPx, density, views.batteryContainer, islandRange = null
                )
            }
            val splitParts = views.batteryContainer?.let { splitPartsProvider(it) }
            val byItem = collectAllPiecesByItem(
                contents = contents,
                clock = views.clock,
                lyricView = views.lyricView,
                notifArea = views.notifArea,
                batteryContainer = views.batteryContainer,
                statusIcon = views.statusIcon,
                battery = views.battery,
                splitParts = splitParts,
                density = density
            )
            val iconSpacing = views.statusIcon?.let { readInt(iconSpacingField, it, -1) } ?: -1
            val splitGap = splitParts?.gapPx ?: gapPx
            val leftCollected = flattenOrder(config.leftOrder, byItem)
            val rightOrder = if (splitParts != null) config.ios26PartOrder(config.rightOrder) else config.rightOrder
            val rightCollected = flattenOrder(rightOrder, byItem)
            val phoneBase = if (isKeyguard) base else withPhoneInsets(
                base, contents, views, leftCollected.firstOrNull(), isRtl
            )
            val clockDyPx = clockOffsetYPx(density)
            val allViews = ArrayList<View>(leftCollected.size + rightCollected.size)
            val leftInputs = toPlannerInputs(
                leftCollected, allViews, gapPx, iconSpacing, splitGap, density, isRtl
            )
            val rightInputs = toPlannerInputs(
                rightCollected, allViews, gapPx, iconSpacing, splitGap, density, isRtl
            )
            val animateIsland = contents.isShown && (island != null || SystemClock.uptimeMillis() < islandMotionUntil)
            val corridor = if (animateIsland && !isKeyguard) {
                islandMotionBounds(bar, contents, phoneBase, base, density)
            } else phoneBase
            val travelBase = if (island != null && corridor !== phoneBase) {
                IslandSlotMotion.shiftStart(phoneBase, corridor, leftInputs, isRtl)
            } else phoneBase
            val bounds = fitDualZoneBounds(
                bar, contents, travelBase, isRtl, density, island != null, leftInputs, rightInputs, base
            )
            val outputs = frame?.plan(isRtl, bounds, leftInputs, rightInputs)
                ?: StatusBarOrderPlanner.planDualZoneLayout(isRtl, bounds, leftInputs, rightInputs)
            if (!isKeyguard) {
                val side = config.sideOf(StatusBarItem.LYRIC)
                val pieces = if (side == BarSide.LEFT) leftInputs else rightInputs
                val lyric = views.lyricView
                val needsProbe = lyric is LyricSlotInfo && needsLyricProbe(
                    pieces, lyric.replacesClock && !config.isClockAndLyricOppositeSides,
                    lyric.replacesNotifications
                )
                var active = StatusBarOrderPlanner.slotBudget(bounds, side, isRtl, pieces, outputs, StatusBarItem.LYRIC)
                var resting = active
                if (lyric is LyricSlotInfo && (needsProbe || island != null)) {
                    // Probe a hidden or unmeasured lyric on its own side only. Recompute adjacency
                    // without the clock/notifications that will yield once the lyric can draw.
                    val start = side == BarSide.LEFT
                    val projected = ArrayList<CollectedPiece>(pieces.size + 1)
                    for (item in if (start) config.leftOrder else rightOrder) {
                        when {
                            item == StatusBarItem.LYRIC -> {
                                val min = lyric.minimumSlotPx
                                projected.add(CollectedPiece(lyric, item, min, isLyric = true, minWidth = min))
                            }
                            item == StatusBarItem.CLOCK && lyric.replacesClock -> continue
                            item == StatusBarItem.NOTIFICATIONS && lyric.replacesNotifications -> continue
                            else -> byItem[item]?.let { projected.addAll(it) }
                        }
                    }
                    fun probe(zone: ZoneBounds, avoidIsland: Boolean): Int {
                        val input = toPlannerInputs(projected, null, gapPx, iconSpacing, splitGap, density, isRtl)
                        val inset = withPhoneInsets(zone, contents, views,
                            if (start) projected.firstOrNull() else leftCollected.firstOrNull(), isRtl)
                        val travel = if (start && avoidIsland && animateIsland) {
                            IslandSlotMotion.shiftStart(inset, islandMotionBounds(bar, contents, inset, zone, density), input, isRtl)
                        } else inset
                        val fitted = fitDualZoneBounds(
                            bar, contents, travel, isRtl, density, avoidIsland,
                            if (start) input else mutableListOf(), if (start) mutableListOf() else input, zone
                        )
                        return StatusBarOrderPlanner.probeLyricBudget(fitted, side, isRtl, input)
                    }
                    if (needsProbe) active = probe(base, island != null)
                    resting = if (island == null) active else maxOf(active, probe(restingBase, false))
                }
                emitLyricBudget(resting, if (island == null) null else active)
                updateNotificationBudget(bounds, isRtl, leftInputs, rightInputs, allViews, outputs, views.notifArea)
            }
            applyLayoutOutputs(
                barKey = bar,
                contents = contents,
                allViews = allViews,
                outputs = outputs,
                isRtl = isRtl,
                batteryView = splitParts?.batteryView ?: views.battery,
                leftInputCount = leftInputs.size,
                lyricView = views.lyricView
            )
            val clockExpectedTop = applyUnifiedClockVerticalOffset(views.clock, clockDyPx)

            val parkedClockLeft = if (!isKeyguard && views.clock != null) {
                val (synced, parked) = syncPhoneClockAnchor(
                    contents, views.clock, views.batteryContainer, isRtl,
                    leftInputs.size, allViews, outputs, gapPx
                )
                syncedPhoneClock = synced
                parked
            } else {
                NO_EXPECTED_LEFT
            }

            globalLayoutBindings[bar]?.takeIf { it.isAliveFor(contents) }?.let { binding ->
                // On release the outer limit must still admit the previous position until
                // the clock eases back. The inner limit always follows the new island.
                val trackBounds = if (!animateIsland) bounds else bounds.copy(
                    leftStart = minOf(bounds.leftStart, corridor.leftStart),
                    rightEnd = maxOf(bounds.rightEnd, corridor.rightEnd)
                )
                binding.planMotion(
                    trackBounds, allViews, outputs, leftInputs.size, isRtl, animateIsland, phoneBase,
                    views.leftContainer, views.batteryContainer
                )
                if (!isKeyguard) {
                    val next = capturePhoneIconLayout(contents, isRtl, views, leftInputs, rightInputs, outputs)
                    if (binding.phoneIcons != next) {
                        binding.phoneIcons = next
                        mirrorLayoutChanged = true
                    }
                }
                updateDualZoneGuard(
                    binding = binding,
                    contents = contents,
                    views = views,
                    splitParts = splitParts,
                    allViews = allViews,
                    outputs = outputs,
                    parkedClockLeft = parkedClockLeft,
                    clockExpectedTop = clockExpectedTop
                )
            }
        } finally {
            layingOut = false
        }
        if (mirrorLayoutChanged) notifyCcMirrors(bar)
        val phoneClock = syncedPhoneClock
        if (phoneClock != null && headerClockSync.hasControllers) {
            headerClockSync.syncControllers(phoneClock)
        }
        return views.batteryContainer
    }

    private fun resolveDualZoneViews(bar: ViewGroup, contents: ViewGroup, isKeyguard: Boolean): DualZoneViews {
        val batteryContainer = findBatteryContainerIn(contents)
        val leftContainer = if (!isKeyguard && leftContainerId != 0) {
            contents.findViewById<View>(leftContainerId) as? ViewGroup
        } else null
        val notifArea = if (isKeyguard) null else PhoneNotificationArea.resolve(bar)?.area
        if (notifArea != null && notifArea.parent === leftContainer) ensureNotifWrapped(notifArea)
        return DualZoneViews(
            leftContainer = leftContainer,
            clock = resolveClockView(contents, isKeyguard),
            lyricView = if (!isKeyguard && leftContainer != null) findLyricView(leftContainer) else null,
            notifArea = notifArea,
            batteryContainer = batteryContainer,
            statusIcon = batteryContainer?.let { readStatusIcon(it) },
            battery = batteryContainer?.let { readBattery(it) }
        )
    }

    private fun disableDualZoneClipping(bar: ViewGroup, contents: ViewGroup, isKeyguard: Boolean, views: DualZoneViews) {
        disableClippingChain(contents, bar)
        if (isKeyguard && keyguardLeftSideId != 0) {
            (contents.findViewById<View>(keyguardLeftSideId) as? ViewGroup)?.let { disableClippingChain(it, bar) }
        }
        views.leftContainer?.let { disableClippingChain(it, bar) }
        views.clock?.let { (it.parent as? ViewGroup)?.let { p -> disableClippingChain(p, bar) } }
        views.notifArea?.let { disableClippingChain(it, bar) }
        views.batteryContainer?.let { disableClippingChain(it, bar) }
        views.statusIcon?.let { disableClippingChain(it, bar) }
        views.battery?.let { (it.parent as? ViewGroup)?.let { p -> disableClippingChain(p, bar) } }
    }

    /** Resolve resting positions from the hosts, never from children already moved by this hook. */
    private fun withPhoneInsets(
        base: ZoneBounds, contents: ViewGroup, views: DualZoneViews,
        first: CollectedPiece?, isRtl: Boolean
    ): ZoneBounds {
        fun inset(host: ViewGroup?, right: Boolean, margin: Int, fallback: Int): Int {
            if (host == null || host.visibility == View.GONE) return fallback
            val x = offsetXToContents(host, contents) ?: return fallback
            return StatusBarOrderPlanner.nativeOuterInset(
                x, host.width, contents.width, right,
                if (right) host.paddingRight else host.paddingLeft, margin, fallback
            )
        }
        val startMargin = if (first != null && first.view.parent === views.leftContainer) {
            (first.view.layoutParams as? ViewGroup.MarginLayoutParams)?.marginStart ?: 0
        } else 0
        val start = inset(views.leftContainer, isRtl, startMargin, contents.paddingStart)
        val end = inset(views.batteryContainer, !isRtl, 0, contents.paddingEnd)
        return StatusBarOrderPlanner.preserveOuterInsets(base, contents.width, start, end, isRtl)
    }

    private fun batterySlotGap(first: CollectedPiece, second: CollectedPiece, fallback: Int): Int {
        val icons = first.view.parent as? ViewGroup ?: return fallback
        val host = icons.parent as? ViewGroup ?: return fallback
        if (second.view.parent !== host || icons.visibility == View.GONE) return fallback
        return StatusBarOrderPlanner.nativeBatteryGap(
            host.width, host.paddingEnd, second.width, icons.left, icons.width, icons.paddingEnd,
            host.layoutDirection == View.LAYOUT_DIRECTION_RTL, fallback
        )
    }

    private fun islandMotionBounds(
        bar: ViewGroup, contents: ViewGroup, base: ZoneBounds, reserved: ZoneBounds,
        density: Float
    ): ZoneBounds {
        if (clockOffsetXPx(density) != 0) return base
        val origin = offsetXToContents(contents, bar) ?: return base
        val cutout = contents.rootWindowInsets?.displayCutout
        val safe = (16f * density).roundToInt()
        val cap = (6f * density).roundToInt()
        // A privacy indicator or carrier owns its entire edge. Otherwise allow a bounded
        // amount of native motion, independent of where the icon originally lived.
        val leftRoom = if (reserved.leftStart == contents.paddingLeft) {
            origin + base.leftStart - maxOf(safe, cutout?.safeInsetLeft ?: 0)
        } else 0
        val rightRoom = if (reserved.rightEnd == contents.width - contents.paddingRight) {
            bar.width - origin - base.rightEnd - maxOf(safe, cutout?.safeInsetRight ?: 0)
        } else 0
        return base.copy(
            leftStart = base.leftStart - leftRoom.coerceIn(0, cap),
            rightEnd = base.rightEnd + rightRoom.coerceIn(0, cap)
        )
    }

    private fun fitDualZoneBounds(
        bar: ViewGroup,
        contents: ViewGroup,
        base: ZoneBounds,
        isRtl: Boolean,
        density: Float,
        island: Boolean,
        left: MutableList<LayoutPieceInput>,
        right: MutableList<LayoutPieceInput>,
        reserved: ZoneBounds
    ): ZoneBounds {
        val dx = clockOffsetXPx(density)
        if (dx == 0 && !island) return base
        // The round corners and side cutouts are not usable, even when clipping is off.
        // A non-padding edge belongs to a carrier, alarm or privacy indicator.
        val origin = offsetXToContents(contents, bar) ?: 0
        val cutout = contents.rootWindowInsets?.displayCutout
        val safe = (16f * density).roundToInt()
        val leftRoom = if (reserved.leftStart == contents.paddingLeft) {
            origin + base.leftStart - maxOf(safe, cutout?.safeInsetLeft ?: 0)
        } else 0
        val rightRoom = if (reserved.rightEnd == contents.width - contents.paddingRight) {
            bar.width - origin - base.rightEnd - maxOf(safe, cutout?.safeInsetRight ?: 0)
        } else 0
        val minGap = density.roundToInt().coerceAtLeast(1)
        val start = StatusBarOrderPlanner.fitZone(
            if (isRtl) right else left, base.leftEnd - base.leftStart, isRtl, isRtl,
            dx, leftRoom, minGap, island
        )
        val end = StatusBarOrderPlanner.fitZone(
            if (isRtl) left else right, base.rightEnd - base.rightStart, !isRtl, isRtl,
            dx, rightRoom, minGap, island
        )
        return if (start == 0 && end == 0) base else base.copy(
            leftStart = base.leftStart + start, rightEnd = base.rightEnd - end
        )
    }

    private fun computeDualZoneBounds(
        contents: ViewGroup,
        isKeyguard: Boolean,
        isRtl: Boolean,
        gapPx: Int,
        density: Float,
        batteryContainer: ViewGroup?,
        islandRange: Pair<Int, Int>?
    ): ZoneBounds {
        val cutoutRange = resolveCutoutRangeInContents(contents)
        val leadingReserve = resolveLeadingReservePx(contents, isKeyguard, isRtl, gapPx)
        val privacyReserve = batteryContainer?.let { resolvePrivacyReservePx(it, gapPx) } ?: 0
        return StatusBarOrderPlanner.computeZoneBounds(
            totalWidth = contents.width,
            paddingLeft = contents.paddingLeft,
            paddingRight = contents.paddingRight,
            hasCutout = cutoutRange != null,
            cutoutLeft = cutoutRange?.first ?: 0,
            cutoutRight = cutoutRange?.second ?: 0,
            islandShowing = islandRange != null,
            islandLeft = islandRange?.first ?: 0,
            islandRight = islandRange?.second ?: 0,
            islandGapPx = (4f * density).roundToInt(),
            leadingLeftReservePx = if (!isRtl) leadingReserve else privacyReserve,
            trailingRightReservePx = if (!isRtl) privacyReserve else leadingReserve
        )
    }

    private fun syncPhoneClockAnchor(
        contents: ViewGroup,
        clock: View,
        batteryContainer: ViewGroup?,
        isRtl: Boolean,
        leftInputCount: Int,
        allViews: List<View>,
        outputs: List<LayoutPieceOutput>,
        gapPx: Int
    ): Pair<View?, Int> {
        val prev = headerClockSync.anchorOf(clock)
        if (clock.visibility == View.GONE || isExternallyMasked(clock)) {
            headerClockSync.clearAnchor(clock)
            return null to NO_EXPECTED_LEFT
        }
        val side = config.sideOf(StatusBarItem.CLOCK)
        val placed = lastPlacedLeft[clock]
        if (placed != null) {
            val slot = if (side == BarSide.RIGHT && config.enabled && batteryContainer != null) {
                offsetXToContents(batteryContainer, contents)?.let { iconsLeft ->
                    StatusBarOrderPlanner.mirrorClockSlot(
                        isRtl, config.rightOrder, iconsLeft, batteryContainer.width,
                        leftInputCount, allViews.indexOf(clock), outputs, gapPx
                    )
                }
            } else null
            if (prev == null || prev.targetLeftPx != placed || prev.mirrorSlot != slot ||
                prev.side != side || prev.contentsWidth != contents.width
            ) {
                headerClockSync.setAnchor(clock, ClockAnchor(placed, side, contents.width, slot))
            }
            return clock to NO_EXPECTED_LEFT
        }
        if (clock.visibility == View.INVISIBLE && prev != null &&
            prev.side == side && prev.contentsWidth == contents.width
        ) {
            if (prev.mirrorSlot != null) headerClockSync.setAnchor(clock, prev.copy(mirrorSlot = null))
            val cur = plannedX(clock, contents)
            if (cur != null && cur != prev.targetLeftPx) {
                clock.offsetLeftAndRight(prev.targetLeftPx - cur)
                shiftedViews[clock] = true
            }
            val parked = if (plannedX(clock, contents) == prev.targetLeftPx) {
                prev.targetLeftPx
            } else {
                NO_EXPECTED_LEFT
            }
            return clock to parked
        }
        headerClockSync.clearAnchor(clock)
        return null to NO_EXPECTED_LEFT
    }

    private fun capturePhoneIconLayout(
        contents: ViewGroup,
        isRtl: Boolean,
        views: DualZoneViews,
        leftInputs: List<LayoutPieceInput>,
        rightInputs: List<LayoutPieceInput>,
        outputs: List<LayoutPieceOutput>
    ): PhoneIconLayout? {
        val bc = views.batteryContainer
        if (!config.isActive || bc == null || bc.width <= 0 || views.statusIcon == null) return null
        return offsetXToContents(bc, contents)?.let { start ->
            PhoneIconLayout(
                config, isRtl, contents.width,
                if (isRtl) start else start + bc.width,
                views.clock?.let { headerClockSync.mirrorSlotOf(it) },
                leftInputs, rightInputs, outputs
            )
        }
    }

    private fun updateDualZoneGuard(
        binding: DualZoneGuardBinding,
        contents: ViewGroup,
        views: DualZoneViews,
        splitParts: Ios26SplitParts?,
        allViews: List<View>,
        outputs: List<LayoutPieceOutput>,
        parkedClockLeft: Int,
        clockExpectedTop: Int
    ) {
        binding.beginGuard()
        views.clock?.let { binding.watch(it) }
        views.lyricView?.let { binding.watch(it) }
        views.notifArea?.let { area ->
            binding.watch(area)
            for (i in 0 until area.childCount) area.getChildAt(i)?.let { binding.watch(it) }
        }
        views.battery?.let { binding.watch(it) }
        splitParts?.let { parts ->
            parts.signalView?.let { binding.watch(it) }
            parts.networkView?.let { binding.watch(it) }
            binding.watch(parts.batteryView)
        }
        views.statusIcon?.let { icons ->
            for (i in 0 until icons.childCount) icons.getChildAt(i)?.let { binding.watch(it) }
        }
        for (out in outputs) {
            val view = allViews.getOrNull(out.id) ?: continue
            val placedLeft = if (out.visible && plannedX(view, contents) == out.targetLeftPx) {
                out.targetLeftPx
            } else NO_EXPECTED_LEFT
            val placedTop = if (view === views.clock && clockExpectedTop != NO_EXPECTED_TOP && view.top == clockExpectedTop) {
                clockExpectedTop
            } else NO_EXPECTED_TOP
            binding.watch(
                view = view,
                expectedLeft = placedLeft,
                expectedTop = placedTop
            )
        }
        if (views.clock != null && (parkedClockLeft != NO_EXPECTED_LEFT || clockExpectedTop != NO_EXPECTED_TOP)) {
            binding.watch(
                view = views.clock,
                expectedLeft = parkedClockLeft,
                expectedTop = clockExpectedTop
            )
        }
        binding.endGuard()
    }

    private fun notifyCcMirrors(bar: ViewGroup) {
        val displayId = bar.display?.displayId
        for (area in seenBatteryContainers.keys.toList()) {
            if (area.isAttachedToWindow && area.display?.displayId == displayId && findCcMirror(area) != null) {
                layoutSingleRightBar(area)
            }
        }
    }

    private fun findCcMirror(area: ViewGroup): ViewGroup? {
        val cls = ccFakeIconsCls ?: return null
        var parent = area.parent as? ViewGroup
        while (parent != null) {
            if (cls.isInstance(parent)) return parent
            parent = parent.parent as? ViewGroup
        }
        return null
    }

    private fun resolvePhoneIcons(mirror: ViewGroup, isRtl: Boolean): PhoneIconLayout? {
        val delegate = HookBridge.getObjectFieldOrNull(mirror, "delegate") ?: return null
        val state = HookBridge.getIntField(delegate, "mStatusBarState", -1)
        if (state != 0) return null
        val displayId = mirror.display?.displayId ?: return null
        for ((bar, binding) in globalLayoutBindings) {
            val source = binding.phoneIcons ?: continue
            if (!bar.isAttachedToWindow || bar.display?.displayId != displayId) continue
            val contents = findDualZoneContents(bar) ?: continue
            if (!binding.isAliveFor(contents) || !contents.isAttachedToWindow ||
                contents.layoutDirection != mirror.layoutDirection ||
                !source.matches(state, config, isRtl, contents.width)
            ) continue
            if (source.clockSlot != null) {
                val clock = resolveClockView(contents, false) ?: continue
                if (!clock.isAttachedToWindow || clock.visibility == View.GONE || isExternallyMasked(clock)) continue
            }
            return source
        }
        return null
    }

    private fun layoutSingleRightBar(batteryContainer: ViewGroup) {
        if (layingOut || !batteryContainer.isAttachedToWindow) return
        pendingSingleLayouts.remove(batteryContainer)?.dispose()
        if (batteryContainer.width <= 0 || batteryContainer.height <= 0) return
        ensureIds(batteryContainer)
        val statusIcon = readStatusIcon(batteryContainer)
        val battery = readBattery(batteryContainer)
        if (statusIcon != null) seenIconContainers[statusIcon] = true

        layingOut = true
        try {
            val isRtl = batteryContainer.layoutDirection == View.LAYOUT_DIRECTION_RTL
            val density = batteryContainer.resources.displayMetrics.density
            val gapPx = (3f * density).roundToInt()

            disableClipping(batteryContainer)
            statusIcon?.let { disableClipping(it) }
            (batteryContainer.parent as? ViewGroup)?.let { disableClipping(it) }

            val privacyReserve = resolvePrivacyReservePx(batteryContainer, gapPx)
            val zoneStart = batteryContainer.paddingLeft + if (isRtl) privacyReserve else 0
            val zoneEnd = (batteryContainer.width - batteryContainer.paddingRight - if (!isRtl) privacyReserve else 0)
                .coerceAtLeast(zoneStart)

            val splitParts = splitPartsProvider(batteryContainer)
            val byItem = collectAllPiecesByItem(
                contents = batteryContainer,
                clock = null,
                lyricView = null,
                notifArea = null,
                batteryContainer = batteryContainer,
                statusIcon = statusIcon,
                battery = battery,
                splitParts = splitParts,
                density = density
            )
            val iconSpacing = statusIcon?.let { readInt(iconSpacingField, it, -1) } ?: -1
            val splitGap = splitParts?.gapPx ?: gapPx

            val order = config.controlCenterOrder
            val collected = flattenOrder(if (splitParts != null) config.ios26PartOrder(order) else order, byItem)
            val allViews = ArrayList<View>(collected.size)
            val inputs = toPlannerInputs(collected, allViews, gapPx, iconSpacing, splitGap, density, isRtl)
            val mirror = if (config.isActive) findCcMirror(batteryContainer) else null
            val phone = mirror?.let { resolvePhoneIcons(it, isRtl) }
            val outputs = if (mirror != null && phone != null) {
                disableClippingChain(batteryContainer, mirror)
                phone.project(inputs, zoneStart, zoneEnd, batteryContainer.width, nativeNetworkInShade)
            } else {
                StatusBarOrderPlanner.planSingleEndZoneLayout(isRtl, zoneStart, zoneEnd, inputs)
            }
            applyLayoutOutputs(batteryContainer, batteryContainer, allViews, outputs, isRtl, splitParts?.batteryView ?: battery)
        } finally {
            layingOut = false
        }
    }

    private fun collectAllPiecesByItem(
        contents: ViewGroup,
        clock: View?,
        lyricView: View?,
        notifArea: ViewGroup?,
        batteryContainer: ViewGroup?,
        statusIcon: ViewGroup?,
        battery: View?,
        splitParts: Ios26SplitParts?,
        density: Float
    ): Map<StatusBarItem, List<CollectedPiece>> {
        val map = HashMap<StatusBarItem, MutableList<CollectedPiece>>(StatusBarItem.entries.size)
        fun add(piece: CollectedPiece) {
            map.getOrPut(piece.item) { ArrayList(2) }.add(piece)
        }

        if (clock != null && clock.visibility != View.GONE && !isExternallyMasked(clock)) {
            val cw = clock.width.coerceAtLeast(clock.measuredWidth)
            if (cw > 0) {
                add(
                    CollectedPiece(
                        view = clock,
                        item = StatusBarItem.CLOCK,
                        width = cw,
                        // HyperOS hides MiuiClock with View.INVISIBLE (not GONE) while the shade is
                        // expanded or during keyguard transitions. Keep its slot positioned so
                        // siblings do not shift and INVISIBLE -> VISIBLE (which skips requestLayout)
                        // never reveals the clock back at its native left=0 position.
                        // Never mark it as a droppable placeholder: an INVISIBLE clock must keep its
                        // slot exactly like a visible one (same overflow priority), otherwise status
                        // icons slide into the hole on shade expand and overlap it on collapse.
                        isPlaceholder = false
                    )
                )
            }
        }
        if (lyricView != null && lyricView.visibility == View.VISIBLE && !isExternallyMasked(lyricView)) {
            val lyric = lyricView as? LyricSlotInfo
            val lw = lyricView.width.coerceAtLeast(lyricView.measuredWidth)
            val minimum = lyric?.minimumSlotPx ?: minimumLyricSlotPx(density)
            if (lw > 0 && lyric?.hasLyricContent != false) {
                add(
                    CollectedPiece(
                        view = lyricView,
                        item = StatusBarItem.LYRIC,
                        width = lw.coerceAtLeast(minimum),
                        isLyric = true,
                        minWidth = minimum
                    )
                )
            }
        }
        if (notifArea != null) {
            val layer = visibleNotificationLayer(notifArea)
            // A hidden grid measures zero. Its intrinsic size must still take part in the
            // next plan, or closing the island can never give it a full slot back.
            val grid = layer as? NotificationGridSlot
            val minimum = grid?.minimumSlotPx ?: (16f * density).roundToInt()
            val desired = grid?.preferredSlotPx ?: layer?.let {
                val current = maxOf(it.width, it.measuredWidth)
                nativeNotificationDemand[notifArea]?.desired(current, minimum) ?: current.coerceAtLeast(minimum)
            } ?: 0
            if (layer != null && desired > 0) {
                // Position the actual drawing layer for a grid: its frame may also contain
                // a wider native notification strip with its own gravity and margins.
                val target = if (grid == null && notifArea.id == notifAreaId) notifArea else layer
                add(
                    CollectedPiece(
                        view = target,
                        item = StatusBarItem.NOTIFICATIONS,
                        width = desired,
                        isNotif = true,
                        minWidth = minimum
                    )
                )
            }
        }

        if (statusIcon != null) {
            val ignored = readIgnoredSlots(statusIcon)
            val skipNativeNetwork = splitParts != null
            for (i in 0 until statusIcon.childCount) {
                val child = statusIcon.getChildAt(i) ?: continue
                if (!isStatusIconLogicallyVisible(child, ignored)) continue
                val slot = slotOf(child)
                val block = StatusBarOrderPlanner.classifyRightSlot(slot, child.javaClass.simpleName)
                if (skipNativeNetwork && (block == StatusBarItem.MOBILE_SIGNAL || block == StatusBarItem.WIFI)) {
                    continue
                }
                if (block == StatusBarItem.MOBILE_SIGNAL && config.needsMobileSplit && child is ViewGroup &&
                    child.javaClass.simpleName == "ModernStatusBarMobileView"
                ) {
                    collectSplitMobilePieces(contents, child, map)
                } else {
                    val cw = child.width.coerceAtLeast(child.measuredWidth)
                    if (cw > 0) {
                        val iconSlot = if (block == StatusBarItem.STATUS_ICONS) {
                            slot?.takeIf { it.isNotBlank() } ?: child.javaClass.name
                        } else null
                        add(CollectedPiece(child, block, cw, isNativeIcon = true, iconSlot = iconSlot))
                    }
                }
            }
        }

        val hideBattery = batteryContainer != null && readBoolean(mIsHideBatteryField, batteryContainer)
        if (splitParts != null) {
            splitParts.signalView?.let { sv ->
                val w = sv.width.coerceAtLeast(sv.measuredWidth)
                if (sv.visibility == View.VISIBLE && w > 0) {
                    add(CollectedPiece(sv, StatusBarItem.MOBILE_SIGNAL, w, isIos26Part = true))
                }
            }
            splitParts.networkView?.let { nv ->
                val w = nv.width.coerceAtLeast(nv.measuredWidth)
                if (nv.visibility == View.VISIBLE && w > 0) {
                    val targetItem = if (splitParts.isWifi) StatusBarItem.WIFI else StatusBarItem.NETWORK_TYPE
                    add(CollectedPiece(nv, targetItem, w, isIos26Part = true))
                }
            }
            val bv = splitParts.batteryView
            if (!hideBattery && bv.visibility == View.VISIBLE) {
                val w = bv.width.coerceAtLeast(splitParts.batteryWidthPx)
                if (w > 0) add(CollectedPiece(bv, StatusBarItem.BATTERY, w, isIos26Part = true))
            }
        } else if (battery != null && !hideBattery && battery.visibility == View.VISIBLE &&
            !isExternallyMasked(battery)
        ) {
            val bw = battery.width.coerceAtLeast(battery.measuredWidth)
            if (bw > 0) add(CollectedPiece(battery, StatusBarItem.BATTERY, bw))
        }

        return map
    }

    private fun collectSplitMobilePieces(
        contents: ViewGroup,
        mobileView: ViewGroup,
        map: MutableMap<StatusBarItem, MutableList<CollectedPiece>>
    ) {
        val group = if (mobileGroupId != 0) {
            mobileView.findViewById<View>(mobileGroupId) as? ViewGroup
        } else {
            null
        }
        if (group == null) {
            val w = mobileView.width.coerceAtLeast(mobileView.measuredWidth)
            if (w > 0) {
                map.getOrPut(StatusBarItem.MOBILE_SIGNAL) { ArrayList(2) }
                    .add(CollectedPiece(mobileView, StatusBarItem.MOBILE_SIGNAL, w, isNativeIcon = true))
            }
            return
        }

        // Keep the wrapper itself at native offset 0 so child positions don't accumulate stale shifts,
        // while preserving its pre-split visual X so split sub-views glide out from their real slot.
        val prevMobileVisualOffset = (flipAnimator.visualLeftOf(mobileView)?.let { vis ->
            val parentLeft = (mobileView.parent as? View)?.let { offsetXToContents(it, contents) } ?: 0
            vis - parentLeft
        } ?: lastPlacedLeft[mobileView]?.let { placed ->
            val parentLeft = (mobileView.parent as? View)?.let { offsetXToContents(it, contents) } ?: 0
            (placed - parentLeft).toFloat()
        } ?: (mobileView.left + mobileView.translationX))
        val prevGroupLeft = group.left
        flipAnimator.cancel(mobileView, resetToZero = false)
        lastPlacedLeft.remove(mobileView)
        if (mobileView.left != 0) mobileView.offsetLeftAndRight(-mobileView.left)
        if (mobileView.translationX != 0f) resetFolmeTranslationX(mobileView, -mobileView.translationX)
        if (prevGroupLeft != 0) group.offsetLeftAndRight(-prevGroupLeft)
        disableClipping(mobileView)
        disableClipping(group)
        splitMobileParents[group] = true

        fun seedVisualLeft(child: View) {
            if (!lastPlacedLeft.containsKey(child) && !flipAnimator.isAnimating(child)) {
                val base = offsetXToContents(child, contents) ?: return
                lastPlacedLeft[child] = (base + prevMobileVisualOffset + prevGroupLeft).roundToInt()
            }
        }

        val typeSingle = if (mobileTypeSingleId != 0) group.findViewById<View>(mobileTypeSingleId) else null
        val hasVisibleTypeSingle = typeSingle != null && typeSingle.visibility == View.VISIBLE &&
            !isExternallyMasked(typeSingle) && typeSingle.width.coerceAtLeast(typeSingle.measuredWidth) > 0

        val sigList = map.getOrPut(StatusBarItem.MOBILE_SIGNAL) { ArrayList(3) }
        val typeList = map.getOrPut(StatusBarItem.NETWORK_TYPE) { ArrayList(2) }

        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i) ?: continue
            if (child.visibility != View.VISIBLE || isExternallyMasked(child)) continue
            val cw = child.width.coerceAtLeast(child.measuredWidth)
            if (cw <= 0) continue
            when {
                child === typeSingle -> {
                    seedVisualLeft(child)
                    typeList.add(CollectedPiece(child, StatusBarItem.NETWORK_TYPE, cw, tightSubPiece = true))
                }
                mobileSignalContainerId != 0 && child.id == mobileSignalContainerId && child is ViewGroup -> {
                    val prevTypeSize = typeList.size
                    val prevSigSize = sigList.size
                    if (!hasVisibleTypeSingle && splitSignalContainerBadges(child, typeList, sigList)) {
                        for (k in prevTypeSize until typeList.size) seedVisualLeft(typeList[k].view)
                        for (k in prevSigSize until sigList.size) seedVisualLeft(sigList[k].view)
                        disableClipping(child)
                        splitMobileParents[child] = true
                    } else {
                        seedVisualLeft(child)
                        sigList.add(CollectedPiece(child, StatusBarItem.MOBILE_SIGNAL, cw, tightSubPiece = true))
                    }
                }
                else -> {
                    seedVisualLeft(child)
                    sigList.add(CollectedPiece(child, StatusBarItem.MOBILE_SIGNAL, cw, tightSubPiece = true))
                }
            }
        }
    }

    /**
     * When `mobile_type_single` is GONE, splits visible `mobile_type` / `mobile_special_5G` out of
     * `mobile_signal_container` (`ConstraintLayout`) so they move under `NETWORK_TYPE`.
     */
    private fun splitSignalContainerBadges(
        signalContainer: ViewGroup,
        typeList: MutableList<CollectedPiece>,
        sigList: MutableList<CollectedPiece>
    ): Boolean {
        val visibleChildren = ArrayList<View>(signalContainer.childCount)
        var hasInnerType = false
        for (i in 0 until signalContainer.childCount) {
            val c = signalContainer.getChildAt(i) ?: continue
            if (c.visibility != View.VISIBLE || isExternallyMasked(c)) continue
            if (c.width.coerceAtLeast(c.measuredWidth) <= 0) continue
            visibleChildren.add(c)
            if ((mobileTypeId != 0 && c.id == mobileTypeId) ||
                (mobileSpecial5gId != 0 && c.id == mobileSpecial5gId)
            ) {
                hasInnerType = true
            }
        }
        if (!hasInnerType) return false
        visibleChildren.sortBy { it.left }
        for (c in visibleChildren) {
            val w = c.width.coerceAtLeast(c.measuredWidth)
            val isType = (mobileTypeId != 0 && c.id == mobileTypeId) ||
                (mobileSpecial5gId != 0 && c.id == mobileSpecial5gId)
            if (isType) {
                typeList.add(CollectedPiece(c, StatusBarItem.NETWORK_TYPE, w, tightSubPiece = true))
            } else {
                sigList.add(CollectedPiece(c, StatusBarItem.MOBILE_SIGNAL, w, tightSubPiece = true))
            }
        }
        return true
    }

    private fun flattenOrder(
        order: List<StatusBarItem>,
        byItem: Map<StatusBarItem, List<CollectedPiece>>
    ): List<CollectedPiece> {
        val out = ArrayList<CollectedPiece>(8)
        for (item in order) {
            byItem[item]?.let { out.addAll(it) }
        }
        return out
    }

    private fun computeInterGap(
        prev: CollectedPiece,
        curr: CollectedPiece,
        groupGapPx: Int,
        iconSpacing: Int,
        splitGap: Int,
        density: Float
    ): Int {
        if (prev.isNativeIcon && curr.isNativeIcon) {
            return if (iconSpacing >= 0) iconSpacing else if (prev.item == curr.item) 0 else (2f * density).roundToInt()
        }
        if (prev.item == curr.item) {
            if (prev.tightSubPiece && curr.tightSubPiece) return (1f * density).roundToInt()
            return (2f * density).roundToInt()
        }
        // The notification grid includes its own padding. Match LinearLayout rather than
        // adding a second group gap between siblings in the native start container.
        if (prev.view.parent is LinearLayout && prev.view.parent === curr.view.parent &&
            prev.item.defaultSide == BarSide.LEFT && curr.item.defaultSide == BarSide.LEFT
        ) {
            val end = (prev.view.layoutParams as? ViewGroup.MarginLayoutParams)?.marginEnd ?: 0
            val start = (curr.view.layoutParams as? ViewGroup.MarginLayoutParams)?.marginStart ?: 0
            return (end + start).coerceAtLeast(0)
        }
        if ((prev.item == StatusBarItem.CLOCK && curr.isLyric) || (prev.isLyric && curr.item == StatusBarItem.CLOCK)) {
            return (5f * density).roundToInt()
        }
        if (prev.isIos26Part && curr.isIos26Part) return splitGap
        if (!prev.isIos26Part && !curr.isIos26Part) {
            if (prev.isNativeIcon && curr.item == StatusBarItem.BATTERY) return batterySlotGap(prev, curr, groupGapPx)
            if (curr.isNativeIcon && prev.item == StatusBarItem.BATTERY) return batterySlotGap(curr, prev, groupGapPx)
        }
        if (prev.isNotif || curr.isNotif || prev.isLyric || curr.isLyric) return (4f * density).roundToInt()
        return groupGapPx
    }

    private fun toPlannerInputs(
        pieces: List<CollectedPiece>,
        allViews: MutableList<View>?,
        groupGapPx: Int,
        iconSpacing: Int,
        splitGap: Int,
        density: Float,
        isRtl: Boolean
    ): MutableList<LayoutPieceInput> {
        val out = ArrayList<LayoutPieceInput>(pieces.size)
        for (i in pieces.indices) {
            val p = pieces[i]
            val id = allViews?.size ?: i
            allViews?.add(p.view)
            val gap = if (i == 0) 0 else computeInterGap(pieces[i - 1], p, groupGapPx, iconSpacing, splitGap, density)
            out.add(
                LayoutPieceInput(
                    id = id,
                    item = p.item,
                    width = p.width,
                    gapStart = if (isRtl) 0 else gap,
                    gapEnd = if (isRtl) gap else 0,
                    flexible = p.isLyric || p.isNotif,
                    minWidth = p.minWidth,
                    isPlaceholder = p.isPlaceholder,
                    iconSlot = p.iconSlot,
                    gridWidths = (p.view as? NotificationGridSlot)?.slotWidthsPx.orEmpty(),
                    fixedGap = i > 0 && pieces[i - 1].isIos26Part && p.isIos26Part
                )
            )
        }
        return out
    }

    private fun updateNotificationBudget(
        bounds: ZoneBounds,
        isRtl: Boolean,
        left: List<LayoutPieceInput>,
        right: List<LayoutPieceInput>,
        allViews: List<View>,
        outputs: List<LayoutPieceOutput>,
        notifArea: ViewGroup?
    ) {
        val notifSide = config.sideOf(StatusBarItem.NOTIFICATIONS)
        val notifPieces = if (notifSide == BarSide.LEFT) left else right
        val notif = notifPieces.firstOrNull { it.item == StatusBarItem.NOTIFICATIONS }
        trackNotifTarget(notif?.let { allViews[it.id] })
        val notifBudget = StatusBarOrderPlanner.slotBudget(
            bounds, notifSide, isRtl, notifPieces, outputs, StatusBarItem.NOTIFICATIONS
        )
        emitNotifBudget(notifBudget, notifArea)
    }

    private fun emitLyricBudget(restingBudget: Int?, islandBudget: Int?) {
        if (lastReportedLyricRestingBudget == restingBudget &&
            lastReportedLyricIslandBudget == islandBudget
        ) return
        lastReportedLyricRestingBudget = restingBudget
        lastReportedLyricIslandBudget = islandBudget
        onLyricMaxWidthChanged(restingBudget, islandBudget)
    }

    private fun emitNotifBudget(budget: Int?, notifArea: ViewGroup? = null) {
        val prevBudget = lastReportedNotifBudget
        val previousArea = notifBudgetArea?.get()
        val hostChanged = previousArea !== notifArea
        if (!hostChanged && prevBudget == budget) return
        if (hostChanged) {
            notifBudgetArea = notifArea?.let { WeakReference(it) }
            if (previousArea != null) releaseNotificationSlot(previousArea)
        }
        lastReportedNotifBudget = budget
        lastNotifBudgetPx = budget ?: -1
        onNotifMaxWidthChanged(budget)
        val area = notifArea ?: return
        if (area.visibility != View.VISIBLE || !area.isAttachedToWindow || hasVisibleNotifGrid(area)) return
        for (i in 0 until area.childCount) {
            val child = area.getChildAt(i)
            if (child is ViewGroup && child.tag != NOTIF_GRID_VIEW_TAG &&
                child.visibility == View.VISIBLE && child.childCount > 0 &&
                shouldRequestNativeNotifRelayout(prevBudget, budget, child.measuredWidth, child.width, hostChanged)
            ) {
                val areaRef = WeakReference(area)
                val childRef = WeakReference(child)
                // Post outside the active layout pass so requestLayout() is honored without oscillation.
                area.post {
                    val a = areaRef.get() ?: return@post
                    val c = childRef.get() ?: return@post
                    if (a === notifBudgetArea?.get() && a.isAttachedToWindow && c.parent === a && !hasVisibleNotifGrid(a)) {
                        c.requestLayout()
                        a.requestLayout()
                    }
                }
            }
        }
    }

    private fun orderClip(bar: ViewGroup, view: View): OrderClip {
        val existing = orderClips[view]
        if (existing != null && existing.owner.get() === bar) return existing
        if (existing != null) releaseOrderClip(view)
        return OrderClip(bar, view).also {
            orderClips[view] = it
            view.addOnAttachStateChangeListener(clipAttachment)
        }
    }

    private fun releaseOrderClip(view: View) {
        val clip = orderClips.remove(view) ?: return
        view.removeOnAttachStateChangeListener(clipAttachment)
        clip.mask.restore()
        if (clip.suppressedBattery) onBatteryVisibilityChanged(view, true)
    }

    private fun releaseBarClips(bar: ViewGroup) {
        val previous = barAdjustedViews.remove(bar) ?: return
        for (ref in previous) {
            val view = ref.get() ?: continue
            if (orderClips[view]?.owner?.get() === bar) releaseOrderClip(view)
        }
    }

    // Clamp flexible views (lyric / notifications) to their allocated slot until re-measure
    // finishes so dragging or rapid island changes never paint across a trailing sibling.
    private fun applyWidthClip(bar: ViewGroup, view: View, allocWidthPx: Int, isRtl: Boolean): Boolean {
        val vw = view.width
        val vh = view.height
        if (allocWidthPx <= 0 || vw <= allocWidthPx || vh <= 0) {
            releaseOrderClip(view)
            return false
        }
        val clip = orderClip(bar, view)
        clip.hidden = false
        clip.mask.limitWidth(vw, vh, allocWidthPx, isRtl)
        return true
    }

    private fun applyLayoutOutputs(
        barKey: ViewGroup,
        contents: ViewGroup,
        allViews: List<View>,
        outputs: List<LayoutPieceOutput>,
        isRtl: Boolean,
        batteryView: View?,
        leftInputCount: Int = 0,
        lyricView: View? = null
    ) {
        val animateOrder = shouldAnimateOrder() && contents.isShown && !islandShowing &&
            SystemClock.uptimeMillis() >= islandMotionUntil
        val dualZone = barKey !== contents
        scratchAdjusted.clear()
        var nextRefs: ArrayList<WeakReference<View>>? = null
        try {
            for (out in outputs) {
                val view = allViews.getOrNull(out.id) ?: continue
                val adjusted: Boolean
                if (out.visible) {
                    val wasHidden = orderClips[view]?.hidden == true
                    adjusted = if (dualZone) {
                        if (view === lyricView && !islandShowing) {
                            // At rest leave the free edge available for the lyric animation.
                            // When an island is present both edges must respect the slot.
                            val inLeft = out.id < leftInputCount
                            var nextRightSiblingLeft = Int.MAX_VALUE
                            for (other in outputs) {
                                if (other.visible && other.id != out.id && (other.id < leftInputCount) == inLeft &&
                                    other.targetLeftPx > out.targetLeftPx && other.targetLeftPx < nextRightSiblingLeft
                                ) {
                                    nextRightSiblingLeft = other.targetLeftPx
                                }
                            }
                            if (nextRightSiblingLeft < Int.MAX_VALUE) {
                                applyWidthClip(barKey, view, (nextRightSiblingLeft - out.targetLeftPx).coerceAtLeast(1), isRtl = false)
                            } else {
                                releaseOrderClip(view)
                                false
                            }
                        } else {
                            applyWidthClip(barKey, view, out.allocatedWidthPx, isRtl)
                        }
                    } else {
                        releaseOrderClip(view)
                        false
                    }
                    placeViewInContents(
                        view, contents, out.targetLeftPx,
                        animate = animateOrder && !wasHidden && view.visibility == View.VISIBLE,
                        dualZone = dualZone
                    )
                } else {
                    flipAnimator.cancel(view, resetToZero = true)
                    lastPlacedLeft.remove(view)
                    adjusted = view.visibility == View.VISIBLE
                    if (adjusted) {
                        val clip = orderClip(barKey, view)
                        clip.hidden = true
                        clip.mask.apply()
                    } else releaseOrderClip(view)
                }
                if (adjusted) {
                    if (view === batteryView) {
                        val clip = orderClips[view] ?: continue
                        val suppressed = clip.mask.ownsEmpty
                        if (suppressed || clip.suppressedBattery) {
                            clip.suppressedBattery = suppressed
                            onBatteryVisibilityChanged(view, !suppressed)
                        }
                    }
                    scratchAdjusted[view] = true
                    (nextRefs ?: ArrayList<WeakReference<View>>(4).also { nextRefs = it }).add(WeakReference(view))
                }
            }
            // A change of style, SIMs, notification host or island state may remove
            // a piece from the next plan entirely. Do not leave a mask or clip behind.
            barAdjustedViews[barKey]?.let { previous ->
                for (ref in previous) {
                    val old = ref.get() ?: continue
                    if (!scratchAdjusted.containsKey(old) && orderClips[old]?.owner?.get() === barKey) {
                        releaseOrderClip(old)
                    }
                }
            }
            val refs = nextRefs
            if (refs == null) barAdjustedViews.remove(barKey) else barAdjustedViews[barKey] = refs
        } finally {
            scratchAdjusted.clear()
        }
    }

    /**
     * Visual X in [contents] coordinates including native ancestor motion (e.g. HyperOS
     * IslandStretchAnimation), while excluding our own reorder FLIP or Folme icon offsets.
     */
    private fun visualXInContents(view: View, contents: ViewGroup): Float? {
        var node = view
        var x = 0f
        while (node !== contents) {
            val parent = node.parent as? View ?: return null
            x += node.left - parent.scrollX
            val tx = node.translationX
            if (tx != 0f && (node !== view || (!isStatusIconChild(view) && !flipAnimator.isAnimating(view)))) {
                x += tx
            }
            node = parent
        }
        return x
    }

    // The planner already avoided the island. Include the real parent motion in the
    // correction, even for a view moved across the cutout or a closing spring.
    private fun plannedX(view: View, contents: ViewGroup): Int? {
        val x = visualXInContents(view, contents) ?: return null
        // Slots start at the visible left edge. An RTL clip keeps the rightmost
        // pixels until remeasurement; its raw View.left is outside that slot.
        return x.roundToInt() + (orderClips[view]?.mask?.insetLeft ?: 0)
    }

    private fun correctPosition(view: View, contents: ViewGroup, expectedLeft: Int): Boolean {
        // Folme can write another icon offset after the layout callback.
        if (view.translationX != 0f && isStatusIconChild(view) && !flipAnimator.isAnimating(view)) {
            resetFolmeTranslationX(view, -view.translationX)
        }
        val current = plannedX(view, contents) ?: return false
        if (current != expectedLeft) {
            view.offsetLeftAndRight(expectedLeft - current)
            shiftedViews[view] = true
        }
        return true
    }

    private fun placeViewInContents(
        view: View,
        contents: ViewGroup,
        targetLeftPx: Int,
        animate: Boolean,
        dualZone: Boolean
    ) {
        val currentLeft = (if (dualZone) plannedX(view, contents) else offsetXToContents(view, contents)) ?: return
        val delta = targetLeftPx - currentLeft
        val isIconChild = isStatusIconChild(view)
        val animTarget = flipAnimator.targetLeftOf(view)
        val nativeTx = dualZone && !isIconChild && animTarget == null && view.translationX != 0f
        val prevPlaced = lastPlacedLeft[view]
        val startTx = StatusBarOrderPlanner.computeFlipStartOffset(
            currentLayoutLeftPx = currentLeft,
            currentTranslationX = if (!nativeTx) view.translationX else 0f,
            lastPlacedLeftPx = prevPlaced,
            animatingTargetLeftPx = animTarget,
            newTargetLeftPx = targetLeftPx
        )
        if (delta != 0) {
            view.offsetLeftAndRight(delta)
            shiftedViews[view] = true
        }
        lastPlacedLeft[view] = targetLeftPx

        if (startTx == null) {
            // Already animating toward the exact same targetLeftPx; keep current flight uninterrupted.
            return
        }
        if (!nativeTx && (animate || animTarget != null) && abs(startTx) > ORDER_FLIP_MIN_DELTA_PX) {
            if (isIconChild && animTarget == null && view.translationX != 0f) {
                resetFolmeTranslationX(view, -view.translationX)
            }
            flipAnimator.start(view, targetLeftPx, startTx)
        } else if (animTarget != null) {
            flipAnimator.cancel(view, resetToZero = true)
        } else if (isIconChild && view.translationX != 0f) {
            resetFolmeTranslationX(view, -view.translationX)
        }
    }

    private fun resolveCutoutRangeInContents(contents: ViewGroup): Pair<Int, Int>? {
        if (cutoutSpaceId != 0) {
            val cutout = contents.findViewById<View>(cutoutSpaceId)
            if (cutout != null && cutout.visibility == View.VISIBLE && cutout.width > 0) {
                val left = offsetXToContents(cutout, contents)
                if (left != null) return left to (left + cutout.width)
            }
        }
        val rects = runCatching { contents.rootWindowInsets?.displayCutout?.boundingRects }.getOrNull()
        if (rects.isNullOrEmpty()) return null
        contents.getLocationOnScreen(tmpLoc)
        val baseLeft = tmpLoc[0] - sumAncestorTranslationX(contents).roundToInt()
        val baseTop = tmpLoc[1]
        for (r in rects) {
            if (r.width() > 0 && r.bottom > baseTop && r.top <= baseTop + contents.height) {
                return (r.left - baseLeft) to (r.right - baseLeft)
            }
        }
        return null
    }

    private fun islandInContentsX(contents: ViewGroup): Pair<Int, Int>? {
        if (!islandShowing || islandRect.isEmpty || islandRect.width() <= 0) return null
        contents.getLocationOnScreen(tmpLoc)
        val baseLeft = tmpLoc[0] - sumAncestorTranslationX(contents).roundToInt()
        val baseTop = tmpLoc[1]
        if (islandRect.bottom <= baseTop || islandRect.top >= baseTop + contents.height) return null
        return (islandRect.left - baseLeft) to (islandRect.right - baseLeft)
    }

    private fun resolveLeadingReservePx(
        contents: ViewGroup,
        isKeyguard: Boolean,
        isRtl: Boolean,
        gapPx: Int
    ): Int {
        var maxReserve = 0
        fun consider(id: Int) {
            if (id == 0) return
            val v = contents.findViewById<View>(id) ?: return
            if (v.visibility != View.VISIBLE || isExternallyMasked(v)) return
            val w = v.width.coerceAtLeast(v.measuredWidth)
            if (w <= 0) return
            val left = offsetXToContents(v, contents) ?: return
            val extent = if (!isRtl) {
                (left + w - contents.paddingLeft).coerceAtLeast(0)
            } else {
                (contents.width - contents.paddingRight - left).coerceAtLeast(0)
            }
            if (extent + gapPx > maxReserve) maxReserve = extent + gapPx
        }
        if (isKeyguard) {
            consider(keyguardCarrierId)
            consider(keyguardAlarmId)
        } else {
            consider(operatorNameId)
        }
        return maxReserve
    }

    private fun resolvePrivacyReservePx(batteryContainer: ViewGroup, gapPx: Int): Int {
        val privacyName = readObject(mPrivacyStateField, batteryContainer)?.toString()
        if (!StatusBarOrderPlanner.isPrivacyShowing(privacyName)) return 0
        val privacyView = readObject(mHomePrivacyContainerField, batteryContainer) as? View
        val w = privacyView?.takeIf { it.visibility == View.VISIBLE }?.width ?: 0
        return if (w > 0) w + gapPx else 0
    }

    private fun resolveClockView(contents: ViewGroup, isKeyguard: Boolean): View? {
        if (isKeyguard && keyguardClockId != 0) {
            contents.findViewById<View>(keyguardClockId)?.let { return it }
        }
        return if (clockId != 0) contents.findViewById(clockId) else null
    }

    private fun findLyricView(leftContainer: ViewGroup): View? {
        for (i in 0 until leftContainer.childCount) {
            val c = leftContainer.getChildAt(i)
            if (c.tag == LYRIC_VIEW_TAG) return c
        }
        return null
    }

    private fun visibleNotificationLayer(area: ViewGroup): View? {
        if (area.visibility != View.VISIBLE || isExternallyMasked(area)) return null
        var native: View? = null
        for (i in 0 until area.childCount) {
            val child = area.getChildAt(i)
            if (child.visibility != View.VISIBLE || isExternallyMasked(child)) continue
            if (child.tag == NOTIF_GRID_VIEW_TAG) return child
            if (child is ViewGroup && child.childCount > 0) native = child
        }
        return native
    }

    private fun trackNotifTarget(next: View?) {
        val old = notifTarget?.get()
        if (old === next) return
        notifTarget = next?.let { WeakReference(it) }
        if (old == null) return
        flipAnimator.cancel(old, resetToZero = true)
        lastPlacedLeft.remove(old)
        releaseOrderClip(old)
        if (shiftedViews.remove(old) != null && old.isAttachedToWindow) old.requestLayout()
    }

    private fun releaseNotificationSlot(area: ViewGroup) {
        val saved = savedNotifLp.remove(area) ?: return
        val lp = area.layoutParams as? LinearLayout.LayoutParams ?: return
        lp.width = saved.width
        lp.weight = saved.weight
        area.layoutParams = lp
    }

    private fun ensureNotifWrapped(area: ViewGroup) {
        val lp = area.layoutParams as? LinearLayout.LayoutParams ?: return
        if (!savedNotifLp.containsKey(area)) {
            savedNotifLp[area] = SavedNotifLp(lp.width, lp.weight)
        }
        if (lp.width != ViewGroup.LayoutParams.WRAP_CONTENT || lp.weight != 0f) {
            lp.width = ViewGroup.LayoutParams.WRAP_CONTENT
            lp.weight = 0f
            area.layoutParams = lp
        }
    }

    private fun findDualZoneContents(bar: ViewGroup): ViewGroup? {
        ensureIds(bar)
        val isKeyguard = keyguardBarCls?.isInstance(bar) == true
        val primaryId = if (isKeyguard) keyguardContentsId else statusBarContentsId
        if (primaryId != 0) {
            (bar.findViewById<View>(primaryId) as? ViewGroup)?.let { return it }
        }
        val fallbackId = if (isKeyguard) statusBarContentsId else keyguardContentsId
        if (fallbackId != 0) {
            (bar.findViewById<View>(fallbackId) as? ViewGroup)?.let { return it }
        }
        return null
    }

    private fun findBatteryContainerIn(root: ViewGroup): ViewGroup? {
        val bCls = batteryContainerCls ?: return null
        if (systemIconsId != 0) {
            val v = root.findViewById<View>(systemIconsId)
            if (v is ViewGroup && bCls.isInstance(v)) return v
        }
        if (systemIconsContainerId != 0) {
            val v = root.findViewById<View>(systemIconsContainerId)
            if (v is ViewGroup && bCls.isInstance(v)) return v
        }
        return findFirstInstance(root, bCls)
    }

    private fun findFirstInstance(group: ViewGroup, cls: Class<*>): ViewGroup? {
        if (cls.isInstance(group)) return group
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i) as? ViewGroup ?: continue
            findFirstInstance(child, cls)?.let { return it }
        }
        return null
    }

    private fun isDualZoneBar(view: View): Boolean =
        phoneBarCls?.isInstance(view) == true || keyguardBarCls?.isInstance(view) == true

    private fun findAncestorDualZoneBar(view: View): ViewGroup? {
        var cur = view.parent
        while (cur is ViewGroup) {
            if (isDualZoneBar(cur)) return cur
            cur = cur.parent
        }
        return null
    }

    private fun findAncestorBatteryContainer(view: View): ViewGroup? {
        val bCls = batteryContainerCls ?: return null
        var cur = view.parent
        while (cur is ViewGroup) {
            if (bCls.isInstance(cur)) return cur
            cur = cur.parent
        }
        return null
    }

    private fun isStatusIconChild(view: View): Boolean {
        val p = view.parent as? ViewGroup ?: return false
        return seenIconContainers.containsKey(p) || iconContainerCls?.isInstance(p) == true
    }

    private fun shouldAnimateOrder(): Boolean = SystemClock.uptimeMillis() <= animateUntilUptimeMs

    private fun schedulePreDrawFlip(
        host: ViewGroup,
        snapshots: List<Pair<WeakReference<View>, Float>>
    ) {
        if (snapshots.isEmpty() || !host.isAttachedToWindow) return
        val pending = OneShotPreDrawFlip(
            host = host,
            snapshots = snapshots,
            offsetXToContents = ::offsetXToContents,
            onStartFlip = { view, newLeft, startTx -> flipAnimator.start(view, newLeft, startTx) },
            onRemoved = { pendingPreDrawFlips.remove(it) }
        )
        pendingPreDrawFlips.add(pending)
    }

    private fun cancelPendingPreDrawFlips() {
        for (i in pendingPreDrawFlips.indices) {
            pendingPreDrawFlips[i].dispose()
        }
        pendingPreDrawFlips.clear()
    }

    private fun offsetXToContents(view: View, contents: ViewGroup): Int? {
        var cur: View? = view
        var sum = 0
        while (cur != null && cur !== contents) {
            sum += cur.left
            cur = cur.parent as? View
        }
        return if (cur === contents) sum else null
    }

    private fun sumAncestorTranslationX(view: View): Float {
        var sum = 0f
        var cur: View? = view
        while (cur != null) {
            sum += cur.translationX
            cur = cur.parent as? View
        }
        return sum
    }

    private fun isExternallyMasked(view: View): Boolean {
        if (!view.getClipBounds(tmpClipRect)) return false
        return tmpClipRect.isEmpty && orderClips[view]?.mask?.ownsEmpty != true
    }

    private fun readIgnoredSlots(statusIcon: ViewGroup): List<*>? =
        readObject(ignoredSlotsField, statusIcon) as? List<*>

    private fun isStatusIconLogicallyVisible(child: View, ignored: List<*>?): Boolean {
        if (child.visibility != View.VISIBLE) return false
        if (child.tag == IOS26_PART_VIEW_TAG) return false
        if (isExternallyMasked(child)) return false
        val slot = slotOf(child)
        if (slot != null && ignored != null && ignored.contains(slot)) return false
        val type = child.javaClass
        val visMethod = iconVisibleMethods.getOrPut(type) { HookBridge.findMethodOrNull(type, "isIconVisible") }
        if (visMethod != null) {
            val visible = runCatching { visMethod.invoke(child) as? Boolean }.getOrNull()
            if (visible == false) return false
        }
        val blkMethod = iconBlockedMethods.getOrPut(type) { HookBridge.findMethodOrNull(type, "isIconBlocked") }
        if (blkMethod != null) {
            val blocked = runCatching { blkMethod.invoke(child) as? Boolean }.getOrNull()
            if (blocked == true) return false
        }
        return true
    }

    private fun ensureIconVisibleStateZero(child: View) {
        val type = child.javaClass
        val getter = getVisibleStateMethods.getOrPut(type) { HookBridge.findMethodOrNull(type, "getVisibleState") }
            ?: return
        val cur = runCatching { getter.invoke(child) as? Int }.getOrNull() ?: return
        if (cur == 0) return
        val setter = setVisibleStateMethods.getOrPut(type) {
            HookBridge.findMethodOrNull(type, "setVisibleState", Integer.TYPE, java.lang.Boolean.TYPE)
        }
        if (setter != null) {
            runCatching { setter.invoke(child, 0, false) }
        }
        if (child.alpha < 0.01f) child.alpha = 1f
    }

    private fun resetFolmeTranslationX(view: View, delta: Float) {
        val method = resetToTranslationXMethod
        if (method != null) {
            runCatching { method.invoke(null, delta, view) }
        }
        if (view.translationX != 0f) view.translationX = 0f
    }

    private fun disableClippingChain(start: ViewGroup, stopInclusive: ViewGroup) {
        var cur: ViewGroup? = start
        while (cur != null) {
            disableClipping(cur)
            if (cur === stopInclusive) break
            cur = cur.parent as? ViewGroup
        }
    }

    // -------------------------------------------------------------------------
    // Clock offset helpers (unified Y + standalone non-unified X/Y)
    // -------------------------------------------------------------------------

    private fun clockOffsetXPx(density: Float): Int =
        if (config.enabled && config.clockOffsetXDp != 0f) (config.clockOffsetXDp * density).roundToInt() else 0

    private fun clockOffsetYPx(density: Float): Int =
        if (config.enabled && config.clockOffsetYDp != 0f) (config.clockOffsetYDp * density).roundToInt() else 0

    private fun activeClockSizeScale(): Int =
        if (config.enabled) config.clockSizeScale else StatusBarOrderConfig.CLOCK_SIZE_SCALE_DEFAULT

    private fun applyClockTextSize(clock: View?, scale: Int, fromLayoutChange: Boolean = false): Boolean {
        val tv = clock as? TextView ?: return false
        if (!tv.isAttachedToWindow) return false
        if (scale == StatusBarOrderConfig.CLOCK_SIZE_SCALE_DEFAULT) {
            val prev = trackedClockSizes.remove(tv) ?: return false
            if (abs(tv.textSize - prev.appliedPx) <= CLOCK_TEXT_SIZE_EPS_PX &&
                abs(tv.textSize - prev.nativePx) > CLOCK_TEXT_SIZE_EPS_PX
            ) {
                if (fromLayoutChange) {
                    val tvRef = WeakReference(tv)
                    val restorePx = prev.nativePx
                    tv.post {
                        val target = tvRef.get() ?: return@post
                        if (target.isAttachedToWindow && activeClockSizeScale() == StatusBarOrderConfig.CLOCK_SIZE_SCALE_DEFAULT) {
                            target.setTextSize(TypedValue.COMPLEX_UNIT_PX, restorePx)
                            onLeftLayoutChanged()
                        }
                    }
                } else {
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, prev.nativePx)
                }
                return true
            }
            return false
        }
        val currentPx = tv.textSize
        if (currentPx <= 0f) return false
        val existing = trackedClockSizes[tv]
        val entry = if (existing == null) {
            TrackedClockTextSize(nativePx = currentPx, appliedPx = currentPx).also {
                trackedClockSizes[tv] = it
            }
        } else {
            // If SystemUI updated textSize (density/font-scale/theme), capture it as fresh native size.
            if (abs(currentPx - existing.appliedPx) > CLOCK_TEXT_SIZE_EPS_PX) {
                existing.nativePx = currentPx
            }
            existing
        }
        val targetPx = (entry.nativePx * (scale / 100f)).coerceAtLeast(1f)
        if (abs(currentPx - targetPx) <= CLOCK_TEXT_SIZE_EPS_PX) {
            entry.appliedPx = currentPx
            return false
        }
        if (fromLayoutChange) {
            val tvRef = WeakReference(tv)
            tv.post {
                val target = tvRef.get() ?: return@post
                val want = activeClockSizeScale()
                if (target.isAttachedToWindow && want != StatusBarOrderConfig.CLOCK_SIZE_SCALE_DEFAULT) {
                    if (applyClockTextSize(target, want, fromLayoutChange = false)) {
                        onLeftLayoutChanged()
                    }
                }
            }
        } else {
            tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, targetPx)
            entry.appliedPx = tv.textSize
        }
        return true
    }

    private fun restoreAllClockTextSizes(parentsToRelayout: MutableSet<ViewGroup>? = null): Boolean {
        val entries = trackedClockSizes.entries.toList()
        trackedClockSizes.clear()
        var restoredAny = false
        for ((tv, state) in entries) {
            if (abs(tv.textSize - state.appliedPx) <= CLOCK_TEXT_SIZE_EPS_PX &&
                abs(tv.textSize - state.nativePx) > CLOCK_TEXT_SIZE_EPS_PX
            ) {
                tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, state.nativePx)
                (tv.parent as? ViewGroup)?.let { parentsToRelayout?.add(it) }
                restoredAny = true
            }
        }
        return restoredAny
    }

    private fun applyUnifiedClockVerticalOffset(clock: View?, wantDy: Int): Int {
        if (clock == null || !clock.isAttachedToWindow || clock.visibility == View.GONE) {
            return NO_EXPECTED_TOP
        }
        if (wantDy == 0) {
            val prev = unifiedClockOffsetsY.remove(clock)
            if (prev != null && prev.appliedDy != 0 &&
                prev.expectedTop != NO_EXPECTED_TOP && clock.top == prev.expectedTop
            ) {
                clock.offsetTopAndBottom(-prev.appliedDy)
                clock.invalidate()
                (clock.parent as? View)?.invalidate()
            }
            return NO_EXPECTED_TOP
        }
        val state = unifiedClockOffsetsY.getOrPut(clock) { TrackedClockY() }
        val nativeTop = if (state.expectedTop != NO_EXPECTED_TOP && clock.top == state.expectedTop) {
            clock.top - state.appliedDy
        } else {
            clock.top
        }
        val deltaY = (nativeTop + wantDy) - clock.top
        if (deltaY != 0) {
            clock.offsetTopAndBottom(deltaY)
            clock.invalidate()
            (clock.parent as? View)?.invalidate()
        }
        state.appliedDy = wantDy
        state.expectedTop = clock.top
        return clock.top
    }

    private fun installClockOffsetHooks(): Boolean {
        var hookedAny = false
        for (barCls in listOfNotNull(phoneBarCls, keyguardBarCls)) {
            if (HookBridge.findMethodOrNull(barCls, "onAttachedToWindow")?.declaringClass == barCls) {
                hookedAny = HookBridge.hookAfter(barCls, "onAttachedToWindow") { target, _ ->
                    val bar = target as? ViewGroup ?: return@hookAfter
                    if (!clockOffsetInstalled || !isMainThread()) return@hookAfter
                    seenDualBars[bar] = true
                    attachClockOffsetToBar(bar)
                } || hookedAny
            }
        }
        return hookedAny
    }

    private fun applyAllStandaloneClockOffsets() {
        if (!clockOffsetInstalled || !isMainThread()) return
        for (bar in seenDualBars.keys.toList()) {
            if (bar.isAttachedToWindow) attachClockOffsetToBar(bar)
        }
    }

    private fun attachClockOffsetToBar(bar: ViewGroup) {
        if (!clockOffsetInstalled || !bar.isAttachedToWindow) return
        ensureIds(bar)
        val contents = findDualZoneContents(bar) ?: return
        val isKeyguard = keyguardBarCls?.isInstance(bar) == true
        val clock = resolveClockView(contents, isKeyguard) ?: return
        ensureStandaloneClockTracked(bar, clock)
        applyStandaloneClockOffset(bar, clock)
    }

    private fun ensureStandaloneClockTracked(bar: ViewGroup, clock: View) {
        if (standaloneClockOffsets.containsKey(clock)) return
        val weakBar = WeakReference(bar)
        val listener = View.OnLayoutChangeListener { v, left, top, _, _, _, _, _, _ ->
            if (!clockOffsetInstalled || applyingStandaloneClockOffset || !isMainThread()) return@OnLayoutChangeListener
            val state = standaloneClockOffsets[v] ?: return@OnLayoutChangeListener
            val hostBar = weakBar.get() ?: findAncestorDualZoneBar(v) ?: return@OnLayoutChangeListener
            if (!v.isAttachedToWindow || !hostBar.isAttachedToWindow) return@OnLayoutChangeListener
            // View.layout() just reset left/top back to fresh native coordinates.
            state.appliedDx = 0
            state.appliedDy = 0
            state.expectedLeft = left
            state.expectedTop = top
            applyStandaloneClockOffset(hostBar, v, fromLayoutChange = true)
        }
        clock.addOnLayoutChangeListener(listener)
        standaloneClockOffsets[clock] = StandaloneClockOffset(
            barRef = weakBar,
            listener = listener
        )
    }

    /** Keep a negative start margin from swallowing a preceding notification or the screen edge. */
    private fun linearClockDx(
        bar: ViewGroup, parent: LinearLayout, clock: View, saved: SavedClockMargin,
        requested: Int, isRtl: Boolean, density: Float
    ): Int {
        val inward = if (isRtl) -requested else requested
        if (inward >= 0 || parent.orientation != LinearLayout.HORIZONTAL) return requested
        val start = if (saved.isRelative) saved.start else if (isRtl) saved.right else saved.left
        for (i in parent.indexOfChild(clock) - 1 downTo 0) {
            val prev = parent.getChildAt(i) ?: continue
            if (prev.visibility == View.GONE) continue
            val lp = prev.layoutParams as? ViewGroup.MarginLayoutParams
            val end = when {
                lp == null -> 0
                lp.isMarginRelative -> lp.marginEnd
                isRtl -> lp.leftMargin
                else -> lp.rightMargin
            }
            val slack = (start + end - density.roundToInt()).coerceAtLeast(0)
            return requested.coerceIn(-slack, slack)
        }
        if (parent.width <= 0 || bar.width <= 0) return requested
        val parentX = offsetXToContents(parent, bar) ?: return requested
        val inset = if (isRtl) bar.width - parentX - parent.width else parentX
        val cutout = bar.rootWindowInsets?.displayCutout
        val side = if (isRtl) cutout?.safeInsetRight else cutout?.safeInsetLeft
        val safe = maxOf((16f * density).roundToInt(), side ?: 0)
        val slack = (inset + parent.paddingStart + start - safe).coerceAtLeast(0)
        return requested.coerceIn(-slack, slack)
    }

    private fun applyStandaloneClockOffset(bar: ViewGroup, clock: View, fromLayoutChange: Boolean = false) {
        val state = standaloneClockOffsets[clock] ?: return
        if (!clock.isAttachedToWindow) return
        val density = clock.resources.displayMetrics.density
        var wantDx = clockOffsetXPx(density)
        val wantDy = clockOffsetYPx(density)
        val wantSizeScale = activeClockSizeScale()
        val parent = clock.parent as? ViewGroup
        if (wantDx != 0 || wantDy != 0 || wantSizeScale != StatusBarOrderConfig.CLOCK_SIZE_SCALE_DEFAULT) {
            parent?.let { disableClockClippingChain(it, bar) }
        }
        val sizeChanged = applyClockTextSize(clock, wantSizeScale, fromLayoutChange)

        val lp = clock.layoutParams as? ViewGroup.MarginLayoutParams
        var marginChanged = false
        var deltaX = 0
        if (parent is LinearLayout && lp != null) {
            // Undo any prior fallback horizontal shift before letting LinearLayout lay out via margins.
            if (!state.usingMarginX && state.appliedDx != 0 &&
                state.expectedLeft != NO_EXPECTED_LEFT && clock.left == state.expectedLeft
            ) {
                applyingStandaloneClockOffset = true
                try {
                    clock.offsetLeftAndRight(-state.appliedDx)
                } finally {
                    applyingStandaloneClockOffset = false
                }
            }
            val saved = state.savedMargin ?: SavedClockMargin(
                left = lp.leftMargin,
                right = lp.rightMargin,
                start = lp.marginStart,
                end = lp.marginEnd,
                isRelative = lp.isMarginRelative
            ).also { state.savedMargin = it }
            val isRtl = parent.layoutDirection == View.LAYOUT_DIRECTION_RTL
            wantDx = linearClockDx(bar, parent, clock, saved, wantDx, isRtl, density)
            val targetStart = if (!isRtl) saved.start + wantDx else saved.start - wantDx
            val targetLeft = if (!isRtl) saved.left + wantDx else saved.left
            val targetRight = if (isRtl) saved.right - wantDx else saved.right
            if (saved.isRelative) {
                if (lp.marginStart != targetStart || lp.leftMargin != targetLeft || lp.rightMargin != targetRight) {
                    lp.marginStart = targetStart
                    lp.leftMargin = targetLeft
                    lp.rightMargin = targetRight
                    marginChanged = true
                }
            } else {
                if (lp.leftMargin != targetLeft || lp.rightMargin != targetRight) {
                    lp.setMargins(targetLeft, lp.topMargin, targetRight, lp.bottomMargin)
                    marginChanged = true
                }
            }
            if (marginChanged) {
                if (fromLayoutChange) {
                    val clockRef = WeakReference(clock)
                    clock.post {
                        val c = clockRef.get() ?: return@post
                        if (clockOffsetInstalled && c.isAttachedToWindow) {
                            c.requestLayout()
                            onLeftLayoutChanged()
                        }
                    }
                } else {
                    clock.layoutParams = lp
                }
            }
            state.usingMarginX = true
            state.appliedDx = wantDx
            state.expectedLeft = clock.left
        } else {
            val nativeLeft = if (state.expectedLeft != NO_EXPECTED_LEFT && clock.left == state.expectedLeft) {
                clock.left - state.appliedDx
            } else {
                clock.left
            }
            deltaX = (nativeLeft + wantDx) - clock.left
            state.usingMarginX = false
        }

        val nativeTop = if (state.expectedTop != NO_EXPECTED_TOP && clock.top == state.expectedTop) {
            clock.top - state.appliedDy
        } else {
            clock.top
        }
        val deltaY = (nativeTop + wantDy) - clock.top
        applyingStandaloneClockOffset = true
        try {
            if (!state.usingMarginX && deltaX != 0) clock.offsetLeftAndRight(deltaX)
            if (deltaY != 0) clock.offsetTopAndBottom(deltaY)
        } finally {
            applyingStandaloneClockOffset = false
        }
        state.appliedDx = wantDx
        state.appliedDy = wantDy
        state.expectedLeft = clock.left
        state.expectedTop = clock.top
        if ((marginChanged || sizeChanged) && !fromLayoutChange) {
            clock.post { onLeftLayoutChanged() }
        }
        if (deltaX != 0 || deltaY != 0) {
            clock.invalidate()
            parent?.invalidate()
        }
    }

    private fun exitStandaloneClockOffset(
        restoreHorizontal: Boolean,
        restoreVertical: Boolean,
        restoreSize: Boolean = true
    ) {
        clockOffsetHooks.clear()
        clockOffsetInstalled = false
        val entries = standaloneClockOffsets.entries.toList()
        standaloneClockOffsets.clear()
        var restoredAnyLayout = false
        applyingStandaloneClockOffset = true
        try {
            for ((clock, state) in entries) {
                clock.removeOnLayoutChangeListener(state.listener)
                var moved = false
                val saved = state.savedMargin
                if (restoreHorizontal && state.usingMarginX && saved != null) {
                    val lp = clock.layoutParams as? ViewGroup.MarginLayoutParams
                    if (lp != null) {
                        if (saved.isRelative) {
                            if (lp.marginStart != saved.start || lp.marginEnd != saved.end ||
                                lp.leftMargin != saved.left || lp.rightMargin != saved.right
                            ) {
                                lp.marginStart = saved.start
                                lp.marginEnd = saved.end
                                lp.leftMargin = saved.left
                                lp.rightMargin = saved.right
                                clock.layoutParams = lp
                                restoredAnyLayout = true
                            }
                        } else if (lp.leftMargin != saved.left || lp.rightMargin != saved.right) {
                            lp.setMargins(saved.left, lp.topMargin, saved.right, lp.bottomMargin)
                            clock.layoutParams = lp
                            restoredAnyLayout = true
                        }
                    }
                } else if (restoreHorizontal && !state.usingMarginX && state.appliedDx != 0 &&
                    state.expectedLeft != NO_EXPECTED_LEFT && clock.left == state.expectedLeft
                ) {
                    clock.offsetLeftAndRight(-state.appliedDx)
                    moved = true
                }
                if (restoreVertical && state.appliedDy != 0 &&
                    state.expectedTop != NO_EXPECTED_TOP && clock.top == state.expectedTop
                ) {
                    clock.offsetTopAndBottom(-state.appliedDy)
                    moved = true
                }
                if (moved) {
                    clock.invalidate()
                    (clock.parent as? View)?.invalidate()
                }
            }
            if (restoreSize && restoreAllClockTextSizes()) {
                restoredAnyLayout = true
            }
        } finally {
            applyingStandaloneClockOffset = false
        }
        for ((group, prev) in savedClockClip.entries.toList()) {
            if (group.clipChildren != prev.clipChildren) group.clipChildren = prev.clipChildren
            if (group.clipToPadding != prev.clipToPadding) group.clipToPadding = prev.clipToPadding
        }
        savedClockClip.clear()
        if (restoredAnyLayout) {
            onLeftLayoutChanged()
        }
    }

    private fun disableClockClippingChain(start: ViewGroup, stopInclusive: ViewGroup) {
        var cur: ViewGroup? = start
        while (cur != null) {
            if (!savedClockClip.containsKey(cur)) {
                savedClockClip[cur] = SavedClip(cur.clipChildren, cur.clipToPadding)
            }
            if (cur.clipChildren) cur.clipChildren = false
            if (cur.clipToPadding) cur.clipToPadding = false
            if (cur === stopInclusive) break
            cur = cur.parent as? ViewGroup
        }
    }

    // -------------------------------------------------------------------------
    // Native network label mapping (5GA / 5G / 4G -> custom display text)
    // -------------------------------------------------------------------------

    private fun syncNetworkLabelMapping(wantActive: Boolean) {
        if (!wantActive) {
            if (networkLabelHooksInstalled || trackedNetworkLabels.isNotEmpty() || seenMobileViews.isNotEmpty()) {
                exitNetworkLabelMapping()
            }
            return
        }
        if (!networkLabelHooksInstalled) {
            networkLabelHooksInstalled = networkLabelHooks.installChecked(::installNetworkLabelHooks)
        }
        if (!networkLabelHooksInstalled) return
        for (mobileView in seenMobileViews.keys.toList()) {
            if (mobileView.isAttachedToWindow) trackMobileViewLabels(mobileView, refresh = true)
        }
    }

    private fun installNetworkLabelHooks(): Boolean {
        var hookedAny = false
        var hookedDirectAdd = false
        val mCls = mobileViewCls
        if (mCls != null && HookBridge.findMethodOrNull(mCls, "onAttachedToWindow")?.declaringClass == mCls) {
            val ok = HookBridge.hookAfter(mCls, "onAttachedToWindow") { target, _ ->
                val mobileView = target as? ViewGroup ?: return@hookAfter
                if (!networkLabelHooksInstalled || !isMainThread()) return@hookAfter
                trackMobileViewLabels(mobileView)
            }
            hookedAny = ok || hookedAny
            hookedDirectAdd = ok || hookedDirectAdd
        }
        val iconCls = iconContainerCls
        if (iconCls != null) {
            if (HookBridge.findMethodOrNull(iconCls, "onViewAdded", View::class.java)?.declaringClass == iconCls) {
                val ok = HookBridge.hookAfter(iconCls, "onViewAdded", View::class.java) { _, args ->
                    if (!networkLabelHooksInstalled || !isMainThread()) return@hookAfter
                    val child = args.firstOrNull() as? ViewGroup ?: return@hookAfter
                    if (isMobileStatusView(child)) {
                        trackMobileViewLabels(child)
                    }
                }
                hookedAny = ok || hookedAny
                hookedDirectAdd = ok || hookedDirectAdd
            }
            if (!hookedDirectAdd) {
                val onLayout = HookBridge.findMethodOrNull(
                    iconCls,
                    "onLayout",
                    java.lang.Boolean.TYPE,
                    Integer.TYPE,
                    Integer.TYPE,
                    Integer.TYPE,
                    Integer.TYPE
                )
                if (onLayout?.declaringClass == iconCls) {
                    val ok = HookBridge.hookAfter(
                        iconCls,
                        "onLayout",
                        java.lang.Boolean.TYPE,
                        Integer.TYPE,
                        Integer.TYPE,
                        Integer.TYPE,
                        Integer.TYPE
                    ) { target, _ ->
                        if (!networkLabelHooksInstalled || !isMainThread()) return@hookAfter
                        val container = target as? ViewGroup ?: return@hookAfter
                        for (i in 0 until container.childCount) {
                            val child = container.getChildAt(i) as? ViewGroup ?: continue
                            if (isMobileStatusView(child) && seenMobileViews[child] != true) {
                                trackMobileViewLabels(child)
                            }
                        }
                    }
                    hookedAny = ok || hookedAny
                }
            }
        }
        for (barCls in listOfNotNull(phoneBarCls, keyguardBarCls)) {
            if (HookBridge.findMethodOrNull(barCls, "onAttachedToWindow")?.declaringClass == barCls) {
                hookedAny = HookBridge.hookAfter(barCls, "onAttachedToWindow") { target, _ ->
                    val bar = target as? ViewGroup ?: return@hookAfter
                    if (!networkLabelHooksInstalled || !isMainThread()) return@hookAfter
                    applyNetworkLabelsToTree(bar)
                } || hookedAny
            }
        }
        return hookedAny
    }

    private fun isMobileStatusView(view: View): Boolean =
        view.javaClass.simpleName == "ModernStatusBarMobileView" ||
            (mobileViewCls != null && mobileViewCls!!.isInstance(view))

    private fun applyNetworkLabelsToTree(view: View) {
        if (view !is ViewGroup) return
        if (isMobileStatusView(view)) {
            trackMobileViewLabels(view)
            return
        }
        for (i in 0 until view.childCount) {
            applyNetworkLabelsToTree(view.getChildAt(i))
        }
    }

    private fun trackMobileViewLabels(mobileView: ViewGroup, refresh: Boolean = false) {
        ensureIds(mobileView)
        if (seenMobileViews[mobileView] != true) {
            seenMobileViews[mobileView] = true
            mobileView.addOnAttachStateChangeListener(mobileAttachment)
            mobileView.addOnLayoutChangeListener(mobileLayout)
        }
        trackNetworkLabelById(mobileView, mobileTypeSingleId, refresh)
        trackNetworkLabelById(mobileView, mobileTypeId, refresh)
        trackNetworkLabelById(mobileView, mobileSpecial5gId, refresh)
    }

    private fun releaseMobileHost(mobileView: ViewGroup) {
        if (seenMobileViews.remove(mobileView) != true) return
        mobileView.removeOnLayoutChangeListener(mobileLayout)
        mobileView.removeOnAttachStateChangeListener(mobileAttachment)
    }

    private fun trackNetworkLabelById(mobileView: ViewGroup, viewId: Int, refresh: Boolean) {
        if (viewId == 0) return
        val tv = runCatching { mobileView.findViewById<View>(viewId) as? TextView }.getOrNull() ?: return
        bindNetworkLabel(tv, refresh)
    }

    private fun bindNetworkLabel(tv: TextView, refresh: Boolean) {
        val existing = trackedNetworkLabels[tv]?.get()
        if (existing != null && !refresh) return
        val state = existing ?: run {
            val raw = NativeNetworkLabelStore.resolveNative(tv, tv.text)
            val snapshot: CharSequence = when (raw) {
                null -> ""
                is Spanned -> SpannableString.valueOf(raw)
                else -> raw.toString()
            }
            TrackedNetworkLabel(tv, snapshot).also { created ->
                tv.addTextChangedListener(created)
                tv.addOnAttachStateChangeListener(created)
                trackedNetworkLabels[tv] = WeakReference(created)
            }
        }
        applyNetworkLabel(state)
    }

    private fun applyNetworkLabel(state: TrackedNetworkLabel) {
        val tv = state.viewRef.get() ?: return
        val rawStr = state.nativeText.toString()
        val mapped = config.mapActiveNetworkLabel(rawStr)
        if (mapped != rawStr) {
            NativeNetworkLabelStore.record(tv, rawStr, mapped)
            if (state.appliedText != mapped || tv.text?.toString() != mapped) {
                state.appliedText = mapped
                state.applying = true
                try {
                    tv.text = mapped
                } finally {
                    state.applying = false
                }
            }
        } else {
            NativeNetworkLabelStore.clear(tv)
            if (state.appliedText != null) {
                state.appliedText = null
                state.applying = true
                try {
                    tv.text = state.nativeText
                } finally {
                    state.applying = false
                }
            }
        }
    }

    private fun onNativeNetworkTextChanged(state: TrackedNetworkLabel, s: CharSequence?) {
        val tv = state.viewRef.get() ?: return
        val prevNative = state.nativeText.toString()
        val snapshot: CharSequence = when (s) {
            null -> ""
            is Spanned -> SpannableString.valueOf(s)
            else -> s.toString()
        }
        val newNative = snapshot.toString()
        state.nativeText = snapshot
        val mapped = config.mapActiveNetworkLabel(newNative)
        if (mapped != newNative) {
            NativeNetworkLabelStore.record(tv, newNative, mapped)
            state.appliedText = mapped
            state.applying = true
            try {
                tv.text = mapped
            } finally {
                state.applying = false
            }
        } else {
            val wasApplied = state.appliedText
            state.appliedText = null
            NativeNetworkLabelStore.clear(tv)
            if (wasApplied != null && newNative != prevNative) {
                onNativeNetworkLabelChanged()
            }
        }
    }

    private fun releaseNetworkLabel(tv: TextView) {
        val state = trackedNetworkLabels.remove(tv)?.get() ?: return
        tv.removeOnAttachStateChangeListener(state)
        tv.removeTextChangedListener(state)
        NativeNetworkLabelStore.clear(tv)
        if (state.appliedText != null && tv.text?.toString() == state.appliedText) {
            tv.text = state.nativeText
        }
    }

    private fun exitNetworkLabelMapping() {
        networkLabelHooks.clear()
        networkLabelHooksInstalled = false
        for (mobile in seenMobileViews.keys.toList()) releaseMobileHost(mobile)
        for (tv in trackedNetworkLabels.keys.toList()) releaseNetworkLabel(tv)
    }

    // -------------------------------------------------------------------------
    // Fast same-side unsplit path (preserves native Folme animations)
    // -------------------------------------------------------------------------

    private fun installLeftFastHooks(): Boolean {
        val phoneCls = phoneBarCls ?: return false
        val nicCls = notifContainerCls ?: return false
        if (setMeasuredMethod == null ||
            HookBridge.findMethodOrNull(phoneCls, "onAttachedToWindow")?.declaringClass != phoneCls ||
            HookBridge.findMethodOrNull(nicCls, "onMeasure", Integer.TYPE, Integer.TYPE)?.declaringClass != nicCls
        ) {
            return false
        }
        val okPhone = HookBridge.hookAfter(phoneCls, "onAttachedToWindow") { target, _ ->
            val bar = target as? ViewGroup ?: return@hookAfter
            if (!config.isLeftFastActive(combinedEnabled, combinedStyle) || !isMainThread()) return@hookAfter
            attachToStatusBar(bar)
        }
        if (!okPhone) return false
        return HookBridge.hookAfter(nicCls, "onMeasure", Integer.TYPE, Integer.TYPE) { target, _ ->
            val nic = target as? ViewGroup ?: return@hookAfter
            if (!config.isLeftFastActive(combinedEnabled, combinedStyle) || !isMainThread()) return@hookAfter
            clampNotificationIconContainer(nic, unified = false)
        }
    }

    private fun installRightFastHooks(): Boolean {
        val iconCls = iconContainerCls ?: return false
        val batteryCls = batteryContainerCls ?: return false
        val onMeasure = HookBridge.findMethodOrNull(iconCls, "onMeasure", Integer.TYPE, Integer.TYPE)
        val onLayout = HookBridge.findMethodOrNull(
            iconCls,
            "onLayout",
            java.lang.Boolean.TYPE,
            Integer.TYPE,
            Integer.TYPE,
            Integer.TYPE,
            Integer.TYPE
        )
        val batteryOnLayout = HookBridge.findMethodOrNull(
            batteryCls,
            "onLayout",
            java.lang.Boolean.TYPE,
            Integer.TYPE,
            Integer.TYPE,
            Integer.TYPE,
            Integer.TYPE
        )
        if (onMeasure?.declaringClass != iconCls ||
            onLayout?.declaringClass != iconCls ||
            batteryOnLayout?.declaringClass != batteryCls
        ) {
            return false
        }

        val okMeasure = HookBridge.hookAround(
            iconCls,
            "onMeasure",
            Integer.TYPE,
            Integer.TYPE,
            before = { target, _ ->
                val container = target as? ViewGroup ?: return@hookAround null
                if (!config.isRightFastActive(combinedEnabled, combinedStyle) ||
                    config.isFastRightIconsDefault || !isMainThread()
                ) {
                    return@hookAround null
                }
                val token = beginSwap(container)
                if (token === NO_SWAP) null else token
            },
            after = { target, _, token ->
                val container = target as? ViewGroup ?: return@hookAround
                restoreSwap(container, token)
            }
        )
        if (!okMeasure) return false

        val okLayout = HookBridge.hookAround(
            iconCls,
            "onLayout",
            java.lang.Boolean.TYPE,
            Integer.TYPE,
            Integer.TYPE,
            Integer.TYPE,
            Integer.TYPE,
            before = { target, _ ->
                val container = target as? ViewGroup ?: return@hookAround null
                if (!config.isRightFastActive(combinedEnabled, combinedStyle) || !isMainThread()) {
                    return@hookAround null
                }
                trackIconContainer(container)
                if (config.isFastRightIconsDefault) {
                    if (config.isBatteryLastOnRight) null else NO_SWAP
                } else {
                    beginSwap(container)
                }
            },
            after = { target, _, token ->
                val container = target as? ViewGroup ?: return@hookAround
                restoreSwap(container, token)
                if (config.isRightFastActive(combinedEnabled, combinedStyle)) {
                    val parent = container.parent as? ViewGroup
                    if (parent != null && batteryCls.isInstance(parent)) {
                        syncRightSplitLayout(parent, container)
                    }
                }
            }
        )
        if (!okLayout) return false

        return HookBridge.hookAfter(
            batteryCls,
            "onLayout",
            java.lang.Boolean.TYPE,
            Integer.TYPE,
            Integer.TYPE,
            Integer.TYPE,
            Integer.TYPE
        ) { target, _ ->
            val container = target as? ViewGroup ?: return@hookAfter
            if (!config.isRightFastActive(combinedEnabled, combinedStyle) || !isMainThread()) return@hookAfter
            seenBatteryContainers[container] = true
            val statusIcon = readStatusIcon(container) ?: return@hookAfter
            seenIconContainers[statusIcon] = true
            if (!config.isBatteryLastOnRight) {
                syncRightSplitLayout(container, statusIcon)
            }
        }
    }

    private fun trackIconContainer(container: ViewGroup) {
        seenIconContainers[container] = true
        val parent = container.parent as? ViewGroup ?: return
        if (batteryContainerCls?.isInstance(parent) == true) {
            seenBatteryContainers[parent] = true
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun beginSwap(container: ViewGroup): Any {
        if (swappedContainers.containsKey(container)) return NO_SWAP
        val count = container.childCount
        if (count < 2) return NO_SWAP
        val field = mChildrenField
        if (field == null) {
            if (!loggedMissingChildrenField) {
                loggedMissingChildrenField = true
                HookBridge.log("StatusBarOrder: ViewGroup.mChildren unavailable, skipping right icon reorder")
            }
            return NO_SWAP
        }
        val children = field.get(container) as? Array<View?> ?: return NO_SWAP
        if (children.size < count) return NO_SWAP

        scratchRightBlocks.clear()
        for (i in 0 until count) {
            val child = children[i] ?: return NO_SWAP
            scratchRightBlocks.add(classifyRightChild(child))
        }
        val perm = StatusBarOrderPlanner.computeRightIconPermutation(scratchRightBlocks, config.fastRightIconOrder)
            ?: return NO_SWAP

        val saved = arrayOfNulls<View>(count)
        System.arraycopy(children, 0, saved, 0, count)
        for (i in 0 until count) {
            children[i] = saved[perm[i]]
        }
        swappedContainers[container] = true
        return saved
    }

    @Suppress("UNCHECKED_CAST")
    private fun restoreSwap(container: ViewGroup, token: Any) {
        if (token === NO_SWAP) return
        val saved = token as? Array<View?> ?: return
        if (swappedContainers.remove(container) == null) return
        val field = mChildrenField ?: return
        val current = field.get(container) as? Array<View?> ?: return
        val count = container.childCount
        if (count <= 0 || current.size < count) return
        if (scratchViews.size < count) scratchViews = arrayOfNulls(count)
        StatusBarOrderPlanner.restoreSnapshotOrder(current, count, saved, scratchViews)
    }

    private fun syncRightSplitLayout(parent: ViewGroup, statusIcon: ViewGroup) {
        val battery = readBattery(parent)
        val isHideBattery = readBoolean(mIsHideBatteryField, parent)
        val privacyName = readObject(mPrivacyStateField, parent)?.toString()
        val bw = battery?.width ?: 0
        val allowSwap = StatusBarOrderPlanner.shouldSwapBatterySpace(
            batteryVisible = battery != null && battery.visibility != View.GONE,
            isHideBattery = isHideBattery,
            privacyStateName = privacyName,
            batteryWidth = bw,
            batteryIsLast = config.isBatteryLastOnRight
        )

        if (!allowSwap || battery == null) {
            resetSplitOnPair(parent, statusIcon)
            return
        }

        val count = statusIcon.childCount
        val isRtl = parent.layoutDirection == View.LAYOUT_DIRECTION_RTL
        var hasVisibleAfter = false
        var afterMinLeft = Int.MAX_VALUE
        var afterMaxRight = Int.MIN_VALUE

        for (i in 0 until count) {
            val child = statusIcon.getChildAt(i) ?: continue
            val block = classifyRightChild(child)
            if (!config.isAfterBatteryOnRight(block)) continue
            val state = readIconState(statusIcon, child) ?: continue
            val visibleState = readInt(visibleStateField, state, -1)
            val cw = child.width
            if (visibleState == 0 && cw > 0) {
                val tx = readFloat(layoutTranslationXField, state, Float.NaN)
                if (!tx.isNaN()) {
                    val leftPx = tx.roundToInt()
                    val rightPx = leftPx + cw
                    if (leftPx < afterMinLeft) afterMinLeft = leftPx
                    if (rightPx > afterMaxRight) afterMaxRight = rightPx
                    hasVisibleAfter = true
                }
            }
        }

        val shift = StatusBarOrderPlanner.computeBatteryShift(
            isRtl = isRtl,
            containerWidth = parent.width,
            paddingStart = parent.paddingStart,
            paddingEnd = parent.paddingEnd,
            statusLeft = statusIcon.left,
            batteryWidth = bw,
            afterMinLeft = if (hasVisibleAfter) afterMinLeft else 0,
            afterMaxRight = if (hasVisibleAfter) afterMaxRight else 0,
            hasVisibleAfter = hasVisibleAfter
        )

        if (shift.afterIconOffsetPx != 0) {
            disableClipping(parent)
            disableClipping(statusIcon)
        } else {
            restoreClipping(statusIcon)
            restoreClipping(parent)
        }

        for (i in 0 until count) {
            val child = statusIcon.getChildAt(i) ?: continue
            val block = classifyRightChild(child)
            val targetOffset = if (config.isAfterBatteryOnRight(block)) shift.afterIconOffsetPx else 0
            val delta = targetOffset - child.left
            if (delta != 0) child.offsetLeftAndRight(delta)
        }

        placeFastBattery(battery, shift.batteryTargetLeftPx, animate = shouldAnimateOrder() && parent.isShown)
    }

    private fun placeFastBattery(battery: View, targetLeftPx: Int, animate: Boolean) {
        val currentLeft = battery.left
        val delta = targetLeftPx - currentLeft
        val animTarget = flipAnimator.targetLeftOf(battery)
        val prevPlaced = lastFastBatteryLeft[battery]
        val startTx = StatusBarOrderPlanner.computeFlipStartOffset(
            currentLayoutLeftPx = currentLeft,
            currentTranslationX = if (animTarget != null) battery.translationX else 0f,
            lastPlacedLeftPx = prevPlaced,
            animatingTargetLeftPx = animTarget,
            newTargetLeftPx = targetLeftPx
        )
        if (delta != 0) battery.offsetLeftAndRight(delta)
        lastFastBatteryLeft[battery] = targetLeftPx
        if (startTx == null) return
        if ((animate || animTarget != null) && abs(startTx) > ORDER_FLIP_MIN_DELTA_PX) {
            flipAnimator.start(battery, targetLeftPx, startTx)
        } else if (animTarget != null) {
            flipAnimator.cancel(battery, resetToZero = true)
        }
    }

    private fun disableClipping(group: ViewGroup) {
        if (!savedClip.containsKey(group)) {
            savedClip[group] = SavedClip(group.clipChildren, group.clipToPadding)
        }
        if (group.clipChildren) group.clipChildren = false
        if (group.clipToPadding) group.clipToPadding = false
    }

    private fun restoreClipping(group: ViewGroup) {
        val prev = savedClip.remove(group) ?: return
        if (group.clipChildren != prev.clipChildren) group.clipChildren = prev.clipChildren
        if (group.clipToPadding != prev.clipToPadding) group.clipToPadding = prev.clipToPadding
    }

    private fun resetSplitOnPair(parent: ViewGroup, statusIcon: ViewGroup) {
        for (i in 0 until statusIcon.childCount) {
            val child = statusIcon.getChildAt(i) ?: continue
            if (child.left != 0) child.offsetLeftAndRight(-child.left)
        }
        restoreClipping(statusIcon)
        restoreClipping(parent)
        val battery = readBattery(parent) ?: return
        val isRtl = parent.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val native = StatusBarOrderPlanner.computeBatteryShift(
            isRtl = isRtl,
            containerWidth = parent.width,
            paddingStart = parent.paddingStart,
            paddingEnd = parent.paddingEnd,
            statusLeft = statusIcon.left,
            batteryWidth = battery.width,
            afterMinLeft = 0,
            afterMaxRight = 0,
            hasVisibleAfter = false
        )
        placeFastBattery(battery, native.batteryTargetLeftPx, animate = shouldAnimateOrder() && parent.isShown)
    }

    private fun resetAllRightSplits(animate: Boolean = shouldAnimateOrder()) {
        for (statusIcon in seenIconContainers.keys.toList()) {
            for (i in 0 until statusIcon.childCount) {
                val child = statusIcon.getChildAt(i) ?: continue
                if (child.left != 0) child.offsetLeftAndRight(-child.left)
            }
            restoreClipping(statusIcon)
        }
        for (parent in seenBatteryContainers.keys.toList()) {
            val battery = readBattery(parent)
            if (battery != null && animate && parent.isShown && ValueAnimator.areAnimatorsEnabled()) {
                val oldVis = flipAnimator.visualLeftOf(battery) ?: (battery.left + battery.translationX)
                flipAnimator.cancel(battery, resetToZero = true)
                schedulePreDrawFlip(parent, listOf(WeakReference(battery) to oldVis))
            } else if (battery != null && animate) {
                flipAnimator.cancel(battery, resetToZero = true)
            }
            restoreClipping(parent)
        }
        lastFastBatteryLeft.clear()
    }

    private fun requestRightLayouts() {
        for (statusIcon in seenIconContainers.keys.toList()) {
            if (statusIcon.isAttachedToWindow) statusIcon.requestLayout()
        }
        for (parent in seenBatteryContainers.keys.toList()) {
            if (parent.isAttachedToWindow) parent.requestLayout()
        }
    }

    private fun applyAllLeftContainers(
        targetOrder: List<StatusBarItem>,
        active: Boolean,
        animate: Boolean = shouldAnimateOrder()
    ) {
        var changedAny = false
        for (left in seenLeftContainers.keys.toList()) {
            if (!left.isAttachedToWindow) continue
            if (applyLeftContainer(left, targetOrder, active, animate)) changedAny = true
        }
        if (changedAny) onLeftLayoutChanged()
    }

    private fun applyLeftContainer(
        left: ViewGroup,
        targetOrder: List<StatusBarItem>,
        active: Boolean,
        animate: Boolean = shouldAnimateOrder()
    ): Boolean {
        ensureIds(left)
        val count = left.childCount
        var notifArea: View? = null
        var changed = false
        scratchLeftBlocks.clear()
        for (i in 0 until count) {
            val child = left.getChildAt(i)
            val block = when {
                clockId != 0 && child.id == clockId -> StatusBarItem.CLOCK
                child.tag == LYRIC_VIEW_TAG -> StatusBarItem.LYRIC
                notifAreaId != 0 && child.id == notifAreaId -> {
                    notifArea = child
                    StatusBarItem.NOTIFICATIONS
                }
                else -> null
            }
            scratchLeftBlocks.add(block)
        }

        val perm = StatusBarOrderPlanner.computeLeftPermutation(scratchLeftBlocks, targetOrder)
        if (perm != null) {
            val snapshot = Array(count) { left.getChildAt(it) }
            if (animate && left.isShown && ValueAnimator.areAnimatorsEnabled()) {
                val oldPositions = ArrayList<Pair<WeakReference<View>, Float>>(count)
                for (child in snapshot) {
                    if (child == null || child.visibility == View.GONE || child.width <= 0) continue
                    val oldVis = flipAnimator.visualLeftOf(child) ?: (child.left + child.translationX)
                    flipAnimator.cancel(child, resetToZero = true)
                    oldPositions.add(WeakReference(child) to oldVis)
                }
                schedulePreDrawFlip(left, oldPositions)
            }
            // ViewGroup.bringChildToFront moves within mChildren without detaching or re-adding views.
            for (idx in perm) {
                val child = snapshot[idx]
                if (child != null) left.bringChildToFront(child)
            }
            changed = true
        }

        val area = notifArea
        val lp = area?.layoutParams as? LinearLayout.LayoutParams
        if (area != null && lp != null) {
            val notifIdx = targetOrder.indexOf(StatusBarItem.NOTIFICATIONS)
            val clockIdx = targetOrder.indexOf(StatusBarItem.CLOCK)
            val lyricIdx = targetOrder.indexOf(StatusBarItem.LYRIC)
            val notifBeforeClockOrLyric = active && notifIdx >= 0 &&
                ((clockIdx >= 0 && notifIdx < clockIdx) || (lyricIdx >= 0 && notifIdx < lyricIdx))
            if (notifBeforeClockOrLyric) {
                if (!savedNotifLp.containsKey(area)) {
                    savedNotifLp[area] = SavedNotifLp(lp.width, lp.weight)
                }
                if (lp.width != ViewGroup.LayoutParams.WRAP_CONTENT || lp.weight != 0f) {
                    lp.width = ViewGroup.LayoutParams.WRAP_CONTENT
                    lp.weight = 0f
                    area.layoutParams = lp
                    changed = true
                }
            } else {
                val prev = savedNotifLp.remove(area)
                if (prev != null && (lp.width != prev.width || lp.weight != prev.weight)) {
                    lp.width = prev.width
                    lp.weight = prev.weight
                    area.layoutParams = lp
                    changed = true
                }
            }
        }
        if (changed) left.requestLayout()
        return changed
    }

    private fun clampNotificationIconContainer(nic: ViewGroup, unified: Boolean) {
        val area = if (unified) {
            // The fullscreen parent has no LinearLayout weight and is never in savedNotifLp.
            val bar = findAncestorDualZoneBar(nic) ?: return
            if (phoneBarCls?.isInstance(bar) != true) return
            val binding = PhoneNotificationArea.resolve(bar) ?: return
            if (binding.icons !== nic) return
            binding.area ?: return
        } else findTrackedNotifArea(nic) ?: return
        val setMeasured = setMeasuredMethod ?: return
        val height = nic.measuredHeight
        val gridVisible = hasVisibleNotifGrid(area)
        if (unified) {
            if (gridVisible) nativeNotificationDemand.remove(area)
            else nativeNotificationDemand.getOrPut(area) { NativeNotificationDemand() }.measured(
                nic.measuredWidth, nic.childCount, if (notifBudgetArea?.get() === area) lastNotifBudgetPx else -1
            )
        }
        if (nic.childCount == 0 || gridVisible) {
            if (nic.measuredWidth != 0) {
                runCatching { setMeasured.invoke(nic, 0, height) }
            }
            return
        }
        if (unified) {
            if (notifBudgetArea?.get() !== area) return
            val budget = lastNotifBudgetPx
            if (budget >= 0 && nic.measuredWidth > budget) {
                runCatching { setMeasured.invoke(nic, budget, height) }
            }
            return
        }
        val left = area.parent as? ViewGroup ?: return
        val llp = left.layoutParams as? LinearLayout.LayoutParams
        val bounded = llp != null && (llp.width > 0 || (llp.width == 0 && llp.weight > 0f)) && left.width > 0
        if (!bounded) return
        var occupied = 0
        for (i in 0 until left.childCount) {
            val child = left.getChildAt(i)
            if (child === area || child.visibility == View.GONE) continue
            val clp = child.layoutParams as? ViewGroup.MarginLayoutParams
            occupied += child.measuredWidth.coerceAtLeast(child.width) +
                (clp?.marginStart ?: 0) + (clp?.marginEnd ?: 0)
        }
        val maxW = StatusBarOrderPlanner.computeNotifAreaMaxWidth(
            containerWidth = left.width,
            paddingStart = left.paddingStart,
            paddingEnd = left.paddingEnd,
            occupiedSiblingWidth = occupied
        )
        if (nic.measuredWidth > maxW) {
            runCatching { setMeasured.invoke(nic, maxW, height) }
        }
    }

    private fun findTrackedNotifArea(view: View): ViewGroup? {
        var cur = view.parent
        var depth = 0
        while (cur is ViewGroup && depth < 4) {
            if (savedNotifLp.containsKey(cur)) return cur
            cur = cur.parent
            depth++
        }
        return null
    }

    private fun hasVisibleNotifGrid(area: ViewGroup): Boolean {
        for (i in 0 until area.childCount) {
            val child = area.getChildAt(i)
            if (child.tag == NOTIF_GRID_VIEW_TAG && child.visibility == View.VISIBLE) {
                return true
            }
        }
        return false
    }

    private fun discoverGlobalViews() {
        runCatching {
            WindowInspector.getGlobalWindowViews().forEach { discoverTree(it) }
        }
    }

    private fun discoverTree(view: View) {
        if (view !is ViewGroup) return
        if (isDualZoneBar(view)) {
            seenDualBars[view] = true
        }
        val bCls = batteryContainerCls
        val iCls = iconContainerCls
        if (bCls != null && bCls.isInstance(view)) {
            seenBatteryContainers[view] = true
            readStatusIcon(view)?.let { seenIconContainers[it] = true }
        }
        if (iCls != null && iCls.isInstance(view)) {
            trackIconContainer(view)
        }
        if (isMobileStatusView(view)) {
            seenMobileViews.putIfAbsent(view, false)
        }
        ensureIds(view)
        if (leftContainerId != 0 && view.id == leftContainerId) {
            seenLeftContainers[view] = true
        }
        for (i in 0 until view.childCount) {
            discoverTree(view.getChildAt(i))
        }
    }

    private fun ensureIds(view: View) {
        if (idsResolved) return
        val res = view.resources ?: return
        idsResolved = true
        fun idOf(name: String): Int = res.getIdentifier(name, "id", SYSUI_PKG)
        viewStateTagId = idOf("status_bar_view_state_tag")
        statusBarContentsId = idOf("status_bar_contents")
        keyguardContentsId = idOf("keyguard_status_bar_content")
        keyguardLeftSideId = idOf("keyguard_status_bar_left_side")
        keyguardCarrierId = idOf("keyguard_carrier_layout")
        keyguardAlarmId = idOf("ll_alarm_container")
        keyguardClockId = idOf("keyguard_clock")
        leftContainerId = idOf("phone_status_bar_left_container")
        clockId = idOf("clock")
        notifAreaId = idOf("notification_icon_area")
        operatorNameId = idOf("operator_name")
        cutoutSpaceId = idOf("cutout_space_view")
        systemIconsId = idOf("system_icons")
        systemIconsContainerId = idOf("system_icons_container")
        mobileGroupId = idOf("mobile_group")
        mobileTypeSingleId = idOf("mobile_type_single")
        mobileSignalContainerId = idOf("mobile_signal_container")
        mobileTypeId = idOf("mobile_type")
        mobileSpecial5gId = idOf("mobile_special_5G")
    }

    private fun classifyRightChild(child: View): StatusBarItem {
        val slot = slotOf(child)
        return StatusBarOrderPlanner.classifyRightSlot(slot, child.javaClass.simpleName)
    }

    private fun slotOf(icon: View): String? {
        val type = icon.javaClass
        if (!slotFields.containsKey(type)) {
            slotFields[type] = HookBridge.findFieldOrNull(type, "slot")
        }
        val fromField = readObject(slotFields[type], icon) as? String
        if (!fromField.isNullOrBlank()) return fromField
        if (!slotMethods.containsKey(type)) {
            slotMethods[type] = HookBridge.findMethodOrNull(type, "getSlot")
        }
        return runCatching { slotMethods[type]?.invoke(icon) as? String }.getOrNull()
    }

    private fun readIconState(statusIcon: View, child: View): Any? {
        ensureIds(statusIcon)
        if (viewStateTagId != 0) {
            child.getTag(viewStateTagId)?.let { return it }
        }
        return runCatching { getViewStateFallback?.invoke(null, child) }.getOrNull()
    }

    private fun readStatusIcon(parent: ViewGroup): ViewGroup? = readObject(mStatusIconField, parent) as? ViewGroup

    private fun readBattery(parent: ViewGroup): View? = readObject(mBatteryField, parent) as? View

    private fun readObject(field: Field?, target: Any): Any? =
        if (field == null) null else runCatching { field.get(target) }.getOrNull()

    private fun readBoolean(field: Field?, target: Any): Boolean =
        if (field == null) false else runCatching { field.getBoolean(target) }.getOrNull() ?: false

    private fun readInt(field: Field?, target: Any, default: Int): Int =
        if (field == null) default else runCatching { field.getInt(target) }.getOrNull() ?: default

    private fun readFloat(field: Field?, target: Any, default: Float): Float =
        if (field == null) default else runCatching { field.getFloat(target) }.getOrNull() ?: default

    private fun isMainThread(): Boolean = Looper.myLooper() === Looper.getMainLooper()

    companion object {
        private const val SYSUI_PKG = "com.android.systemui"
        private const val CLS_STATUS_ICON_CONTAINER = "com.android.systemui.statusbar.views.MiuiStatusIconContainer"
        private const val CLS_STATUS_BATTERY_CONTAINER = "com.android.systemui.statusbar.views.MiuiStatusBatteryContainer"
        private const val CLS_PHONE_STATUS_BAR_VIEW = "com.android.systemui.statusbar.phone.MiuiPhoneStatusBarView"
        private const val CLS_KEYGUARD_STATUS_BAR_VIEW = "com.android.systemui.statusbar.phone.MiuiKeyguardStatusBarView"
        private const val CLS_NOTIFICATION_ICON_CONTAINER = "com.android.systemui.statusbar.phone.NotificationIconContainer"
        private const val CLS_NEW_STATUS_ICON_STATE = "com.android.systemui.statusbar.views.NewStatusIconState"
        private const val CLS_FOLME_VIEW_STATE = "com.android.systemui.statusbar.anim.MiuiStatusBarFolmeViewState"
        private const val CLS_CC_FAKE_ICONS =
            "com.android.systemui.controlcenter.phone.widget.ControlCenterFakeStatusIcons"
        private const val CLS_MODERN_MOBILE_VIEW =
            "com.android.systemui.statusbar.pipeline.mobile.ui.view.ModernStatusBarMobileView"
        private const val ORDER_ANIM_WINDOW_MS = 650L
        private const val CLOCK_TEXT_SIZE_EPS_PX = 0.05f
        private val NO_SWAP = Any()

        internal fun needsLyricProbe(
            pieces: List<LayoutPieceInput>, replacesClock: Boolean, replacesNotifications: Boolean
        ): Boolean = pieces.none { it.item == StatusBarItem.LYRIC } || pieces.any {
            (replacesClock && it.item == StatusBarItem.CLOCK) ||
                (replacesNotifications && it.item == StatusBarItem.NOTIFICATIONS)
        }

        /**
         * Native NotificationIconContainer only clamps inside onMeasure. Re-measure once when the
         * unified budget shrinks below its current width, or loosens after a prior clamp.
         */
        internal fun shouldRequestNativeNotifRelayout(
            previousBudget: Int?,
            nextBudget: Int?,
            measuredWidth: Int,
            laidOutWidth: Int,
            hostChanged: Boolean = false
        ): Boolean {
            if (hostChanged) return true
            if (previousBudget == nextBudget) return false
            if (nextBudget == null) return true
            if (measuredWidth > nextBudget || laidOutWidth > nextBudget) return true
            return previousBudget != null && nextBudget > previousBudget
        }
    }
}
