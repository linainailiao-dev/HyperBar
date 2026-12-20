package com.hyperlyric.status.combinedstatus.hook

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.animation.PathInterpolator
import com.hyperlyric.status.combinedstatus.model.CombinedStyle
import com.hyperlyric.status.combinedstatus.model.DuoCharge
import com.hyperlyric.status.combinedstatus.model.DuoLink
import com.hyperlyric.status.combinedstatus.model.Ios26Metrics
import com.hyperlyric.status.combinedstatus.model.SimMode
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import java.lang.ref.WeakReference
import android.widget.TextView
import com.hyperlyric.status.combinedstatus.model.CombinedStatusConfig
import com.hyperlyric.status.combinedstatus.model.StatusSnapshot
import com.hyperlyric.status.combinedstatus.renderer.CombinedStatusDrawable
import com.hyperlyric.status.combinedstatus.renderer.DuoChargeSweep
import com.hyperlyric.status.common.hook.HookBridge
import com.hyperlyric.status.common.systemui.IOS26_PART_VIEW_TAG
import com.hyperlyric.status.common.systemui.Ios26SplitParts
import com.hyperlyric.status.common.systemui.StatusBarTextTint
import kotlin.math.abs
import kotlin.math.roundToInt

/** One binding per real battery. The parent measures this exact child by reference. */
internal class BatteryHost(
    private val battery: ViewGroup,
    private val scene: BarScene,
    private val slots: NetworkSlots,
    private val owner: CombinedStatusHook,
    private var orderVisible: Boolean
) : ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
    private val drawable = CombinedStatusDrawable()
    private val textTint = StatusBarTextTint()
    private val tintCache = BatteryTintCache(::foreground)
    private val clipped = mutableMapOf<View, IconMask>()
    private var snapshot: StatusSnapshot? = null
    private var overlayAdded = false
    private var masked = false
    private var measuredForMerge = false
    private var lastAllowed = false
    private var height = 0
    private var collapse = 0f
    private var collapseTarget: Boolean? = null
    private var numberReveal = 0f
    private var numbersTarget: Boolean? = null
    private var linkTarget: DuoLink? = null
    private var fanReveal = 0f
    private var hotspotReveal = 0f
    private var chargeTarget: DuoCharge? = null
    private var chargeReveal = 0f
    private var boltReveal = 0f
    private var enterAfterIsland = false
    private var sweep: DuoChargeSweep? = null
    private var sweepPending = false
    private val sweepFrame = Runnable {
        sweepPending = false
        if (overlayAdded && owner.isInteractive && battery.isShown && battery.windowVisibility == View.VISIBLE) {
            drawable.invalidateSelf()
        } else {
            stopSweep()
        }
    }
    private var motionDirty = false
    private var motion: ValueAnimator? = null

    // Resolve once per host, including missing vendor fields. Don't walk the bridge caches every frame.
    private val levelField = HookBridge.findFieldOrNull(battery.javaClass, "mLevel")
    private val chargingField = HookBridge.findFieldOrNull(battery.javaClass, "mCharging")
    private val savingField = HookBridge.findFieldOrNull(battery.javaClass, "mPowerSave")
    private val aodField = HookBridge.findFieldOrNull(battery.javaClass, "mToAod")
    private val islandField = HookBridge.findFieldOrNull(battery.javaClass, "mIsAddBatteryIsland")
    private val darkField = HookBridge.findFieldOrNull(battery.javaClass, "mDark")
    private val darkColorField = HookBridge.findFieldOrNull(battery.javaClass, "mDarkColor")
    private val lightColorField = HookBridge.findFieldOrNull(battery.javaClass, "mLightColor")
    private val tintColorField = HookBridge.findFieldOrNull(battery.javaClass, "mTintColor")
    private val useTintField = HookBridge.findFieldOrNull(battery.javaClass, "mUseTint")
    private val darkIntensityField = HookBridge.findFieldOrNull(battery.javaClass, "mDarkIntensity")
    private val tintAreasField = HookBridge.findFieldOrNull(battery.javaClass, "mTintAreas")
    private val percentViewField = HookBridge.findFieldOrNull(battery.javaClass, "mBatteryPercentView")
    private var wasShown = false
    private var measuredDirty = true
    private var tintDirty = false
    private var clockSuppressed = false
    private var requestedSeconds = false
    private var selfVisible = false
    private var alphaPositive = false
    private var lastNativeDirty = false
    private var nextAudit = 0L
    private var renderedConfig: CombinedStatusConfig? = null
    private var renderedFit: CombinedIslandFit? = null
    private var renderedTint = 0
    private var renderedTime = ""
    private var toAod = false
    private val screenLoc = IntArray(2)
    private var hasAnchor = false
    private var anchorEndX = 0
    private var anchorTopY = 0
    private var anchorBottomY = 0
    private val islandLayout = CombinedIslandLayout(owner.config)
    private val activeFit get() = islandLayout.fit
    private var measuredShowNetwork = true
    private var measuredNetSlotWidth = -1f
    private var renderedSplit = false
    private var signalPartView: Ios26PartView? = null
    private var networkPartView: Ios26PartView? = null
    private var lastSplitSig: Long = Long.MIN_VALUE
    private var islandLayoutPending = false
    private var relayoutAttempts = 0
    private val requestIslandLayout = Runnable {
        islandLayoutPending = false
        if (battery.isAttachedToWindow) {
            battery.requestLayout()
            battery.invalidate()
        }
    }
    private val settleRecoveryRunnable = Runnable {
        if (!battery.isAttachedToWindow || !owner.config.enabled) return@Runnable
        if (!battery.isShown) {
            reconcileHiddenResources()
            return@Runnable
        }
        val enabled = scene.enabled(battery, owner.config, isToAod())
        if (!enabled) return@Runnable
        if (!overlayAdded || !masked ||
            shouldRequestRecoveryLayout(
                enabled = true,
                measuredForMerge = measuredForMerge,
                activeFitHidden = activeFit.hidden,
                batteryWidth = battery.width,
                batteryHeight = battery.height,
                cachedDrawHeight = height
            )
        ) {
            measuredDirty = true
            relayoutAttempts = 0
            battery.requestLayout()
            battery.invalidate()
        }
    }

    private fun java.lang.reflect.Field?.flag(): Boolean {
        val field = this ?: return false
        return try {
            if (field.type == Boolean::class.javaPrimitiveType) field.getBoolean(battery) else field.get(battery) == true
        } catch (_: Throwable) { false }
    }

    private fun level(): Int {
        val field = levelField ?: return -1
        return try {
            if (field.type == Int::class.javaPrimitiveType) field.getInt(battery)
            else (field.get(battery) as? Number)?.toInt() ?: -1
        } catch (_: Throwable) { -1 }
    }
    fun isToAod(): Boolean = aodField.flag()

    // isShown ignores the fully transparent status bar copies kept by SystemUI.
    private fun hasVisibleAlpha(): Boolean {
        var view: View? = battery
        while (view != null) {
            if (view.alpha <= 0f) return false
            view = view.parent as? View
        }
        return true
    }

    // Only a visible pre-draw can request the next tick. No repeating animator on hidden bars.
    private fun syncSweep(now: Long, state: StatusSnapshot) {
        if (!state.charging || state.battery >= 100 || !activeFit.effectiveConfig.isDuo ||
            !owner.isInteractive || toAod || !overlayAdded || enterAfterIsland ||
            battery.windowVisibility != View.VISIBLE || !ValueAnimator.areAnimatorsEnabled() || !hasVisibleAlpha()
        ) {
            // On unplug the last glint fades out with the charging color.
            stopSweep(keepPhase = !state.charging)
            return
        }
        if (sweepPending) return
        val pass = sweep ?: DuoChargeSweep(now).also { sweep = it }
        val delay = pass.advance(now)
        drawable.chargePhase = pass.phase
        sweepPending = battery.postDelayed(sweepFrame, delay)
    }

    private fun stopSweep(keepPhase: Boolean = false) {
        if (sweepPending) battery.removeCallbacks(sweepFrame)
        sweepPending = false
        sweep = null
        if (!keepPhase) drawable.chargePhase = 0f
    }

    // Retarget from the visible frame, including when Wi-Fi drops mid-transition.
    private fun updateMotion(
        target: Boolean?, numbers: Boolean? = null, link: DuoLink? = null, charge: DuoCharge? = null,
        styleChanged: Boolean = false, enterCharge: Boolean = false
    ) {
        if (collapseTarget == target && numbersTarget == numbers && linkTarget == link &&
            chargeTarget == charge && !styleChanged && !enterCharge
        ) return
        motion?.removeAllUpdateListeners()
        motion?.cancel()
        motion = null
        val end = if (target == true) 1f else 0f
        val numberEnd = if (numbers == true) 1f else 0f
        val fanEnd = link?.fan ?: 0f
        val hotspotEnd = link?.hotspot ?: 0f
        val chargeEnd = charge?.color ?: 0f
        val boltEnd = charge?.bolt ?: 0f
        val snap = !overlayAdded || styleChanged
        if (enterCharge || chargeTarget == null || charge == null || styleChanged || toAod || !owner.isInteractive) {
            chargeReveal = if (enterCharge) 0f else chargeEnd
            boltReveal = if (enterCharge) 0f else boltEnd
        }
        chargeTarget = charge
        if (snap || linkTarget == null || link == null) {
            fanReveal = fanEnd
            hotspotReveal = hotspotEnd
        }
        linkTarget = link
        if (snap || collapseTarget == null || target == null) collapse = end
        if (snap || numbersTarget == null || numbers == null) numberReveal = numberEnd
        collapseTarget = target
        numbersTarget = numbers
        if (collapse == end && numberReveal == numberEnd && fanReveal == fanEnd && hotspotReveal == hotspotEnd &&
            chargeReveal == chargeEnd && boltReveal == boltEnd
        ) return
        val chargeFrom = chargeReveal
        val boltFrom = boltReveal
        val fanFrom = fanReveal
        val hotspotFrom = hotspotReveal
        val from = collapse
        val numberFrom = numberReveal
        motion = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = CombinedStatusDrawable.DROP_MS.toLong()
            interpolator = PathInterpolator(.4f, 0f, .2f, 1f)
            addUpdateListener {
                val t = it.animatedFraction
                collapse = from + (end - from) * t
                numberReveal = numberFrom + (numberEnd - numberFrom) * t
                fanReveal = fanFrom + (fanEnd - fanFrom) * t
                hotspotReveal = hotspotFrom + (hotspotEnd - hotspotFrom) * t
                chargeReveal = chargeFrom + (chargeEnd - chargeFrom) * t
                boltReveal = boltFrom + (boltEnd - boltFrom) * t
                motionDirty = true
                if (battery.isShown) battery.invalidate()
            }
            start()
        }
    }

    private var disposed = false
    private val registeredTree = WeakReference(battery.viewTreeObserver)

    init {
        registeredTree.get()?.addOnPreDrawListener(this)
        battery.addOnAttachStateChangeListener(this)
    }

    fun canBind(): Boolean = scene.location.canBind(owner.config, isToAod())

    private fun isIslandScene(): Boolean =
        !isToAod() && (scene.location == BarLocation.PHONE || scene.location == BarLocation.LOCK)

    private fun refreshAnchor(): Boolean {
        if (!battery.isAttachedToWindow || !battery.isLaidOut) return hasAnchor
        val w = battery.width
        val h = battery.height
        if (!canRefreshAnchor(
                isShown = battery.isShown,
                visibility = battery.visibility,
                isAddBatteryIsland = islandField.flag(),
                scaleX = battery.scaleX,
                width = w,
                height = h,
                hasExistingAnchor = hasAnchor
            )
        ) {
            return hasAnchor
        }
        battery.getLocationOnScreen(screenLoc)
        // Strip transient IslandStretchAnimation translationX across ancestors (mirrors HyperOS's
        // getLocationInWindowWithoutTransform) so resting bounds stay stable during spring bounce.
        var sumTx = 0f
        var node: View? = battery
        while (node != null) {
            sumTx += node.translationX
            node = node.parent as? View
        }
        val baseLeft = (screenLoc[0] - sumTx).roundToInt()
        val top = screenLoc[1]
        if (baseLeft == 0 && top == 0 && w == 0 && h == 0) return hasAnchor
        val isRtl = battery.layoutDirection == View.LAYOUT_DIRECTION_RTL
        if (w > 0 && h > 0) {
            anchorEndX = if (!isRtl) baseLeft + w else baseLeft
            anchorTopY = top
            anchorBottomY = top + h
            hasAnchor = true
        } else if (h > 0 && (baseLeft > 0 || isRtl)) {
            // While collapsed to 0px width (activeFit.hidden), end-aligned battery keeps its anchor edge at baseLeft.
            anchorEndX = baseLeft
            anchorTopY = top
            anchorBottomY = top + h
            hasAnchor = true
        }
        return hasAnchor
    }

    // The Duo rim reaches the edge of its square. Reserve the missing half-gap on the
    // system-icon side only; the drawable stays anchored to the native battery end.
    private fun startInsetPx(config: CombinedStatusConfig, density: Float): Int =
        if (config.isDuo) (1.5f * density).roundToInt() else 0

    private fun updateFit(config: CombinedStatusConfig): Boolean {
        val density = battery.resources.displayMetrics.density
        if (owner.suppressIslandAvoidance || !config.avoidIsland || !owner.islandShowing ||
            !isIslandScene() || !refreshAnchor()
        ) return islandLayout.update(config, Int.MAX_VALUE, density)
        val isRtl = battery.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val rect = owner.islandRect
        val availablePx = computeRightAvailableWidthPx(
            islandShowing = owner.islandShowing,
            islandLeft = rect.left,
            islandTop = rect.top,
            islandRight = rect.right,
            islandBottom = rect.bottom,
            anchorEndX = anchorEndX,
            anchorTopY = anchorTopY,
            anchorBottomY = anchorBottomY,
            isRtl = isRtl,
            density = density
        )
        val netSlotW = if (config.style == CombinedStyle.IOS26) {
            CombinedStatusDrawable.ios26NetworkSlotWidth(config.active, owner.radio)
        } else {
            null
        }
        return islandLayout.update(
            config = config,
            availableWidthPx = availablePx,
            density = density,
            startInsetPx = startInsetPx(config, density),
            baseShowNetwork = config.showsNetworkSlot(owner.radio.wifi != null),
            networkSlotWidthOverride = netSlotW
        )
    }

    fun onNetworkSlotVisibilityChanged() {
        measuredDirty = true
        relayoutAttempts = 0
        if (battery.isAttachedToWindow) scheduleIslandLayout()
    }

    fun onOrderVisibilityChanged(visible: Boolean) {
        if (disposed || orderVisible == visible) return
        orderVisible = visible
        syncPhoneClock()
        updateSeconds()
        if (visible && battery.isShown) battery.invalidate()
    }

    fun needsClockUpdate(): Boolean = orderVisible && !activeFit.hidden &&
        renderedTime != owner.times.textFor(activeFit.effectiveConfig)

    // Unlike the phone clock handoff, ticks are useful only while the window is actually visible.
    fun needsSeconds(): Boolean = !disposed && owner.config.showSeconds && owner.isInteractive &&
        activeFit.needsSeconds(orderVisible) && !toAod && measuredForMerge && snapshot != null &&
        height > 0 && battery.width > 0 && battery.height > 0 && battery.windowVisibility == View.VISIBLE &&
        battery.isShown && hasVisibleAlpha()

    private fun updateSeconds() {
        val needed = needsSeconds()
        if (needed == requestedSeconds && (!needed || owner.times.second != null)) return
        requestedSeconds = needed
        owner.syncSeconds()
    }

    private fun scheduleIslandLayout() {
        if (islandLayoutPending || !battery.isAttachedToWindow) return
        islandLayoutPending = battery.post(requestIslandLayout)
    }

    private fun scheduleSettleRecovery() {
        if (!battery.isAttachedToWindow) return
        battery.removeCallbacks(settleRecoveryRunnable)
        battery.postDelayed(settleRecoveryRunnable, 380L)
    }

    fun onIslandUpdated() {
        val config = owner.config
        if (!config.enabled || !isIslandScene()) return
        val fitChanged = updateFit(config)
        if (fitChanged) updateSeconds()
        if (!owner.islandShowing) {
            relayoutAttempts = 0
            if (!battery.isShown && reconcileHiddenResources()) return
            if (scene.location == BarLocation.PHONE) syncPhoneClock()
            if (fitChanged || !overlayAdded || !masked ||
                shouldRequestRecoveryLayout(
                    enabled = scene.enabled(battery, config, isToAod()),
                    measuredForMerge = measuredForMerge,
                    activeFitHidden = activeFit.hidden,
                    batteryWidth = battery.width,
                    batteryHeight = battery.height,
                    cachedDrawHeight = height
                )
            ) {
                measuredDirty = true
                scheduleIslandLayout()
            }
            scheduleSettleRecovery()
            return
        }
        if (!fitChanged) return
        if (scene.location == BarLocation.PHONE) syncPhoneClock()
        scheduleIslandLayout()
    }

    fun onNativeChargeStateChanged() {
        measuredDirty = true
        relayoutAttempts = 0
        if (!battery.isAttachedToWindow || !battery.isShown) return
        val enabled = scene.enabled(battery, owner.config, isToAod())
        if (enabled && shouldRequestRecoveryLayout(
                enabled = true,
                measuredForMerge = measuredForMerge,
                activeFitHidden = activeFit.hidden,
                batteryWidth = battery.width,
                batteryHeight = battery.height,
                cachedDrawHeight = height
            )
        ) {
            scheduleIslandLayout()
        } else {
            battery.invalidate()
        }
    }

    fun onNativeBatteryIslandChanged() {
        val inBatteryIsland = islandField.flag()
        measuredDirty = true
        relayoutAttempts = 0
        if (inBatteryIsland) {
            // The native charging island can consume the whole 300 ms while the battery is hidden.
            enterAfterIsland = owner.config.isDuo && owner.isInteractive && isIslandScene()
            stopSweep()
            battery.removeCallbacks(settleRecoveryRunnable)
            if (scene.location == BarLocation.PHONE) syncPhoneClock()
            return
        }
        if (isIslandScene()) updateFit(owner.config)
        if (scene.location == BarLocation.PHONE) syncPhoneClock()
        scheduleIslandLayout()
        scheduleSettleRecovery()
    }

    fun afterMeasure(widthSpec: Int, heightSpec: Int) {
        // A parent-initiated measure can satisfy a pending island update before its post runs.
        if (islandLayoutPending) {
            battery.removeCallbacks(requestIslandLayout)
            islandLayoutPending = false
        }
        measuredForMerge = false
        val config = owner.config
        measuredDirty = true
        lastAllowed = scene.enabled(battery, config, isToAod())
        // INVISIBLE headers are measured before the pull-down or unlock animation;
        // becoming VISIBLE need not trigger another onMeasure.
        if (!lastAllowed) {
            // The original onMeasure has already restored the native dimensions.
            restore()
            islandLayout.update(config, Int.MAX_VALUE, battery.resources.displayMetrics.density)
            return
        }
        val density = battery.resources.displayMetrics.density
        val desired = (config.active.heightDp * density).roundToInt()
        val padding = battery.paddingLeft + battery.paddingRight
        islandLayout.measure(desired, View.resolveSize(desired, heightSpec), padding)
        updateFit(config)
        val limit = islandLayout.heightLimitPx
        val fit = activeFit
        if (fit.hidden) {
            height = 0
            val measuredHeight = View.resolveSize(maxOf(battery.measuredHeight, limit), heightSpec)
            owner.setSize(battery, 0, measuredHeight)
            measuredForMerge = true
            relayoutAttempts = 0
            return
        }
        val showNet = fit.effectiveConfig.showsNetworkSlot(owner.radio.wifi != null, fit.hideNetwork)
        val split = isSplitIos26Active(fit.effectiveConfig)
        val netSlotW = if (fit.effectiveConfig.style == CombinedStyle.IOS26 && showNet) {
            CombinedStatusDrawable.ios26NetworkSlotWidth(fit.effectiveConfig.active, owner.radio)
        } else {
            null
        }
        val effectiveAspect = if (split) {
            Ios26Metrics.batteryWidth(fit.effectiveConfig.active.batteryScale) / 100f
        } else {
            fit.effectiveConfig.aspect(showNetwork = showNet, networkSlotWidthOverride = netSlotW)
        }
        val rawWidth = (limit * effectiveAspect).roundToInt() + padding + startInsetPx(fit.effectiveConfig, density)
        val cappedWidth = if (fit.maxWidthPx != Int.MAX_VALUE) minOf(rawWidth, fit.maxWidthPx) else rawWidth
        val resolved = View.resolveSize(cappedWidth, widthSpec)
        val available = if (fit.maxWidthPx != Int.MAX_VALUE) minOf(resolved, fit.maxWidthPx) else resolved
        // Compact headers or Super Island constraints may cap the battery width. Fit the same drawing inside that slot.
        height = minOf(limit, ((available - padding).coerceAtLeast(0) / effectiveAspect).roundToInt())
        if (height <= 0) return
        val verticalExtent = (height * fit.effectiveConfig.maxVerticalScale).roundToInt()
        val measuredHeight = View.resolveSize(maxOf(battery.measuredHeight, verticalExtent), heightSpec)
        owner.setSize(battery, available, measuredHeight)
        measuredShowNetwork = showNet
        measuredNetSlotWidth = netSlotW ?: -1f
        measuredForMerge = true
        relayoutAttempts = 0
    }

    override fun onPreDraw(): Boolean {
        if (disposed) return true // listener snapshot may outlive removeOnPreDrawListener
        try {
            val phone = scene.location == BarLocation.PHONE
            if (!battery.isShown) {
                if (sweep != null) stopSweep()
                handleHiddenBattery(phone)
                return true
            }
            val now = SystemClock.uptimeMillis()
            // Only audit on an existing draw, never schedule a frame to check for ROM clip resets.
            val audit = !wasShown || measuredDirty || now >= nextAudit
            wasShown = true
            measuredDirty = false
            if (audit) nextAudit = now + 500L
            val nativeDirty = audit || battery.isDirty || (phone && alphaPositive != (battery.alpha > 0f))
            // A mirror can switch sides without a dirty battery or a new measure.
            if ((nativeDirty || scene.tracksMirrorSide(owner.config)) && !reconcileFrameState()) {
                return true
            }
            if (nativeDirty && !refreshNativeSnapshot(phone)) {
                return true
            }
            if (activeFit.hidden) {
                renderHiddenByIsland(phone, audit)
                return true
            }
            val state = snapshot ?: return true
            updateSeconds()
            val time = owner.times.textFor(activeFit.effectiveConfig)
            battery.getLocationOnScreen(screenLoc)
            val currentTint = tintCache.sample(
                nativeDirty || tintDirty || !overlayAdded, screenLoc[0], screenLoc[1],
                battery.width, battery.height, battery.alpha, owner.tint
            )
            val wantSplit = isSplitIos26Active(activeFit.effectiveConfig)
            val resourcesChanged = tintDirty || renderedConfig !== owner.config || renderedFit != activeFit ||
                renderedTint != currentTint || renderedTime != time || motionDirty ||
                renderedSplit != wantSplit || state.radio !== owner.radio
            tintDirty = false
            val returning = enterAfterIsland && !islandField.flag() && battery.alpha > 0f
            if (nativeDirty || resourcesChanged || !overlayAdded || returning) {
                render(state, currentTint, returning, time)
                if (phone) syncPhoneClock(true, state.battery)
            }
            if ((state.charging && activeFit.effectiveConfig.isDuo) || sweep != null) syncSweep(now, state)
            syncMasksIfNeeded(audit)
        } catch (error: Throwable) {
            owner.fail(battery, error)
        }
        return true
    }

    // An ancestor may hide first. Check ownership on every hidden frame, including the
    // transition from a temporarily INVISIBLE charging island to a permanently GONE battery.
    private fun reconcileHiddenResources(): Boolean {
        val visibility = battery.visibility
        val hasOverlay = overlayAdded || signalPartView != null || networkPartView != null
        val action = hiddenBatteryAction(
            visibility, masked, hasOverlay,
            isAddBatteryIsland = visibility == View.INVISIBLE && (masked || hasOverlay) && islandField.flag(),
            islandShowing = owner.islandShowing,
            activeFitHidden = activeFit.hidden
        )
        when (action) {
            HiddenBatteryAction.RESTORE -> restore()
            HiddenBatteryAction.CLEAR_OVERLAY -> clearOverlayAndSplits()
            HiddenBatteryAction.NONE -> Unit
        }
        return action == HiddenBatteryAction.RESTORE
    }

    private fun handleHiddenBattery(phone: Boolean) {
        reconcileHiddenResources()
        if (requestedSeconds) updateSeconds()
        if (phone && (wasShown || measuredDirty || selfVisible != (battery.visibility == View.VISIBLE) ||
                alphaPositive != (battery.alpha > 0f) || lastNativeDirty != battery.isDirty)
        ) {
            // The shade may hide an ancestor, not the battery itself. Never release the clock
            // based on ancestor visibility, and never render a hidden copy.
            syncPhoneClock()
            lastNativeDirty = battery.isDirty
            measuredDirty = false
        }
        wasShown = false
    }

    private fun reconcileFrameState(): Boolean {
        toAod = isToAod()
        val config = owner.config
        val onLock = scene.mirrorOnLock(battery, config, toAod)
        return when (val frame = scene.location.frame(config, toAod, onLock, lastAllowed)) {
            BarFrame.DETACH -> {
                owner.detach(battery)
                false
            }
            BarFrame.KEEP_NATIVE -> false
            BarFrame.RESTORE_NATIVE, BarFrame.REQUEST_MERGE -> {
                lastAllowed = frame == BarFrame.REQUEST_MERGE
                measuredForMerge = false
                measuredDirty = true
                relayoutAttempts = 0
                if (!lastAllowed) restore()
                battery.requestLayout()
                false
            }
            BarFrame.DRAW -> true
        }
    }

    private fun refreshNativeSnapshot(phone: Boolean): Boolean {
        if (owner.config.avoidIsland && isIslandScene() &&
            (owner.islandShowing || activeFit.isTrimmedFrom(owner.config))
        ) {
            if (updateFit(owner.config)) scheduleIslandLayout()
        }
        if (shouldRequestRecoveryLayout(
                enabled = true,
                measuredForMerge = measuredForMerge,
                activeFitHidden = activeFit.hidden,
                batteryWidth = battery.width,
                batteryHeight = battery.height,
                cachedDrawHeight = height
            ) && relayoutAttempts < MAX_RECOVERY_LAYOUTS
        ) {
            relayoutAttempts++
            clearOverlayAndSplits()
            scheduleIslandLayout()
            if (phone) syncPhoneClock(true, -1)
            return false
        }
        val level = if (measuredForMerge) level() else -1
        if (level !in 0..100 || battery.height <= 0 || (!activeFit.hidden && (battery.width <= 0 || height <= 0))) {
            restore()
            return false
        }
        val charging = chargingField.flag()
        val saving = savingField.flag()
        val old = snapshot
        if (old == null || old.battery != level || old.charging != charging || old.saver != saving ||
            old.radio !== owner.radio
        ) {
            snapshot = StatusSnapshot(level, charging, saving, owner.radio)
        }
        return true
    }

    private fun renderHiddenByIsland(phone: Boolean, audit: Boolean) {
        clearOverlayAndSplits()
        renderedFit = activeFit
        if (phone) {
            if (clockSuppressed) syncPhoneClock(true, -1)
            owner.report("已合并 · 超级岛避让暂隐")
        }
        syncMasksIfNeeded(audit)
    }

    private fun clearOverlayAndSplits() {
        stopSweep()
        if (requestedSeconds) updateSeconds()
        if (overlayAdded) {
            overlayAdded = false
            battery.overlay.remove(drawable)
        }
        removeSplitPartViews()
    }

    private fun syncMasksIfNeeded(audit: Boolean) {
        if (audit || clipped.size != battery.childCount) syncBatteryMasks()
        if (audit || slots.needsSync()) {
            slots.sync()
            masked = true
        }
    }

    fun onNativeTintChanged() {
        tintDirty = true
        if (battery.isAttachedToWindow && battery.isShown && battery.windowVisibility == View.VISIBLE) {
            battery.invalidate()
        }
    }

    private fun render(previous: StatusSnapshot, tint: Int, returning: Boolean, time: String) {
        val state = if (previous.radio === owner.radio) previous else previous.copy(radio = owner.radio)
        snapshot = state
        val fit = activeFit
        val config = fit.effectiveConfig
        if (returning || !config.isDuo) enterAfterIsland = false
        updateMotion(config.collapseTarget, if (config.isDuo) config.active.numbers else null,
            if (config.isDuo) state.radio.duoLink else null,
            if (config.isDuo) state.duoCharge(config.active) else null,
            styleChanged = renderedFit?.effectiveConfig?.style != config.style,
            enterCharge = returning && config.isDuo && state.charging && owner.isInteractive && !toAod)
        renderedConfig = owner.config
        renderedFit = fit
        renderedTime = time
        renderedTint = tint
        motionDirty = false
        val split = isSplitIos26Active(config)
        val targetMask = if (split) CombinedStatusDrawable.PART_BATTERY else CombinedStatusDrawable.PART_ALL
        val maskChanged = drawable.ios26PartMask != targetMask
        if (maskChanged) drawable.ios26PartMask = targetMask
        renderedSplit = split
        drawable.update(config, state, tint, renderedTime, collapse, fit.hideNetwork,
            numberReveal, fanReveal, hotspotReveal, chargeReveal, boltReveal)
        if (maskChanged) drawable.invalidateSelf()
        val showNet = config.showsNetworkSlot(state.radio.wifi != null, fit.hideNetwork)
        val netSlotW = if (config.style == CombinedStyle.IOS26 && showNet) {
            CombinedStatusDrawable.ios26NetworkSlotWidth(config.active, state.radio)
        } else {
            null
        }
        val netWidthChanged = netSlotW != null && (measuredNetSlotWidth < 0f || abs(measuredNetSlotWidth - netSlotW) > 0.5f)
        if (!split && config.style == CombinedStyle.IOS26 && (measuredShowNetwork != showNet || netWidthChanged)) {
            scheduleIslandLayout()
        }
        val availW = (battery.width - battery.paddingLeft - battery.paddingRight).coerceAtLeast(0)
        val drawH = height.coerceAtLeast(1)
        val aspect = if (split) {
            Ios26Metrics.batteryWidth(config.active.batteryScale) / 100f
        } else {
            config.aspect(showNetwork = showNet, networkSlotWidthOverride = netSlotW)
        }
        val drawW = minOf(availW, (drawH * aspect).roundToInt()).coerceAtLeast(0)
        val isRtl = battery.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val left = if (!isRtl) battery.width - battery.paddingRight - drawW else battery.paddingLeft
        val top = (battery.height - drawH) / 2
        drawable.setBounds(left, top, left + drawW, top + drawH)
        if (!overlayAdded) {
            battery.overlay.add(drawable)
            overlayAdded = true
        }
        if (split) {
            syncSplitPartViews(config, state, tint, showNet, drawH, top, drawW, fit.hideNetwork)
        } else {
            removeSplitPartViews()
        }
        if (scene.location == BarLocation.PHONE) {
            owner.report(
                if (fit.isTrimmedFrom(owner.config)) "已合并 · 状态栏电池位（避让超级岛）"
                else "已合并 · 状态栏电池位"
            )
        }
    }

    private fun syncBatteryMasks() {
        val iter = clipped.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.key.parent !== battery) {
                entry.value.restore()
                iter.remove()
            }
        }
        for (i in 0 until battery.childCount) {
            val child = battery.getChildAt(i)
            clipped.getOrPut(child) { IconMask(child) }.apply()
            masked = true
        }
    }

    fun syncPhoneClock() {
        if (scene.location != BarLocation.PHONE) return
        val enabled = owner.config.showTime && scene.enabled(battery, owner.config, isToAod())
        syncPhoneClock(enabled, if (enabled && measuredForMerge) level() else -1)
    }

    private fun syncPhoneClock(enabled: Boolean, level: Int) {
        selfVisible = battery.visibility == View.VISIBLE
        alphaPositive = battery.alpha > 0f
        val active = shouldSuppressPhoneClock(
            isPhoneLocation = true,
            sceneEnabled = enabled,
            showTime = owner.config.showTime,
            hasClockText = overlayAdded && drawable.drawsTime,
            measuredForMerge = measuredForMerge,
            hasValidLevel = level in 0..100,
            hasLayout = height > 0 && battery.width > 0 && battery.height > 0,
            orderVisible = orderVisible,
            batterySelfVisible = battery.visibility == View.VISIBLE,
            batteryAlpha = battery.alpha,
            hiddenByIsland = enabled && owner.config.showTime &&
                (islandField.flag() || activeFit.hidden || !activeFit.effectiveConfig.showTime)
        )
        if (active == clockSuppressed) return
        clockSuppressed = active
        owner.setPhoneClock(this, active)
    }

    private fun foreground(): Int {
        if (toAod) return Color.WHITE
        // Read this exact MiuiBatteryMeterView's own HyperOS dark/light tint first so
        // Home bar, Control Center, Notification Shade, FakeStatusIcons, and Lockscreen
        // each match their own sibling status icons immediately (even mid-fade or when
        // Home bar and Control Center have opposite backgrounds).
        readBatteryNativeTint()?.let { return it }
        val shared = owner.tint.takeIf { it != 0 }
        if (scene.location == BarLocation.PHONE && shared != null) return shared
        return textTint.sample(battery.parent as? View, header = scene.header) ?: shared ?: Color.WHITE
    }

    private fun readBatteryNativeTint(): Int? {
        val useTint = useTintField.flag()
        val darkState = darkField.intValue(0)
        val lightColor = lightColorField.intValue(0)
        val darkColor = darkColorField.intValue(0)
        val tintColor = tintColorField.intValue(0)
        val darkIntensity = darkIntensityField.floatValue(0f)
        val percentTextColor = percentViewField
            ?.let { runCatching { (it.get(battery) as? TextView)?.currentTextColor }.getOrNull() }
            ?: 0
        val areas = tintAreasField?.let { runCatching { it.get(battery) as? Collection<*> }.getOrNull() }
        val inDarkArea = if (areas == null || areas.isEmpty()) true else owner.isInDarkAreas(areas, battery)
        return resolveBatteryNativeTint(
            useTint = useTint,
            darkState = darkState,
            lightColor = lightColor,
            darkColor = darkColor,
            tintColor = tintColor,
            darkIntensity = darkIntensity,
            inDarkArea = inDarkArea,
            percentTextColor = percentTextColor
        )
    }

    private fun java.lang.reflect.Field?.intValue(default: Int): Int = try {
        this?.getInt(battery) ?: default
    } catch (_: Throwable) {
        default
    }

    private fun java.lang.reflect.Field?.floatValue(default: Float): Float = try {
        this?.getFloat(battery) ?: default
    } catch (_: Throwable) {
        default
    }

    private fun restore() {
        stopSweep()
        updateMotion(null)
        snapshot = null
        if (requestedSeconds) updateSeconds()
        renderedFit = null
        renderedTint = 0
        renderedSplit = false
        tintDirty = false
        removeSplitPartViews()
        if (drawable.ios26PartMask != CombinedStatusDrawable.PART_ALL) {
            drawable.ios26PartMask = CombinedStatusDrawable.PART_ALL
            drawable.invalidateSelf()
        }
        if (clockSuppressed) {
            clockSuppressed = false
            owner.setPhoneClock(this, false)
        }
        if (!overlayAdded && !masked) return
        textTint.reset()
        if (overlayAdded) {
            overlayAdded = false
            battery.overlay.remove(drawable)
        }
        masked = false
        clipped.values.forEach { it.restore() }
        clipped.clear()
        slots.restore()
    }

    private fun isSplitIos26Active(cfg: CombinedStatusConfig): Boolean =
        owner.ios26SplitEnabled && cfg.enabled && cfg.style == CombinedStyle.IOS26 && lastAllowed && !activeFit.hidden

    private fun syncSplitPartViews(
        config: CombinedStatusConfig,
        state: StatusSnapshot,
        tint: Int,
        showNet: Boolean,
        drawH: Int,
        drawTop: Int,
        drawW: Int,
        hideNetwork: Boolean
    ) {
        val parent = battery.parent as? ViewGroup ?: return
        val batH = battery.height.coerceAtLeast(drawH)
        val batTop = battery.top
        val showSig = config.active.sim != SimMode.NONE
        val sigW = if (showSig) {
            (drawH * Ios26Metrics.signalWidth(config.active.signalScale) / 100f).roundToInt().coerceAtLeast(1)
        } else {
            0
        }
        val netW = if (showNet) {
            (drawH * CombinedStatusDrawable.ios26NetworkSlotWidth(config.active, state.radio) / 100f)
                .roundToInt()
                .coerceAtLeast(1)
        } else {
            0
        }
        signalPartView = updateSplitPartView(
            existing = signalPartView,
            parent = parent,
            mask = CombinedStatusDrawable.PART_SIGNAL,
            visible = showSig && sigW > 0,
            partW = sigW,
            batTop = batTop,
            batH = batH,
            drawTop = drawTop,
            drawH = drawH,
            config = config,
            state = state,
            tint = tint,
            hideNetwork = hideNetwork
        )
        networkPartView = updateSplitPartView(
            existing = networkPartView,
            parent = parent,
            mask = CombinedStatusDrawable.PART_NETWORK,
            visible = showNet && netW > 0,
            partW = netW,
            batTop = batTop,
            batH = batH,
            drawTop = drawTop,
            drawH = drawH,
            config = config,
            state = state,
            tint = tint,
            hideNetwork = hideNetwork
        )
        val isWifi = state.radio.wifi != null
        val sig = (sigW.toLong() and 0xFFFFL) or
            ((netW.toLong() and 0xFFFFL) shl 16) or
            ((drawW.toLong() and 0xFFFFL) shl 32) or
            ((drawH.toLong() and 0x7FFFL) shl 48) or
            (if (isWifi) 1L shl 63 else 0L)
        if (sig != lastSplitSig) {
            lastSplitSig = sig
            owner.onSplitPartsUpdated?.invoke()
        }
    }

    private fun updateSplitPartView(
        existing: Ios26PartView?,
        parent: ViewGroup,
        mask: Int,
        visible: Boolean,
        partW: Int,
        batTop: Int,
        batH: Int,
        drawTop: Int,
        drawH: Int,
        config: CombinedStatusConfig,
        state: StatusSnapshot,
        tint: Int,
        hideNetwork: Boolean
    ): Ios26PartView? {
        if (!visible) {
            existing?.let {
                if (it.visibility != View.GONE) it.visibility = View.GONE
            }
            return existing
        }
        var created = false
        val view = existing ?: Ios26PartView(battery.context, mask).also { created = true }
        if (view.parent !== parent) {
            (view.parent as? ViewGroup)?.removeView(view)
            parent.addView(view, ViewGroup.LayoutParams(partW, batH))
        } else {
            // The next parent measure must not restore the previous 5G / Wi-Fi width.
            val lp = view.layoutParams
            if (lp.width != partW || lp.height != batH) {
                lp.width = partW
                lp.height = batH
                view.layoutParams = lp
            }
        }
        if (view.visibility != View.VISIBLE) view.visibility = View.VISIBLE
        if (view.alpha != battery.alpha) view.alpha = battery.alpha
        val curLeft = if (created) battery.left else view.left
        if (created || view.width != partW || view.height != batH || view.top != batTop) {
            view.measure(
                View.MeasureSpec.makeMeasureSpec(partW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(batH, View.MeasureSpec.EXACTLY)
            )
            view.layout(curLeft, batTop, curLeft + partW, batTop + batH)
        }
        view.partDrawable.update(config, state, tint, "", 0f, hideNetwork)
        view.partDrawable.setBounds(0, drawTop, partW, drawTop + drawH)
        view.invalidate()
        return view
    }

    private fun removeSplitPartViews() {
        signalPartView?.let {
            (it.parent as? ViewGroup)?.removeView(it)
            signalPartView = null
        }
        networkPartView?.let {
            (it.parent as? ViewGroup)?.removeView(it)
            networkPartView = null
        }
        lastSplitSig = Long.MIN_VALUE
    }

    fun getSplitParts(): Ios26SplitParts? {
        if (disposed || !overlayAdded || drawable.ios26PartMask != CombinedStatusDrawable.PART_BATTERY) return null
        val cfg = activeFit.effectiveConfig
        if (!isSplitIos26Active(cfg)) return null
        val drawH = height
        if (drawH <= 0 || battery.width <= 0) return null
        val batW = (drawH * Ios26Metrics.batteryWidth(cfg.active.batteryScale) / 100f).roundToInt().coerceAtLeast(1)
        val gapPx = (drawH * Ios26Metrics.GAP * (cfg.active.iconGap / 100f) / 100f).roundToInt().coerceAtLeast(1)
        val parent = battery.parent
        val sig = signalPartView?.takeIf { it.visibility == View.VISIBLE && it.width > 0 && it.parent === parent }
        val net = networkPartView?.takeIf { it.visibility == View.VISIBLE && it.width > 0 && it.parent === parent }
        val isWifi = (snapshot?.radio ?: owner.radio).wifi != null
        return Ios26SplitParts(sig, net, isWifi, battery, batW, gapPx)
    }

    fun onSplitModeChanged() {
        if (disposed) return
        val wantSplit = isSplitIos26Active(owner.config)
        measuredDirty = true
        renderedFit = null
        renderedSplit = false
        if (!wantSplit) {
            removeSplitPartViews()
            if (drawable.ios26PartMask != CombinedStatusDrawable.PART_ALL) {
                drawable.ios26PartMask = CombinedStatusDrawable.PART_ALL
                drawable.invalidateSelf()
            }
        } else {
            lastSplitSig = Long.MIN_VALUE
        }
        if (battery.isAttachedToWindow) scheduleIslandLayout()
    }

    fun collectNativeNetworkLabels(target: MutableMap<Int, String>) {
        if (!disposed) slots.collectCurrentLabels(target)
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        battery.removeCallbacks(requestIslandLayout)
        battery.removeCallbacks(settleRecoveryRunnable)
        islandLayoutPending = false
        relayoutAttempts = 0
        battery.removeOnAttachStateChangeListener(this)
        removeFromRegisteredTree(registeredTree, { battery.viewTreeObserver }, { it.isAlive }) {
            it.removeOnPreDrawListener(this)
        }
        registeredTree.clear()
        restore()
        slots.restore()
        battery.requestLayout()
    }

    override fun onViewAttachedToWindow(v: View) = Unit
    override fun onViewDetachedFromWindow(v: View) = owner.detach(battery)

    companion object {
        internal const val MAX_RECOVERY_LAYOUTS = 4
    }
}

private class Ios26PartView(context: Context, mask: Int) : View(context) {
    val partDrawable = CombinedStatusDrawable().apply {
        ios26PartMask = mask
    }

    init {
        tag = IOS26_PART_VIEW_TAG
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        partDrawable.draw(canvas)
    }
}

/**
 * Only refresh the resting right-edge anchor when MiuiBatteryMeterView is visible at full scale
 * and not hidden/shrunk by HyperOS 4's Charging Super Island animation (`mIsAddBatteryIsland`).
 */
internal fun canRefreshAnchor(
    isShown: Boolean,
    visibility: Int,
    isAddBatteryIsland: Boolean,
    scaleX: Float,
    width: Int,
    height: Int,
    hasExistingAnchor: Boolean
): Boolean {
    if (!isShown || visibility != View.VISIBLE || isAddBatteryIsland) return false
    if (abs(scaleX - 1f) > 0.01f) return false
    if (width > 0 && height > 0) return true
    return !hasExistingAnchor && height > 0
}

/**
 * Keeps network slot masks intact while HyperOS 4's transient Charging Super Island temporarily
 * sets MiuiBatteryMeterView to View.INVISIBLE, preventing default Wi-Fi/signal icons from flashing
 * back during the charging island. Falls back to normal restore if battery is hidden outside an
 * active island (e.g. privacy block or GONE).
 */
internal fun shouldPreserveMasksWhileHidden(
    batteryVisibility: Int,
    isAddBatteryIsland: Boolean,
    islandShowing: Boolean,
    activeFitHidden: Boolean
): Boolean = batteryVisibility == View.INVISIBLE &&
    isAddBatteryIsland &&
    (islandShowing || activeFitHidden)

internal enum class HiddenBatteryAction { NONE, CLEAR_OVERLAY, RESTORE }

internal fun hiddenBatteryAction(
    batteryVisibility: Int,
    masked: Boolean,
    hasOverlay: Boolean,
    isAddBatteryIsland: Boolean,
    islandShowing: Boolean,
    activeFitHidden: Boolean
): HiddenBatteryAction = when {
    batteryVisibility == View.VISIBLE || (!masked && !hasOverlay) -> HiddenBatteryAction.NONE
    !shouldPreserveMasksWhileHidden(batteryVisibility, isAddBatteryIsland, islandShowing, activeFitHidden) ->
        HiddenBatteryAction.RESTORE
    hasOverlay -> HiddenBatteryAction.CLEAR_OVERLAY
    else -> HiddenBatteryAction.NONE
}

/**
 * Detects stale post-island/post-charging layout state (e.g. battery returned from INVISIBLE or
 * activeFit.hidden with width == 0, draw height == 0, or measuredForMerge == false) so BatteryHost
 * requests a fresh measure pass instead of silently calling restore() and getting stuck on defaults.
 */
internal fun shouldRequestRecoveryLayout(
    enabled: Boolean,
    measuredForMerge: Boolean,
    activeFitHidden: Boolean,
    batteryWidth: Int,
    batteryHeight: Int,
    cachedDrawHeight: Int
): Boolean {
    if (!enabled) return false
    if (!measuredForMerge) return true
    if (!activeFitHidden && (batteryWidth <= 0 || cachedDrawHeight <= 0 || batteryHeight <= 0)) return true
    return false
}

/**
 * Decides whether a phone-bar capsule is actively replacing the left status bar clock.
 *
 * Intentionally ignores ancestor visibility (`View.isShown`) so pulling down the notification
 * shade or control center (which hides/fades the whole status bar or right container) never
 * releases the left clock mid-transition and causes it to flash or jump.
 */
internal fun shouldSuppressPhoneClock(
    isPhoneLocation: Boolean,
    sceneEnabled: Boolean,
    showTime: Boolean,
    hasClockText: Boolean,
    measuredForMerge: Boolean,
    hasValidLevel: Boolean,
    hasLayout: Boolean,
    batterySelfVisible: Boolean,
    batteryAlpha: Float,
    hiddenByIsland: Boolean,
    orderVisible: Boolean = true
): Boolean = isPhoneLocation &&
    sceneEnabled &&
    showTime &&
    hasClockText &&
    measuredForMerge &&
    hasValidLevel &&
    hasLayout &&
    orderVisible &&
    batterySelfVisible &&
    batteryAlpha > 0f &&
    !hiddenByIsland

/** Detached views may already expose a new, unrelated floating observer. */
internal inline fun <T : Any> removeFromRegisteredTree(
    original: WeakReference<T>, current: () -> T, alive: (T) -> Boolean, remove: (T) -> Unit
) {
    val tree = original.get()?.takeIf(alive) ?: current().takeIf(alive) ?: return
    remove(tree)
}
