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
import com.hyperlyric.status.common.hook.HookBridge
import com.hyperlyric.status.common.systemui.NativeNotificationMask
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
 * - Mounts NotifGridClusterView inside @id/notification_icon_area (AlphaOptimizedFrameLayout) so it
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
    fun activateAfterUnlock() {
        if (hooked) return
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

    /**
     * Attaches NotifGridClusterView into MiuiPhoneStatusBarView's @id/notification_icon_area.
     */
    fun attachToStatusBar(statusBar: ViewGroup) {
        runOnMain {
            try {
                if (statusBarRef?.get() !== statusBar) statusBarRef = WeakReference(statusBar)
                val notifArea = findViewByName(statusBar, "notification_icon_area") as? ViewGroup
                if (notifArea == null) {
                    releaseBinding()
                    return@runOnMain
                }
                // The vendor field can still refer to the previous bar during unlock. Never mask
                // an unrelated lockscreen/AOD container, or the common parent of both layers.
                val notifContainer = (getObjectFieldOrNull(statusBar, "mNotificationIconAreaInner") as? ViewGroup)
                    ?.takeIf { it.isInside(notifArea) }
                    ?: (findViewByName(notifArea, "notificationIcons") as? ViewGroup)?.takeIf { it !== notifArea }
                    ?: findFirstChildViewGroup(notifArea)
                if (notifContainer == null) {
                    releaseBinding()
                    notifAreaRef = WeakReference(notifArea)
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

                leftContainerRef = leftContainer?.let { WeakReference(it) }
                notifAreaRef = WeakReference(notifArea)
                notifContainerRef = WeakReference(notifContainer)
                gridViewRef = WeakReference(gridView)
                attached = true

                recalculateAvailableWidth()
                refreshIconsFromContainer()
                HookBridge.log("Attached NotifGridClusterView inside @id/notification_icon_area")
            } catch (t: Throwable) {
                HookBridge.logError("HyperOsNotifGridHook.attachToStatusBar", t)
            }
        }
    }

    private fun releaseBinding() {
        attached = false
        val area = notifAreaRef?.get()
        area?.removeOnLayoutChangeListener(areaLayoutListener)
        gridViewRef?.get()?.let { grid -> if (grid.parent === area) area?.removeView(grid) }
        notifContainerRef?.get()?.let { applyNativeMask(it, showingGrid = false) }
        nativeMask = NativeNotificationMask()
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
        if (config.enabled && screenInteractive && !restorePosted && statusBarRef?.get() != null) {
            restorePosted = mainHandler.post(restoreRunnable)
        }
    }

    private fun cancelPendingRefreshes() {
        mainHandler.removeCallbacks(restoreRunnable)
        mainHandler.removeCallbacks(delayedRefreshRunnable)
        restorePosted = false
    }

    // Use the bar's existing pre-draw callback. No icon collection, reflection, invalidation
    // or scheduled frames in the steady state, even while the keyguard animates View.alpha.
    fun beforeStatusBarDraw() {
        if (!config.enabled || !attached) return
        val grid = gridViewRef?.get()
        val container = notifContainerRef?.get()
        if (grid?.isAttachedToWindow != true || container?.isAttachedToWindow != true) {
            // A child can be replaced after USER_PRESENT. Do not draw a stale snapshot over
            // the new icons while the main loop rebinds to the current phone bar.
            if (grid?.visibility == View.VISIBLE) grid.visibility = View.GONE
            requestRefresh()
            return
        }
        if (grid.visibility != View.VISIBLE || container.transitionAlpha == 0f) return
        val area = notifAreaRef?.get() ?: return
        if (grid.parent === area && container.isInside(area)) applyNativeMask(container, showingGrid = true)
    }

    private fun applyNativeMask(container: ViewGroup, showingGrid: Boolean) {
        val current = container.transitionAlpha
        val target = nativeMask.resolveTransitionAlpha(current, showingGrid)
        if (current != target) container.transitionAlpha = target
    }

    fun updateConfig(newConfig: NotifGridConfig) {
        runOnMain {
            val enabling = !config.enabled && newConfig.enabled
            config = newConfig
            if (!config.enabled) cancelPendingRefreshes()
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
            if (config.enabled && screenInteractive) {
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
        if (!config.enabled) return false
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
        val collected = ArrayList<NotifGridClusterView.IconItem>(container.childCount)

        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i) ?: continue
            if (child.visibility == View.GONE) continue
            if (iconStates != null && !iconStates.containsKey(child)) continue
            if (isIconBlocked(child)) continue

            val iv = child as? ImageView ?: continue
            val drawable = iv.drawable ?: continue
            val filter = iv.colorFilter ?: drawable.colorFilter
            val tintList = iv.imageTintList
            val isMono = filter != null || tintList != null ||
                getIntMethodOrDefault(child, "getStaticDrawableColor", 0) != 0

            collected.add(
                NotifGridClusterView.IconItem(
                    drawable = drawable,
                    colorFilter = filter,
                    tintList = tintList,
                    isMonochrome = isMono
                )
            )
        }

        if (collected.isEmpty()) {
            if (gv.visibility != View.GONE) gv.visibility = View.GONE
            gv.setIcons(emptyList())
            applyNativeMask(container, showingGrid = false)
            updateDebugSummary("已接管 · 当前无通知")
        } else {
            gv.setIcons(collected)
            applyNativeMask(container, showingGrid = true)
            if (gv.visibility != View.VISIBLE) gv.visibility = View.VISIBLE
            recalculateAvailableWidth()
            val summary = gv.getDebugSummary()
            updateDebugSummary(summary)
        }
    }

    private val areaLoc = IntArray(2)

    private fun recalculateAvailableWidth() {
        val notifArea = notifAreaRef?.get() ?: return
        val gv = gridViewRef?.get() ?: return
        val density = notifArea.resources.displayMetrics.density
        val leftTransX = leftContainerRef?.get()?.translationX ?: 0f

        var budgetPx = notifArea.width.takeIf { it > 0 } ?: Int.MAX_VALUE

        if (islandShowing && !islandRect.isEmpty && islandRect.width() > 0) {
            notifArea.getLocationOnScreen(areaLoc)
            val areaStartX = (areaLoc[0] - leftTransX).roundToInt()
            val isRtl = notifArea.layoutDirection == View.LAYOUT_DIRECTION_RTL
            val safetyMarginPx = (4f * density).roundToInt()
            val islandGapPx = if (!isRtl) {
                islandRect.left - areaStartX - safetyMarginPx
            } else {
                val areaEndX = areaStartX + notifArea.width
                areaEndX - islandRect.right - safetyMarginPx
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

    private fun isIconBlocked(view: View): Boolean = try {
        (HookBridge.callMethod(view, "isIconBlocked") as? Boolean) ?: false
    } catch (_: Throwable) {
        false
    }

    private fun getIntMethodOrDefault(obj: Any, methodName: String, default: Int): Int = try {
        (HookBridge.callMethod(obj, methodName) as? Int) ?: default
    } catch (_: Throwable) {
        default
    }

    private fun findFirstChildViewGroup(parent: ViewGroup): ViewGroup? {
        for (i in 0 until parent.childCount) {
            val c = parent.getChildAt(i)
            if (c is ViewGroup && c.tag != NOTIF_GRID_VIEW_TAG) return c
        }
        return null
    }

    private fun findViewByName(root: View, idName: String): View? {
        val id = root.resources.getIdentifier(idName, "id", "com.android.systemui")
        return if (id != 0) root.findViewById(id) else null
    }

    private fun getObjectFieldOrNull(obj: Any?, fieldName: String): Any? =
        HookBridge.getObjectFieldOrNull(obj, fieldName)

    companion object {
        private const val NOTIF_GRID_VIEW_TAG = "hyper_status_notif_2x2_grid_view"
    }
}
