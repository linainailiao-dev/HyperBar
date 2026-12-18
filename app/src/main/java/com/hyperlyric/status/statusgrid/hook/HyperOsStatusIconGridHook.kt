package com.hyperlyric.status.statusgrid.hook

import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ImageView
import com.hyperlyric.status.common.hook.HookBridge
import com.hyperlyric.status.common.systemui.IconClipMask
import com.hyperlyric.status.statusgrid.model.StatusIconFilter
import com.hyperlyric.status.statusgrid.model.StatusIconGridConfig
import com.hyperlyric.status.statusgrid.renderer.StatusIconGridDrawable
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

/**
 * Boot-safe HyperOS 4 right-side 2x2 ("four-in-one") system status icon grouper.
 *
 * Design guarantees:
 * - Stage 2 (post-unlock only): hooks MiuiStatusIconContainer.onMeasure & onLayout, scoped strictly
 *   to MiuiPhoneStatusBarView's home status bar (leaves Lockscreen, AOD, and Control Center untouched).
 * - Renders via MiuiStatusIconContainer.overlay (zero foreign child Views, never breaks SystemUI's
 *   StatusIconDisplayable casts or Folme xTranslation animations).
 * - Strictly disjoint from CombinedStatusHook's NetworkSlots: never touches wifi / mobile / network_speed.
 * - Reuses HyperOsStatusBarHook's live Super Island updates for automatic right-side avoidance.
 */
class HyperOsStatusIconGridHook(
    private val classLoader: ClassLoader,
    private val onStateChanged: () -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile var hooked: Boolean = false; private set
    @Volatile var attached: Boolean = false; private set
    @Volatile var debugInfo: String = "未启用"; private set

    private var config: StatusIconGridConfig = StatusIconGridConfig()
    private var lastTintColor: Int = Color.WHITE
    private var islandShowing: Boolean = false
    private val islandRect = Rect()
    private var screenInteractive: Boolean = true
    private var lastReportedSummary: String = ""

    private var statusBarRef: WeakReference<ViewGroup>? = null
    private var containerRef: WeakReference<ViewGroup>? = null
    private var drawable: StatusIconGridDrawable? = null
    private var overlayAdded: Boolean = false

    private val ownedSlots = mutableSetOf<String>()
    private val masks = mutableMapOf<View, IconClipMask>()
    private var lastIgnoredSize: Int = -1
    private var lastNativeContentW: Int = 0
    private var lastPlan: StatusIconGridPlan = StatusIconGridPlan()
    private var lastIcons: List<StatusIconGridDrawable.IconItem> = emptyList()
    private var lastAuditMs: Long = 0L
    private var relayoutPosted: Boolean = false
    private var restorePosted: Boolean = false
    private val screenLoc = IntArray(2)

    private val setMeasured by lazy {
        HookBridge.findMethodOrNull(View::class.java, "setMeasuredDimension", Integer.TYPE, Integer.TYPE)
    }

    private val relayoutRunnable = Runnable {
        relayoutPosted = false
        val c = containerRef?.get() ?: return@Runnable
        if (c.isAttachedToWindow) {
            c.requestLayout()
            c.invalidate()
        }
    }

    private val restoreRunnable = Runnable {
        restorePosted = false
        if (!screenInteractive || !config.enabled) return@Runnable
        val bar = statusBarRef?.get() ?: return@Runnable
        if (bar.isAttachedToWindow) attachToStatusBar(bar)
    }

    private val delayedTintRefreshRunnable = Runnable {
        if (!config.enabled || !screenInteractive) return@Runnable
        val c = containerRef?.get() ?: return@Runnable
        if (!c.isAttachedToWindow) return@Runnable
        refreshFromContainer(c, forceInvalidate = true)
    }

    private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
        val c = containerRef?.get() ?: return@OnPreDrawListener true
        if (!config.enabled || !screenInteractive || !c.isShown) return@OnPreDrawListener true
        val now = SystemClock.uptimeMillis()
        val needsAudit = now - lastAuditMs >= 500L || ignoredListChanged(c)
        if (needsAudit) {
            lastAuditMs = now
            refreshFromContainer(c, forceInvalidate = false)
        } else if (overlayAdded) {
            positionOverlay(c)
        }
        true
    }

    private val attachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) {
            if (v === containerRef?.get()) {
                detachCurrentContainer(restoreIcons = false)
                attached = false
                if (config.enabled) requestRefresh()
            }
        }
    }

    private val hooks = HookBridge.Hooks()
    internal val needsInstallRetry: Boolean get() = config.enabled && !hooked

    private inline fun runOnMain(crossinline block: () -> Unit) {
        if (Looper.myLooper() === Looper.getMainLooper()) block() else mainHandler.post { block() }
    }

    /** Stage 2: install minimal hooks strictly AFTER boot completes & user unlocks. */
    fun activateAfterUnlock() {
        if (hooked) return
        val cls = HookBridge.findClassOrNull(
            "com.android.systemui.statusbar.views.MiuiStatusIconContainer",
            classLoader
        ) ?: return
        val measureMethod = HookBridge.findMethodOrNull(cls, "onMeasure", Integer.TYPE, Integer.TYPE) ?: return
        if (measureMethod.declaringClass != cls || setMeasured == null) return

        try {
            hooked = hooks.installChecked {
                val okMeasure = HookBridge.hookAfter(cls, "onMeasure", Integer.TYPE, Integer.TYPE) { target, args ->
                    val container = target as? ViewGroup ?: return@hookAfter
                    if (!config.enabled || container !== containerRef?.get() || !container.isAttachedToWindow) return@hookAfter
                    try {
                        afterMeasure(container, args[0] as Int, args[1] as Int)
                    } catch (t: Throwable) {
                        HookBridge.logError("StatusIconGrid afterMeasure", t)
                    }
                }
                if (!okMeasure) return@installChecked false
                HookBridge.hookAfter(
                    cls,
                    "onLayout",
                    Boolean::class.javaPrimitiveType!!,
                    Integer.TYPE,
                    Integer.TYPE,
                    Integer.TYPE,
                    Integer.TYPE
                ) { target, _ ->
                    val container = target as? ViewGroup ?: return@hookAfter
                    if (!config.enabled || container !== containerRef?.get() || !container.isAttachedToWindow) return@hookAfter
                    try {
                        if (overlayAdded) positionOverlay(container)
                    } catch (_: Throwable) {
                    }
                }
                true
            }
            if (hooked) {
                HookBridge.log("Stage 2 hooked MiuiStatusIconContainer for right-side 2x2 status icon grid")
            }
        } catch (t: Throwable) {
            hooked = false
            HookBridge.logError("HyperOsStatusIconGridHook.activateAfterUnlock", t)
        }
    }

    fun attachToStatusBar(statusBar: ViewGroup) {
        runOnMain {
            statusBarRef = WeakReference(statusBar)
            val target = findPhoneStatusIconContainer(statusBar)
            if (target == null) {
                attached = false
                updateDebugSummary("未找到状态栏系统图标容器")
                return@runOnMain
            }
            val current = containerRef?.get()
            if (current === target && target.isAttachedToWindow) {
                attached = true
                if (config.enabled) {
                    refreshFromContainer(target, forceInvalidate = false)
                    scheduleRelayout(target)
                }
                return@runOnMain
            }
            detachCurrentContainer(restoreIcons = true)
            containerRef = WeakReference(target)
            drawable = StatusIconGridDrawable(target.resources.displayMetrics.density)
            target.addOnAttachStateChangeListener(attachListener)
            target.viewTreeObserver.addOnPreDrawListener(preDrawListener)
            attached = true
            if (config.enabled) {
                refreshFromContainer(target, forceInvalidate = false)
                scheduleRelayout(target)
            } else {
                updateDebugSummary("已关闭（系统原生平铺）")
            }
        }
    }

    fun setScreenInteractive(interactive: Boolean) {
        screenInteractive = interactive
        if (interactive) {
            requestRefresh()
        } else {
            mainHandler.removeCallbacks(restoreRunnable)
            mainHandler.removeCallbacks(delayedTintRefreshRunnable)
            restorePosted = false
        }
    }

    fun requestRefresh() {
        if (config.enabled && screenInteractive && !restorePosted && statusBarRef?.get() != null) {
            restorePosted = mainHandler.post(restoreRunnable)
        }
    }

    fun updateConfig(newConfig: StatusIconGridConfig) {
        runOnMain {
            val enabling = !config.enabled && newConfig.enabled
            config = newConfig
            val c = containerRef?.get()
            if (!config.enabled) {
                mainHandler.removeCallbacks(delayedTintRefreshRunnable)
                mainHandler.removeCallbacks(relayoutRunnable)
                relayoutPosted = false
                if (c != null) restoreNativeIcons(c)
                hooks.clear()
                hooked = false
                updateDebugSummary("已关闭（系统原生平铺）")
                onStateChanged()
                return@runOnMain
            }
            if (enabling && (c == null || !c.isAttachedToWindow)) {
                requestRefresh()
            }
            if (c != null && c.isAttachedToWindow) {
                refreshFromContainer(c, forceInvalidate = true)
                scheduleRelayout(c)
            }
            onStateChanged()
        }
    }

    fun onTintChanged(color: Int) {
        if (color == 0) return
        runOnMain {
            if (color == lastTintColor) return@runOnMain
            lastTintColor = color
            val c = containerRef?.get()
            if (config.enabled && screenInteractive && c != null && c.isAttachedToWindow) {
                drawable?.update(lastIcons, config, lastPlan, lastTintColor)
                if (overlayAdded) c.invalidate()
                mainHandler.removeCallbacks(delayedTintRefreshRunnable)
                mainHandler.postDelayed(delayedTintRefreshRunnable, 60L)
            }
        }
    }

    fun onIslandUpdated(showing: Boolean, rect: Rect) {
        runOnMain {
            if (islandShowing == showing && islandRect == rect) return@runOnMain
            islandShowing = showing
            islandRect.set(rect)
            val c = containerRef?.get() ?: return@runOnMain
            if (config.enabled && config.avoidIsland && c.isAttachedToWindow) {
                scheduleRelayout(c)
            }
        }
    }

    private fun afterMeasure(container: ViewGroup, widthSpec: Int, heightSpec: Int) {
        val collected = collectGroupableIcons(container)
        val slotsMutated = syncOwnedSlotsAndMasks(container, collected.views, collected.slots)
        lastIcons = collected.items

        val density = container.resources.displayMetrics.density
        val nativeContentW = computeNativeContentWidth(container, widthSpec, collected.views)
        lastNativeContentW = nativeContentW

        if (collected.items.isEmpty()) {
            lastPlan = StatusIconGridPlan()
            removeOverlay(container)
            updateDebugSummary("已接管 · 当前无系统状态图标")
            if (slotsMutated) scheduleRelayout(container)
            return
        }

        val padH = container.paddingLeft + container.paddingRight
        val trailingGapPx = resolveTrailingGapPx(container, nativeContentW, density)
        val widthMode = View.MeasureSpec.getMode(widthSpec)
        val specSize = View.MeasureSpec.getSize(widthSpec)
        var budgetPx = if (widthMode == View.MeasureSpec.AT_MOST || widthMode == View.MeasureSpec.EXACTLY) {
            (specSize - padH - nativeContentW - trailingGapPx).coerceAtLeast(0)
        } else {
            Int.MAX_VALUE
        }

        if (config.avoidIsland && islandShowing && islandRect.right > islandRect.left) {
            val islandBudget = computeIslandBudgetPx(container, nativeContentW, trailingGapPx, density)
            budgetPx = minOf(budgetPx, islandBudget)
        }

        val plan = computeStatusIconGridPlan(
            iconCount = collected.items.size,
            config = config,
            maxAvailableWidthPx = budgetPx,
            density = density
        )
        lastPlan = plan

        val d = drawable ?: StatusIconGridDrawable(density).also { drawable = it }
        d.update(collected.items, config, plan, lastTintColor)

        if (plan.totalWidthPx <= 0) {
            removeOverlay(container)
            updateDebugSummary("已接管 · ${collected.items.size}个图标（超级岛避让暂隐）")
            if (slotsMutated) scheduleRelayout(container)
            return
        }

        val desiredW = padH + nativeContentW + plan.totalWidthPx + trailingGapPx
        val finalW = View.resolveSize(maxOf(container.measuredWidth, desiredW), widthSpec)
        val finalH = View.resolveSize(maxOf(container.measuredHeight, plan.contentHeightPx), heightSpec)
        setMeasured?.invoke(container, finalW, finalH)

        if (!overlayAdded) {
            container.overlay.add(d)
            overlayAdded = true
        }
        updateDebugSummary(buildSummary(collected.items.size, plan))
        if (slotsMutated) scheduleRelayout(container)
    }

    private fun refreshFromContainer(container: ViewGroup, forceInvalidate: Boolean) {
        if (!config.enabled) return
        val collected = collectGroupableIcons(container)
        val slotsMutated = syncOwnedSlotsAndMasks(container, collected.views, collected.slots)
        val countChanged = collected.items.size != lastIcons.size
        lastIcons = collected.items

        val d = drawable
        val changed = d?.update(collected.items, config, lastPlan, lastTintColor) == true
        if (slotsMutated || countChanged) {
            scheduleRelayout(container)
        } else if (overlayAdded) {
            positionOverlay(container)
            if (changed || forceInvalidate) container.invalidate()
        }
    }

    private fun positionOverlay(container: ViewGroup) {
        val d = drawable ?: return
        val plan = lastPlan
        if (plan.totalWidthPx <= 0 || lastIcons.isEmpty() || container.width <= 0 || container.height <= 0) {
            removeOverlay(container)
            return
        }
        val density = container.resources.displayMetrics.density
        val trailingGapPx = resolveTrailingGapPx(container, lastNativeContentW, density)
        val isRtl = container.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val drawW = minOf(plan.totalWidthPx, (container.width - container.paddingLeft - container.paddingRight).coerceAtLeast(0))
        val drawH = minOf(plan.contentHeightPx, container.height)
        val left = if (!isRtl) {
            (container.width - container.paddingRight - lastNativeContentW - trailingGapPx - drawW)
                .coerceAtLeast(container.paddingLeft)
        } else {
            (container.paddingLeft + lastNativeContentW + trailingGapPx)
                .coerceAtMost(container.width - container.paddingRight - drawW)
        }
        val top = ((container.height - drawH) / 2).coerceAtLeast(0)
        d.setBounds(left, top, left + drawW, top + drawH)
    }

    private fun resolveTrailingGapPx(container: ViewGroup, nativeContentW: Int, density: Float): Int {
        if (nativeContentW <= 0) return 0
        val spacing = HookBridge.getIntField(container, "iconSpacing", 0)
        return if (spacing > 0) {
            spacing.coerceIn((2f * density).roundToInt(), (6f * density).roundToInt())
        } else {
            (4f * density).roundToInt()
        }
    }

    private fun computeIslandBudgetPx(
        container: ViewGroup,
        nativeContentW: Int,
        trailingGapPx: Int,
        density: Float
    ): Int {
        if (!container.isLaidOut || container.width <= 0 || container.height <= 0) return Int.MAX_VALUE
        container.getLocationOnScreen(screenLoc)
        var sumTx = 0f
        var node: View? = container
        while (node != null) {
            sumTx += node.translationX
            node = node.parent as? View
        }
        val baseLeft = (screenLoc[0] - sumTx).roundToInt()
        val top = screenLoc[1]
        if (baseLeft == 0 && top == 0) return Int.MAX_VALUE
        val isRtl = container.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val gridEndScreenX = if (!isRtl) {
            baseLeft + container.width - container.paddingRight - nativeContentW - trailingGapPx
        } else {
            baseLeft + container.paddingLeft + nativeContentW + trailingGapPx
        }
        return computeStatusGridAvailableWidthPx(
            islandShowing = islandShowing,
            islandLeft = islandRect.left,
            islandTop = islandRect.top,
            islandRight = islandRect.right,
            islandBottom = islandRect.bottom,
            gridEndScreenX = gridEndScreenX,
            barTopY = top,
            barBottomY = top + container.height,
            isRtl = isRtl,
            density = density
        )
    }

    private fun computeNativeContentWidth(
        container: ViewGroup,
        widthSpec: Int,
        groupedViews: Set<View>
    ): Int {
        val measureViews = HookBridge.getObjectFieldOrNull(container, "measureViews") as? List<*>
        if (measureViews != null) {
            var hasGrouped = false
            var sum = 0
            var count = 0
            for (v in measureViews) {
                val view = v as? View ?: continue
                if (view in groupedViews) {
                    hasGrouped = true
                    continue
                }
                sum += view.measuredWidth
                count++
            }
            if (count == 0) return 0
            if (hasGrouped) {
                val spacing = HookBridge.getIntField(container, "iconSpacing", 0).coerceAtLeast(0)
                return (sum + spacing * (count - 1)).coerceAtLeast(0)
            }
        }
        val mode = View.MeasureSpec.getMode(widthSpec)
        if (mode != View.MeasureSpec.EXACTLY) {
            return (container.measuredWidth - container.paddingLeft - container.paddingRight).coerceAtLeast(0)
        }
        val realW = runCatching { HookBridge.callMethod(container, "getRealIconWidth") as? Int }.getOrNull()
        if (realW != null && realW >= 0) return realW
        if (measureViews != null) {
            val spacing = HookBridge.getIntField(container, "iconSpacing", 0).coerceAtLeast(0)
            var sum = 0
            var count = 0
            for (v in measureViews) {
                val view = v as? View ?: continue
                if (view in groupedViews) continue
                sum += view.measuredWidth
                count++
            }
            if (count > 1) sum += spacing * (count - 1)
            return sum.coerceAtLeast(0)
        }
        return 0
    }

    private data class CollectedIcons(
        val items: List<StatusIconGridDrawable.IconItem>,
        val views: Set<View>,
        val slots: Set<String>
    )

    private fun collectGroupableIcons(container: ViewGroup): CollectedIcons {
        val items = ArrayList<StatusIconGridDrawable.IconItem>(container.childCount)
        val views = LinkedHashSet<View>(container.childCount)
        val slots = LinkedHashSet<String>(container.childCount)
        val ignored = ignoredSlotsOf(container)

        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i) ?: continue
            val slot = readSlot(child)
            // Never pick up slots explicitly hidden by SystemUI or another subsystem.
            if (slot != null && ignored != null && slot in ignored && slot !in ownedSlots) {
                continue
            }
            val isSignal = readBooleanMethod(child, "isSignalView", false)
            val isVisible = readBooleanMethod(child, "isIconVisible", child.visibility == View.VISIBLE)
            val isBlocked = readBooleanMethod(child, "isIconBlocked", false)
            if (!StatusIconFilter.shouldGroupStatusIcon(
                    slot = slot,
                    simpleClassName = child.javaClass.simpleName,
                    isSignalView = isSignal,
                    isIconVisible = isVisible,
                    isIconBlocked = isBlocked
                )
            ) {
                continue
            }

            val iv = resolveIconImageView(child) ?: continue
            val d = iv.drawable ?: continue
            val filter = iv.colorFilter ?: d.colorFilter
            val tintList = iv.imageTintList

            items.add(
                StatusIconGridDrawable.IconItem(
                    slot = slot ?: child.javaClass.simpleName,
                    drawable = d,
                    colorFilter = filter,
                    tintList = tintList,
                    isMonochrome = true
                )
            )
            views.add(child)
            if (!slot.isNullOrBlank()) slots.add(slot)
        }
        return CollectedIcons(items, views, slots)
    }

    @Suppress("UNCHECKED_CAST")
    private fun ignoredSlotsOf(container: ViewGroup): MutableList<String>? =
        HookBridge.getObjectFieldOrNull(container, "ignoredSlots") as? MutableList<String>

    private fun ignoredListChanged(container: ViewGroup): Boolean {
        val filter = ignoredSlotsOf(container) ?: return false
        return filter.size != lastIgnoredSize || !filter.containsAll(ownedSlots)
    }

    private fun syncOwnedSlotsAndMasks(
        container: ViewGroup,
        selectedViews: Set<View>,
        selectedSlots: Set<String>
    ): Boolean {
        // Restore masks on views no longer grouped or detached.
        val iter = masks.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.key !in selectedViews || entry.key.parent !== container) {
                entry.value.restore()
                iter.remove()
            }
        }
        for (v in selectedViews) {
            masks.getOrPut(v) { IconClipMask(v) }.apply()
        }

        val filter = ignoredSlotsOf(container) ?: return false
        var dirty = false
        for (slot in ownedSlots.toList()) {
            if (slot !in selectedSlots) {
                if (filter.remove(slot)) dirty = true
                ownedSlots.remove(slot)
            }
        }
        for (slot in selectedSlots) {
            if (slot !in filter) {
                filter.add(slot)
                ownedSlots.add(slot)
                dirty = true
            } else if (slot !in ownedSlots) {
                // Only take ownership of non-excluded slots if we added them ourselves.
                // Never claim slots added by SystemUI or CombinedStatusHook.
            }
        }
        lastIgnoredSize = filter.size
        return dirty
    }

    private fun removeOverlay(container: ViewGroup) {
        val d = drawable
        if (overlayAdded && d != null) {
            container.overlay.remove(d)
            overlayAdded = false
        }
    }

    private fun restoreNativeIcons(container: ViewGroup) {
        val hadOverlay = overlayAdded
        val hadMasks = masks.isNotEmpty()
        removeOverlay(container)
        masks.values.forEach { it.restore() }
        masks.clear()
        val filter = ignoredSlotsOf(container)
        val removed = if (ownedSlots.isNotEmpty() && filter != null) filter.removeAll(ownedSlots) else false
        ownedSlots.clear()
        lastIgnoredSize = filter?.size ?: -1
        lastIcons = emptyList()
        lastPlan = StatusIconGridPlan()
        if ((removed || hadOverlay || hadMasks) && container.isAttachedToWindow) {
            container.requestLayout()
            container.invalidate()
        }
    }

    private fun detachCurrentContainer(restoreIcons: Boolean) {
        val prev = containerRef?.get()
        if (prev != null) {
            prev.removeOnAttachStateChangeListener(attachListener)
            val tree = prev.viewTreeObserver
            if (tree.isAlive) tree.removeOnPreDrawListener(preDrawListener)
            if (restoreIcons) restoreNativeIcons(prev) else {
                removeOverlay(prev)
                masks.clear()
                ownedSlots.clear()
            }
        }
        containerRef = null
    }

    private fun scheduleRelayout(container: ViewGroup) {
        if (relayoutPosted || !container.isAttachedToWindow) return
        relayoutPosted = true
        mainHandler.post(relayoutRunnable)
    }

    private fun buildSummary(count: Int, plan: StatusIconGridPlan): String {
        val overflowText = if (plan.overflowCount > 0) " (+${plan.overflowCount})" else ""
        return when {
            plan.singleFullIcon -> "已接管 · 1个图标（智能原大）"
            plan.clusters <= 0 -> "已接管 · ${count}个图标（空间不足暂隐）"
            else -> "已接管 · ${count}个图标 → ${plan.clusters}组宫格$overflowText"
        }
    }

    private fun updateDebugSummary(newSummary: String) {
        debugInfo = newSummary
        if (newSummary != lastReportedSummary) {
            lastReportedSummary = newSummary
            onStateChanged()
        }
    }

    private fun findPhoneStatusIconContainer(statusBar: ViewGroup): ViewGroup? {
        (HookBridge.getObjectFieldOrNull(statusBar, "mStatusBarStatusIcons") as? ViewGroup)?.let { return it }
        val batteryContainer = HookBridge.getObjectFieldOrNull(statusBar, "mStatusBatteryContainer") as? ViewGroup
        if (batteryContainer != null) {
            (HookBridge.getObjectFieldOrNull(batteryContainer, "mStatusIcon") as? ViewGroup)?.let { return it }
        }
        val id = statusBar.resources.getIdentifier("statusIcons", "id", "com.android.systemui")
        if (id != 0) {
            (statusBar.findViewById<View>(id) as? ViewGroup)?.let { return it }
        }
        return findFirstBySimpleName(statusBar, "MiuiStatusIconContainer")
    }

    private fun findFirstBySimpleName(root: ViewGroup, simpleName: String): ViewGroup? {
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i) ?: continue
            if (child is ViewGroup) {
                if (child.javaClass.simpleName == simpleName) return child
                findFirstBySimpleName(child, simpleName)?.let { return it }
            }
        }
        return null
    }

    private fun resolveIconImageView(view: View): ImageView? {
        if (view is ImageView) return view
        (HookBridge.getObjectFieldOrNull(view, "iconView") as? ImageView)?.let { return it }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val c = view.getChildAt(i)
                if (c is ImageView && c.drawable != null) return c
            }
        }
        return null
    }

    private fun readSlot(view: View): String? =
        (HookBridge.getObjectFieldOrNull(view, "slot") as? String)?.takeIf { it.isNotBlank() }
            ?: runCatching { HookBridge.callMethod(view, "getSlot") as? String }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun readBooleanMethod(obj: Any, methodName: String, default: Boolean): Boolean = try {
        (HookBridge.callMethod(obj, methodName) as? Boolean) ?: default
    } catch (_: Throwable) {
        default
    }
}
