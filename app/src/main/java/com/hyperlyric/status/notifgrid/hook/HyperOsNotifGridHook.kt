package com.hyperlyric.status.notifgrid.hook

import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.hyperlyric.status.common.hook.HookBridge
import com.hyperlyric.status.common.systemui.NOTIF_GRID_VIEW_TAG
import com.hyperlyric.status.common.systemui.NativeNotificationMask
import com.hyperlyric.status.common.systemui.PhoneNotificationArea
import com.hyperlyric.status.notifgrid.model.NotifGridConfig
import com.hyperlyric.status.notifgrid.renderer.NotifGridClusterView
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

/**
 * Boot-safe, single-hook HyperOS 4 Status Bar 2x2 ("four-in-one") notification icon grouper.
 *
 * Completely independent from status bar lyrics (can run solo or coexist beside lyrics):
 * - Stage 2 (post-unlock only): hooks ONE tiny 48-insn method NotificationIconContainer.applyIconStates()
 * - Scoped strictly to MiuiPhoneStatusBarView's home status bar NotificationIconContainer
 *   (never touches Lockscreen, AOD, or Control Center notification icon containers)
 * - Mounts NotifGridClusterView in the same phone notification frame as the native strip so it
 *   inherits HyperOS shade/fullscreen visibility & IslandStretchAnimation natively without fighting Folme.
 */
class HyperOsNotifGridHook(
    private val classLoader: ClassLoader,
    private val onStateChanged: () -> Unit
) {

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile var hooked: Boolean = false; private set
    @Volatile var attached: Boolean = false; private set
    @Volatile var debugInfo: String = "未启用"; private set

    private var config: NotifGridConfig = NotifGridConfig()
    private var lastTintColor: Int = Color.WHITE
    private var islandShowing: Boolean = false
    private val islandRect = Rect()
    private var lastReportedSummary: String = ""

    private var screenInteractive = true
    private var restorePosted = false
    private var nativeMask = NativeNotificationMask()
    private var statusBarRef: WeakReference<ViewGroup>? = null
    private var leftContainerRef: WeakReference<View>? = null
    private var notifAreaRef: WeakReference<ViewGroup>? = null
    private var notifContainerRef: WeakReference<ViewGroup>? = null
    private var gridViewRef: WeakReference<NotifGridClusterView>? = null
    private var observedChildCount = -1

    // Reparenting can keep both the bar and the strip alive and transitionAlpha at zero.
    // Wait until removeView/addView has completed; requestRefresh coalesces both events.
    private val stripLifecycle = object : View.OnAttachStateChangeListener {
        override fun onViewDetachedFromWindow(v: View) = requestRefresh()
        override fun onViewAttachedToWindow(v: View) = requestRefresh()
    }

    private val areaLayoutListener = View.OnLayoutChangeListener { v, left, _, right, _, oldLeft, _, oldRight, _ ->
        if (v === notifAreaRef?.get() && (left != oldLeft || right != oldRight)) recalculateAvailableWidth()
    }

    private val restoreRunnable = Runnable {
        restorePosted = false
        if (!screenInteractive || !config.enabled) return@Runnable
        val bar = statusBarRef?.get() ?: return@Runnable
        if (bar.isAttachedToWindow) attachToStatusBar(bar)
    }

    private val delayedRefreshRunnable = Runnable {
        if (!config.enabled || !screenInteractive) return@Runnable
        refreshIconsFromContainer()
        // A vendor drawable can finish setTint() in place after the dispatch. Its reference,
        // filter and ImageView tint may all compare equal. Only the tint tail pass needs a redraw.
        val grid = gridViewRef?.get() ?: return@Runnable
        if (grid.isShown && grid.getIconCount() > 0 && !grid.isDirty) grid.invalidate()
    }

    private inline fun runOnMain(crossinline block: () -> Unit) {
        if (Looper.myLooper() === Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post { block() }
        }
    }

    /**
     * Installs ONE minimal 48-insn hook after user unlock.
     */
    private val hooks = HookBridge.Hooks()

    /** Keep the weak bar reference so a later successful install can take over immediately. */
    internal fun retryInstallation() {
        runOnMain {
            if (!config.enabled || hooked) return@runOnMain
            hooked = hooks.installChecked {
                activateAfterUnlock()
                hooked
            }
            if (hooked) {
                requestRefresh()
            } else {
                cancelPendingRefreshes()
                releaseBinding()
                updateDebugSummary("通知刷新回调不可用，保留系统图标")
            }
        }
    }

    private fun activateAfterUnlock() {
        if (hooked || !config.enabled) return
        val nicCls = HookBridge.findClassOrNull(
            "com.android.systemui.statusbar.phone.NotificationIconContainer",
            classLoader
        ) ?: return

        try {
            val ok = HookBridge.hookAfter(nicCls, "applyIconStates") { thisObj, _ ->
                try {
                    if (!config.enabled || !screenInteractive) return@hookAfter
                    val container = notifContainerRef?.get()
                    if (thisObj === container && container != null) {
                        refreshIconsFromContainer()
                    } else if (container?.isAttachedToWindow != true) {
                        // A replacement can receive its first icon pass before USER_PRESENT.
                        val bar = statusBarRef?.get() ?: return@hookAfter
                        if ((thisObj as? ViewGroup)?.isInside(bar) == true) requestRefresh()
                    }
                } catch (_: Throwable) {
                }
            }
            if (ok) {
                hooked = true
                HookBridge.log("Stage 2 hooked NotificationIconContainer.applyIconStates (48 insns) for 2x2 notif grid")
            }
        } catch (t: Throwable) {
            HookBridge.logError("HyperOsNotifGridHook.activateAfterUnlock", t)
        }
    }

    /** Attach to the active phone frame, never to an empty sibling or a keyguard container. */
    fun attachToStatusBar(statusBar: ViewGroup) {
        runOnMain {
            try {
                if (!config.enabled || !statusBar.isAttachedToWindow) return@runOnMain
                if (statusBarRef?.get() !== statusBar) statusBarRef = WeakReference(statusBar)
                if (!hooked) {
                    releaseBinding()
                    return@runOnMain
                }
                val binding = PhoneNotificationArea.resolve(statusBar)
                val notifArea = binding?.area
                val notifContainer = binding?.icons
                if (notifArea == null || notifContainer == null) {
                    releaseBinding()
                    return@runOnMain
                }
                if (notifArea === notifAreaRef?.get() && notifContainer === notifContainerRef?.get() &&
                    gridViewRef?.get()?.parent === notifArea
                ) {
                    // Resume the existing binding without losing cached drawable filters/listeners.
                    recalculateAvailableWidth()
                    refreshIconsFromContainer()
                    return@runOnMain
                }
                releaseBinding()
                val leftContainer = findViewByName(statusBar, "phone_status_bar_left_container")

                for (i in notifArea.childCount - 1 downTo 0) {
                    if (notifArea.getChildAt(i).tag == NOTIF_GRID_VIEW_TAG) {
                        notifArea.removeViewAt(i)
                    }
                }

                val density = statusBar.resources.displayMetrics.density
                val gridView = NotifGridClusterView(statusBar.context).apply {
                    tag = NOTIF_GRID_VIEW_TAG
                    visibility = View.GONE
                    setPadding((2 * density).roundToInt(), 0, (2 * density).roundToInt(), 0)
                    setTintColor(lastTintColor)
                    applyConfig(config)
                }

                val lp = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Gravity.CENTER_VERTICAL or Gravity.START
                )
                notifArea.addView(gridView, lp)

                notifArea.addOnLayoutChangeListener(areaLayoutListener)
                notifContainer.addOnAttachStateChangeListener(stripLifecycle)

                leftContainerRef = leftContainer?.let { WeakReference(it) }
                notifAreaRef = WeakReference(notifArea)
                notifContainerRef = WeakReference(notifContainer)
                gridViewRef = WeakReference(gridView)
                attached = true

                recalculateAvailableWidth()
                refreshIconsFromContainer()
                HookBridge.log("Attached NotifGridClusterView to ${notifArea.resources.getResourceEntryName(notifArea.id)}")
            } catch (t: Throwable) {
                releaseBinding()
                HookBridge.logError("HyperOsNotifGridHook.attachToStatusBar", t)
            }
        }
    }

    fun onBarDetached() {
        cancelPendingRefreshes()
        releaseBinding()
        statusBarRef = null
    }

    private fun releaseBinding() {
        attached = false
        val area = notifAreaRef?.get()
        area?.removeOnLayoutChangeListener(areaLayoutListener)
        gridViewRef?.get()?.let { grid ->
            grid.setIcons(emptyList())
            (grid.parent as? ViewGroup)?.removeView(grid)
        }
        notifContainerRef?.get()?.let {
            it.removeOnAttachStateChangeListener(stripLifecycle)
            applyNativeMask(it, showingGrid = false)
        }
        nativeMask = NativeNotificationMask()
        observedChildCount = -1
        gridViewRef = null
        notifContainerRef = null
        notifAreaRef = null
        leftContainerRef = null
    }

    private fun ViewGroup.isInside(area: ViewGroup): Boolean {
        var ancestor = parent
        while (ancestor is ViewGroup) {
            if (ancestor === area) return true
            ancestor = ancestor.parent
        }
        return false
    }

    fun setScreenInteractive(interactive: Boolean) {
        screenInteractive = interactive
        if (interactive) requestRefresh() else cancelPendingRefreshes()
    }

    /** One main-loop pass after the parent returns, the screen wakes, or keyguard goes away. */
    fun requestRefresh() {
        if (config.enabled && hooked && screenInteractive && !restorePosted && statusBarRef?.get() != null) {
            restorePosted = mainHandler.post(restoreRunnable)
        }
    }

    private fun cancelPendingRefreshes() {
        mainHandler.removeCallbacks(restoreRunnable)
        mainHandler.removeCallbacks(delayedRefreshRunnable)
        restorePosted = false
    }

    // Only re-read icons on a structural change missed by applyIconStates. The native
    // child count includes blocked icons, so never compare it with the drawn count.
    fun beforeStatusBarDraw() {
        if (!config.enabled || !attached || !screenInteractive) return
        val grid = gridViewRef?.get()
        val container = notifContainerRef?.get()
        val area = notifAreaRef?.get()
        if (area == null || grid?.isAttachedToWindow != true || container?.isAttachedToWindow != true ||
            grid.parent !== area || !container.isInside(area)
        ) {
            // A live strip may already be under the other frame. Release the outgoing mask
            // before the alpha fast path, even if no further applyIconStates() arrives.
            if (grid?.visibility == View.VISIBLE) grid.visibility = View.GONE
            if (container != null) applyNativeMask(container, showingGrid = false)
            requestRefresh()
            return
        }
        if (container.childCount != observedChildCount) refreshIconsFromContainer()
        if (grid.visibility == View.VISIBLE && container.transitionAlpha != 0f) {
            applyNativeMask(container, showingGrid = true)
        }
    }

    private fun applyNativeMask(container: ViewGroup, showingGrid: Boolean) {
        val current = container.transitionAlpha
        val target = nativeMask.resolveTransitionAlpha(current, showingGrid && hooked && attached && config.enabled)
        if (current != target) {
            container.transitionAlpha = target
            val area = notifAreaRef?.get()
            if (area?.layoutParams?.width == ViewGroup.LayoutParams.WRAP_CONTENT || externalMaxWidthPx != null) {
                container.requestLayout()
            }
        }
    }

    fun updateConfig(newConfig: NotifGridConfig) {
        runOnMain {
            val enabling = !config.enabled && newConfig.enabled
            config = newConfig
            if (!config.enabled) {
                hooks.clear()
                hooked = false
                onBarDetached()
                updateDebugSummary("已关闭（系统原生平铺）")
                return@runOnMain
            }
            retryInstallation()
            if (!hooked) return@runOnMain
            if (enabling && notifContainerRef?.get()?.isAttachedToWindow != true) requestRefresh()
            val gv = gridViewRef?.get()
            gv?.applyConfig(newConfig)
            recalculateAvailableWidth()
            refreshIconsFromContainer()
            onStateChanged()
        }
    }

    fun onTintChanged(color: Int) {
        if (color == 0) return
        runOnMain {
            if (color == lastTintColor) return@runOnMain
            lastTintColor = color
            gridViewRef?.get()?.setTintColor(color)
            if (config.enabled && hooked && screenInteractive) {
                // Allow StatusBarIconView drawables to finish their own dark/light tint pass first
                mainHandler.removeCallbacks(delayedRefreshRunnable)
                mainHandler.postDelayed(delayedRefreshRunnable, 60L)
            }
        }
    }

    fun onIslandUpdated(showing: Boolean, rect: Rect) {
        runOnMain {
            islandShowing = showing
            islandRect.set(rect)
            // setMaxAvailableWidthPx invalidates only when the actual layout budget changes.
            recalculateAvailableWidth()
        }
    }

    fun isGridActiveAndVisible(): Boolean {
        if (!config.enabled || !hooked || !attached) return false
        val gv = gridViewRef?.get() ?: return false
        return gv.visibility == View.VISIBLE && gv.getIconCount() > 0
    }

    fun getRenderedWidthPx(): Int {
        if (!isGridActiveAndVisible()) return 0
        return gridViewRef?.get()?.getMeasuredContentWidthPx() ?: 0
    }

    private fun refreshIconsFromContainer() {
        val container = notifContainerRef?.get()
        val gv = gridViewRef?.get()
        if (container == null || gv == null) {
            debugInfo = if (config.enabled) "等待状态栏通知容器挂载" else "已关闭"
            return
        }

        if (!config.enabled) {
            if (gv.visibility != View.GONE) gv.visibility = View.GONE
            gv.setIcons(emptyList())
            applyNativeMask(container, showingGrid = false)
            updateDebugSummary("已关闭（系统原生平铺）")
            return
        }
        if (!screenInteractive) return
        val area = notifAreaRef?.get() ?: return
        if (gv.parent !== area || !container.isInside(area)) {
            requestRefresh()
            return
        }

        val iconStates = getObjectFieldOrNull(container, "mIconStates") as? Map<*, *>
        // Compare against the displayed snapshot, not a newly allocated copy on every animation frame.
        val previous = gv.iconSnapshot
        var changed: ArrayList<NotifGridClusterView.IconItem>? = null
        var count = 0
        val childCount = container.childCount

        for (i in 0 until childCount) {
            val child = container.getChildAt(i) ?: continue
            if (child.visibility == View.GONE) continue
            if (iconStates != null && !iconStates.containsKey(child)) continue
            val methods = iconMethods.getOrPut(child.javaClass) { IconMethods(child.javaClass) }
            if (methods.blocked(child)) continue

            val iv = child as? ImageView ?: continue
            val drawable = iv.drawable ?: continue
            val filter = iv.colorFilter ?: drawable.colorFilter
            val tintList = iv.imageTintList
            val isMono = filter != null || tintList != null ||
                methods.hasStaticColor(iv)
            val old = previous.getOrNull(count)
            if (old != null && old.drawable === drawable && old.colorFilter == filter &&
                old.tintList == tintList && old.isMonochrome == isMono
            ) {
                changed?.add(old)
            } else {
                if (changed == null) {
                    changed = ArrayList(container.childCount)
                    for (j in 0 until count) changed.add(previous[j])
                }
                changed.add(NotifGridClusterView.IconItem(drawable, filter, tintList, isMono))
            }
            count++
        }

        // A removal can run before the surviving child has its final visibility or
        // IconState. Reconcile once outside layout, without polling an empty strip.
        if (count == 0 && childCount > 0 && (previous.isNotEmpty() || childCount != observedChildCount)) {
            requestRefresh()
        }
        observedChildCount = childCount
        if (count == 0) {
            if (gv.visibility != View.GONE) gv.visibility = View.GONE
            gv.setIcons(emptyList())
            applyNativeMask(container, showingGrid = false)
            updateDebugSummary("已接管 · 当前无通知")
        } else {
            if (changed != null) gv.setIcons(changed)
            else if (count != previous.size) gv.setIcons(previous.take(count))
            applyNativeMask(container, showingGrid = true)
            if (gv.visibility != View.VISIBLE) gv.visibility = View.VISIBLE
            recalculateAvailableWidth()
            val summary = gv.getDebugSummary()
            updateDebugSummary(summary)
        }
    }

    private var externalMaxWidthPx: Int? = null

    internal fun setExternalMaxWidth(px: Int?) {
        val normalized = px?.coerceAtLeast(0)
        if (externalMaxWidthPx == normalized) return
        externalMaxWidthPx = normalized
        recalculateAvailableWidth()
    }

    private val areaLoc = IntArray(2)

    private fun recalculateAvailableWidth() {
        val notifArea = notifAreaRef?.get() ?: return
        val gv = gridViewRef?.get() ?: return
        val ext = externalMaxWidthPx
        if (ext != null) {
            gv.setMaxAvailableWidthPx(ext, ordered = true)
            return
        }
        // The fullscreen frame is measured beside status icons, not by the left LinearLayout.
        // Its previous width may be just one cluster. Let the next parent MeasureSpec bound it.
        if (notifArea.parent !== leftContainerRef?.get()) {
            gv.setMaxAvailableWidthPx(Int.MAX_VALUE)
            return
        }
        val density = notifArea.resources.displayMetrics.density
        val leftTransX = leftContainerRef?.get()?.translationX ?: 0f

        val leftContainer = leftContainerRef?.get() as? ViewGroup
        var trailingSiblingPx = 0
        var budgetPx = if (notifArea.layoutParams?.width == ViewGroup.LayoutParams.WRAP_CONTENT &&
            leftContainer != null && notifArea.parent === leftContainer
        ) {
            val notifIndex = leftContainer.indexOfChild(notifArea)
            var used = leftContainer.paddingLeft + leftContainer.paddingRight
            for (i in 0 until leftContainer.childCount) {
                val child = leftContainer.getChildAt(i)
                if (child === notifArea || child.visibility == View.GONE) continue
                val clp = child.layoutParams as? ViewGroup.MarginLayoutParams
                val childSpan = child.measuredWidth.coerceAtLeast(child.width) +
                    (clp?.marginStart ?: 0) + (clp?.marginEnd ?: 0)
                used += childSpan
                if (notifIndex >= 0 && i > notifIndex) trailingSiblingPx += childSpan
            }
            val llp = leftContainer.layoutParams as? LinearLayout.LayoutParams
            val bounded = llp != null && (llp.width > 0 || (llp.width == 0 && llp.weight > 0f)) && leftContainer.width > 0
            if (bounded) (leftContainer.width - used).coerceAtLeast(0) else Int.MAX_VALUE
        } else {
            notifArea.width.takeIf { it > 0 } ?: Int.MAX_VALUE
        }

        if (islandShowing && !islandRect.isEmpty && islandRect.width() > 0) {
            notifArea.getLocationOnScreen(areaLoc)
            val areaStartX = (areaLoc[0] - leftTransX).roundToInt()
            val isRtl = notifArea.layoutDirection == View.LAYOUT_DIRECTION_RTL
            val safetyMarginPx = (4f * density).roundToInt()
            val islandGapPx = if (!isRtl) {
                islandRect.left - areaStartX - safetyMarginPx - trailingSiblingPx
            } else {
                val areaEndX = areaStartX + notifArea.width
                areaEndX - islandRect.right - safetyMarginPx - trailingSiblingPx
            }
            budgetPx = minOf(budgetPx, islandGapPx.coerceAtLeast(0))
        }

        gv.setMaxAvailableWidthPx(budgetPx)
    }

    private fun updateDebugSummary(newSummary: String) {
        debugInfo = newSummary
        if (newSummary != lastReportedSummary) {
            lastReportedSummary = newSummary
            onStateChanged()
        }
    }

    private val iconMethods = HashMap<Class<*>, IconMethods>()

    private class IconMethods(type: Class<*>) {
        private val blocked = HookBridge.findMethodOrNull(type, "isIconBlocked")
        private val staticColor = HookBridge.findMethodOrNull(type, "getStaticDrawableColor")

        fun blocked(view: View): Boolean = try {
            blocked?.invoke(view) == true
        } catch (_: Throwable) { false }

        fun hasStaticColor(view: View): Boolean = try {
            (staticColor?.invoke(view) as? Int ?: 0) != 0
        } catch (_: Throwable) { false }
    }

    private fun findViewByName(root: View, idName: String): View? {
        val id = root.resources.getIdentifier(idName, "id", "com.android.systemui")
        return if (id != 0) root.findViewById(id) else null
    }

    private fun getObjectFieldOrNull(obj: Any?, fieldName: String): Any? =
        HookBridge.getObjectFieldOrNull(obj, fieldName)
}
