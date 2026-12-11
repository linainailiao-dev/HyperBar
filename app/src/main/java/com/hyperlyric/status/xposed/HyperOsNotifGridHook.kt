package com.hyperlyric.status.xposed

import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import com.hyperlyric.status.model.NotifGridConfig
import com.hyperlyric.status.ui.view.NotifGridClusterView
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedHelpers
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

    private var leftContainerRef: WeakReference<View>? = null
    private var notifAreaRef: WeakReference<ViewGroup>? = null
    private var notifContainerRef: WeakReference<ViewGroup>? = null
    private var gridViewRef: WeakReference<NotifGridClusterView>? = null

    private val delayedRefreshRunnable = Runnable {
        refreshIconsFromContainer()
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
        val nicCls = try {
            XposedHelpers.findClass(
                "com.android.systemui.statusbar.phone.NotificationIconContainer",
                classLoader
            )
        } catch (_: Throwable) {
            null
        } ?: return

        try {
            XposedHelpers.findAndHookMethod(nicCls, "applyIconStates", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    try {
                        val container = notifContainerRef?.get() ?: return
                        if (param.thisObject !== container) return
                        if (config.enabled) {
                            refreshIconsFromContainer()
                        } else if (container.alpha < 0.99f) {
                            container.alpha = 1f
                        }
                    } catch (_: Throwable) {
                    }
                }
            })
            hooked = true
            XposedEntry.log("Stage 2 hooked NotificationIconContainer.applyIconStates (48 insns) for 2x2 notif grid")
        } catch (t: Throwable) {
            XposedEntry.logError("HyperOsNotifGridHook.activateAfterUnlock", t)
        }
    }

    /**
     * Attaches NotifGridClusterView into MiuiPhoneStatusBarView's @id/notification_icon_area.
     */
    fun attachToStatusBar(statusBar: ViewGroup) {
        runOnMain {
            try {
                val leftContainer = findViewByName(statusBar, "phone_status_bar_left_container")
                val notifArea = findViewByName(statusBar, "notification_icon_area") as? ViewGroup ?: return@runOnMain
                val notifContainer = (getObjectFieldOrNull(statusBar, "mNotificationIconAreaInner") as? ViewGroup)
                    ?: (findViewByName(notifArea, "notificationIcons") as? ViewGroup)
                    ?: findFirstChildViewGroup(notifArea)
                    ?: return@runOnMain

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

                notifArea.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
                    if ((right - left) != (oldRight - oldLeft) || left != oldLeft) {
                        recalculateAvailableWidth()
                    }
                }

                leftContainerRef = leftContainer?.let { WeakReference(it) }
                notifAreaRef = WeakReference(notifArea)
                notifContainerRef = WeakReference(notifContainer)
                gridViewRef = WeakReference(gridView)
                attached = true

                recalculateAvailableWidth()
                refreshIconsFromContainer()
                XposedEntry.log("Attached NotifGridClusterView inside @id/notification_icon_area")
            } catch (t: Throwable) {
                XposedEntry.logError("HyperOsNotifGridHook.attachToStatusBar", t)
            }
        }
    }

    fun updateConfig(newConfig: NotifGridConfig) {
        runOnMain {
            config = newConfig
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
            lastTintColor = color
            gridViewRef?.get()?.setTintColor(color)
            if (config.enabled) {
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
            recalculateAvailableWidth()
            if (config.enabled) {
                gridViewRef?.get()?.invalidate()
            }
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

    fun refreshIconsFromContainer() {
        val container = notifContainerRef?.get()
        val gv = gridViewRef?.get()
        if (container == null || gv == null) {
            debugInfo = if (config.enabled) "等待状态栏通知容器挂载" else "已关闭"
            return
        }

        if (!config.enabled) {
            if (container.alpha != 1f) container.alpha = 1f
            if (gv.visibility != View.GONE) gv.visibility = View.GONE
            updateDebugSummary("已关闭（系统原生平铺）")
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
            val staticColor = getIntMethodOrDefault(child, "getStaticDrawableColor", 0)
            val isMono = (filter != null || tintList != null || staticColor != 0)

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
            if (container.alpha != 1f) container.alpha = 1f
            if (gv.visibility != View.GONE) gv.visibility = View.GONE
            gv.setIcons(emptyList())
            updateDebugSummary("已接管 · 当前无通知")
        } else {
            if (container.alpha != 0f) container.alpha = 0f
            gv.setIcons(collected)
            if (gv.visibility != View.VISIBLE) gv.visibility = View.VISIBLE
            recalculateAvailableWidth()
            val summary = gv.getDebugSummary()
            updateDebugSummary(summary)
        }
    }

    private fun recalculateAvailableWidth() {
        val notifArea = notifAreaRef?.get() ?: return
        val gv = gridViewRef?.get() ?: return
        val density = notifArea.resources.displayMetrics.density
        val leftTransX = leftContainerRef?.get()?.translationX ?: 0f

        var budgetPx = notifArea.width.takeIf { it > 0 } ?: Int.MAX_VALUE

        if (islandShowing && !islandRect.isEmpty && islandRect.width() > 0) {
            val areaLoc = IntArray(2)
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
        (XposedHelpers.callMethod(view, "isIconBlocked") as? Boolean) ?: false
    } catch (_: Throwable) {
        false
    }

    private fun getIntMethodOrDefault(obj: Any, methodName: String, default: Int): Int = try {
        (XposedHelpers.callMethod(obj, methodName) as? Int) ?: default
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

    private fun getObjectFieldOrNull(obj: Any?, fieldName: String): Any? {
        if (obj == null) return null
        return try {
            XposedHelpers.getObjectField(obj, fieldName)
        } catch (_: Throwable) {
            null
        }
    }

    companion object {
        private const val NOTIF_GRID_VIEW_TAG = "hyper_status_notif_2x2_grid_view"
    }
}
