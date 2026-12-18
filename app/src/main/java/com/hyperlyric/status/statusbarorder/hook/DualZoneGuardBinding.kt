package com.hyperlyric.status.statusbarorder.hook

import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import com.hyperlyric.status.statusbarorder.model.PhoneIconLayout
import java.lang.ref.WeakReference

internal const val NO_EXPECTED_LEFT = Int.MIN_VALUE
internal const val NO_EXPECTED_TOP = Int.MIN_VALUE

/**
 * Watches a dual-zone status bar's ViewTreeObserver and detects visibility or horizontal drift
 * of positioned views without allocating per-frame objects.
 */
internal class DualZoneGuardBinding(
    bar: ViewGroup,
    contents: ViewGroup,
    private val isActive: () -> Boolean,
    private val isLayingOut: () -> Boolean,
    private val correctPosition: (View, ViewGroup, Int, View?) -> Boolean,
    private val onRebind: (ViewGroup) -> Unit,
    private val onRelayout: (ViewGroup) -> Unit
) : ViewTreeObserver.OnGlobalLayoutListener, ViewTreeObserver.OnPreDrawListener {
    private class GuardedView(
        var ref: WeakReference<View>? = null,
        var hostRef: WeakReference<View>? = null,
        var expectedVis: Int = View.GONE,
        var expectedWidth: Int = 0,
        var expectedLeft: Int = NO_EXPECTED_LEFT,
        var expectedTop: Int = NO_EXPECTED_TOP
    )

    private val barRef = WeakReference(bar)
    private val contentsRef = WeakReference(contents)
    private val vtoRef = WeakReference(contents.viewTreeObserver)
    var phoneIcons: PhoneIconLayout? = null
    private val guarded = ArrayList<GuardedView>(16)
    private var guardCount = 0
    private var disposed = false

    init {
        val tree = vtoRef.get()?.takeIf { it.isAlive }
        if (tree != null) {
            tree.addOnGlobalLayoutListener(this)
            tree.addOnPreDrawListener(this)
        } else {
            disposed = true
        }
    }

    fun isAliveFor(contents: ViewGroup): Boolean =
        !disposed && contentsRef.get() === contents && vtoRef.get()?.isAlive == true

    fun beginGuard() {
        guardCount = 0
    }

    fun watch(
        view: View,
        expectedLeft: Int = NO_EXPECTED_LEFT,
        expectedTop: Int = NO_EXPECTED_TOP,
        targetHost: View? = null
    ) {
        if (!view.isAttachedToWindow) return
        for (i in 0 until guardCount) {
            val entry = guarded[i]
            if (entry.ref?.get() === view) {
                entry.expectedVis = view.visibility
                if (expectedLeft != NO_EXPECTED_LEFT) {
                    entry.expectedLeft = expectedLeft
                    if (entry.hostRef?.get() !== targetHost) {
                        entry.hostRef = targetHost?.let { WeakReference(it) }
                    }
                }
                if (expectedTop != NO_EXPECTED_TOP) entry.expectedTop = expectedTop
                return
            }
        }
        val entry = if (guardCount < guarded.size) {
            guarded[guardCount]
        } else {
            GuardedView().also { guarded.add(it) }
        }
        if (entry.ref?.get() !== view) entry.ref = WeakReference(view)
        entry.expectedVis = view.visibility
        entry.expectedWidth = view.width
        entry.expectedLeft = expectedLeft
        entry.expectedTop = expectedTop
        entry.hostRef = if (expectedLeft != NO_EXPECTED_LEFT && targetHost != null) {
            if (entry.hostRef?.get() === targetHost) entry.hostRef else WeakReference(targetHost)
        } else {
            null
        }
        guardCount++
    }

    fun endGuard() {
        for (i in guardCount until guarded.size) {
            guarded[i].ref = null
            guarded[i].hostRef = null
        }
    }

    private fun hasDrift(contents: ViewGroup): Boolean {
        for (i in 0 until guardCount) {
            val entry = guarded[i]
            val view = entry.ref?.get() ?: continue
            if (!view.isAttachedToWindow) return true
            if (view.visibility != entry.expectedVis || view.width != entry.expectedWidth) return true
            // Pure motion of a parent must not rebuild and remeasure both zones on every frame.
            if (entry.expectedLeft != NO_EXPECTED_LEFT &&
                !correctPosition(view, contents, entry.expectedLeft, entry.hostRef?.get())
            ) {
                return true
            }
            if (entry.expectedTop != NO_EXPECTED_TOP && view.top != entry.expectedTop) {
                return true
            }
        }
        return false
    }

    override fun onGlobalLayout() {
        if (disposed || !isActive()) return
        val bar = barRef.get()
        val contents = contentsRef.get()
        if (bar == null || contents == null || !bar.isAttachedToWindow) {
            dispose()
            return
        }
        if (vtoRef.get()?.isAlive != true) {
            dispose()
            onRebind(bar)
        }
        onRelayout(bar)
    }

    override fun onPreDraw(): Boolean {
        if (disposed || !isActive()) return true
        val bar = barRef.get()
        val contents = contentsRef.get()
        if (bar == null || contents == null || !bar.isAttachedToWindow) {
            dispose()
            return true
        }
        if (vtoRef.get()?.isAlive != true) {
            dispose()
            onRebind(bar)
            onRelayout(bar)
            return true
        }
        if (!bar.isShown || isLayingOut() || contents.width <= 0 || contents.height <= 0) return true
        if (hasDrift(contents)) {
            onRelayout(bar)
        }
        return true
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        val original = vtoRef.get()?.takeIf { it.isAlive }
        val tree = original ?: contentsRef.get()?.viewTreeObserver?.takeIf { it.isAlive }
        if (tree != null) {
            tree.removeOnGlobalLayoutListener(this)
            tree.removeOnPreDrawListener(this)
        }
        vtoRef.clear()
        for (i in guarded.indices) {
            guarded[i].ref = null
            guarded[i].hostRef = null
        }
        guarded.clear()
        phoneIcons = null
        guardCount = 0
    }
}
