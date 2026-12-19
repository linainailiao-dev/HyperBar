package com.hyperlyric.status.statusbarorder.hook

import android.animation.ValueAnimator
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import com.hyperlyric.status.statusbarorder.model.IslandSlotMotion
import com.hyperlyric.status.statusbarorder.model.LayoutPieceOutput
import com.hyperlyric.status.statusbarorder.model.PhoneIconLayout
import com.hyperlyric.status.statusbarorder.model.ZoneBounds
import java.lang.ref.WeakReference
import java.util.WeakHashMap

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
    private val correctPosition: (View, ViewGroup, Int) -> Boolean,
    private val onRebind: (ViewGroup) -> Unit,
    private val onRelayout: (ViewGroup) -> Unit
) : ViewTreeObserver.OnGlobalLayoutListener, ViewTreeObserver.OnPreDrawListener {
    private class GuardedView(
        var ref: WeakReference<View>? = null,
        var expectedVis: Int = View.GONE,
        var expectedWidth: Int = 0,
        var expectedLeft: Int = NO_EXPECTED_LEFT,
        var expectedTop: Int = NO_EXPECTED_TOP
    )

    private val barRef = WeakReference(bar)
    private val contentsRef = WeakReference(contents)
    private val vtoRef = WeakReference(contents.viewTreeObserver)
    private class Piece {
        val slot = IslandSlotMotion.Slot()
        var active = false
        private var original = 1f
        private var applied: Float? = null

        fun opacity(view: View, fraction: Float) {
            if (fraction >= 1f && applied == null) return
            val current = view.transitionAlpha
            if (current != applied) original = current
            val next = original * fraction
            if (next != current) view.transitionAlpha = next
            applied = if (fraction < 1f) next else null
        }
    }

    private val pieces = WeakHashMap<View, Piece>()
    private val left = IslandSlotMotion()
    private val right = IslandSlotMotion()
    private var running = false
    private var leftHost: WeakReference<View>? = null
    private var rightHost: WeakReference<View>? = null
    private var restLeft = 0
    private var restRight = 0

    fun planMotion(
        bounds: ZoneBounds, views: List<View>, outputs: List<LayoutPieceOutput>,
        startCount: Int, rtl: Boolean, animate: Boolean, rest: ZoneBounds,
        startHost: View?, endHost: View?
    ) {
        val now = SystemClock.uptimeMillis()
        val enabled = animate && ValueAnimator.areAnimatorsEnabled()
        restLeft = rest.leftStart
        restRight = rest.rightEnd
        val l = if (!enabled) null else if (rtl) endHost else startHost
        val r = if (!enabled) null else if (rtl) startHost else endHost
        if (leftHost?.get() !== l) leftHost = l?.let { WeakReference(it) }
        if (rightHost?.get() !== r) rightHost = r?.let { WeakReference(it) }
        left.begin(true, bounds.leftStart, bounds.leftEnd, now, enabled)
        right.begin(false, bounds.rightStart, bounds.rightEnd, now, enabled)
        for (piece in pieces.values) piece.active = false
        // The planner emits logical order; each physical track runs left to right.
        for (i in if (rtl) outputs.indices.reversed() else outputs.indices) {
            val out = outputs[i]
            if (!out.visible) continue
            val piece = pieces.getOrPut(views[out.id]) { Piece() }
            piece.active = true
            val track = if ((out.id < startCount) != rtl) left else right
            track.add(piece.slot, out.targetLeftPx, out.allocatedWidthPx)
        }
        val iterator = pieces.entries.iterator()
        while (iterator.hasNext()) {
            val (view, piece) = iterator.next()
            if (!piece.active) {
                piece.opacity(view, 1f)
                iterator.remove()
            }
        }
        running = left.frame(now) or right.frame(now)
        if (running) contentsRef.get()?.postInvalidateOnAnimation()
    }

    private fun advance(contents: ViewGroup) {
        if (!running) return
        val now = SystemClock.uptimeMillis()
        running = left.frame(now) or right.frame(now)
        if (running) contents.postInvalidateOnAnimation()
    }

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
        expectedTop: Int = NO_EXPECTED_TOP
    ) {
        if (!view.isAttachedToWindow) return
        for (i in 0 until guardCount) {
            val entry = guarded[i]
            if (entry.ref?.get() === view) {
                entry.expectedVis = view.visibility
                if (expectedLeft != NO_EXPECTED_LEFT) entry.expectedLeft = expectedLeft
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
        guardCount++
    }

    fun endGuard() {
        for (i in guardCount until guarded.size) {
            guarded[i].ref = null
        }
    }

    private fun hostTranslation(host: WeakReference<View>?, contents: ViewGroup): Int {
        var node = host?.get() ?: return 0
        var sum = 0f
        while (node !== contents) {
            sum += node.translationX
            node = node.parent as? View ?: return 0
        }
        return if (sum.isFinite()) kotlin.math.round(sum).toInt() else 0
    }

    private fun hasDrift(contents: ViewGroup): Boolean {
        val dxLeft = left.hostCorrection(restLeft, hostTranslation(leftHost, contents))
        val dxRight = right.hostCorrection(restRight, hostTranslation(rightHost, contents))
        for (i in 0 until guardCount) {
            val entry = guarded[i]
            val view = entry.ref?.get() ?: continue
            if (!view.isAttachedToWindow) return true
            if (view.visibility != entry.expectedVis || view.width != entry.expectedWidth) return true
            val piece = pieces[view]
            if (piece != null) piece.opacity(view, piece.slot.opacity)
            if (entry.expectedLeft != NO_EXPECTED_LEFT) {
                val slot = piece?.slot
                val x = if (slot == null) entry.expectedLeft else slot.x + if (slot.leftZone) dxLeft else dxRight
                if (!correctPosition(view, contents, x)) return true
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
        advance(contents)
        if (hasDrift(contents)) {
            onRelayout(bar)
            // A fresh plan must also draw its current frame, not its final targets.
            hasDrift(contents)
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
        for ((view, piece) in pieces) piece.opacity(view, 1f)
        pieces.clear()
        running = false
        vtoRef.clear()
        for (i in guarded.indices) {
            guarded[i].ref = null
        }
        guarded.clear()
        phoneIcons = null
        guardCount = 0
    }
}
