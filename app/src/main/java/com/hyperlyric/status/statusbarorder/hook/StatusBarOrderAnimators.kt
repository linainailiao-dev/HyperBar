package com.hyperlyric.status.statusbarorder.hook

import android.animation.ValueAnimator
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.PathInterpolator
import java.lang.ref.WeakReference
import kotlin.math.abs

internal const val ORDER_FLIP_DURATION_MS = 280L
internal const val ORDER_FLIP_MIN_DELTA_PX = 1.5f

internal class OneShotHeaderRefresh(
    host: View,
    private val onFire: (OneShotHeaderRefresh) -> Unit
) : ViewTreeObserver.OnPreDrawListener {
    private val hostRef = WeakReference(host)
    private val vtoRef = WeakReference(host.viewTreeObserver)
    private var disposed = false
    val isPending: Boolean get() = !disposed && vtoRef.get()?.isAlive == true

    init {
        val tree = vtoRef.get()?.takeIf { it.isAlive }
        if (tree != null) tree.addOnPreDrawListener(this) else disposed = true
    }

    override fun onPreDraw(): Boolean {
        if (disposed) return true
        dispose()
        onFire(this)
        return true
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        val original = vtoRef.get()?.takeIf { it.isAlive }
        val tree = original ?: hostRef.get()?.viewTreeObserver?.takeIf { it.isAlive }
        tree?.removeOnPreDrawListener(this)
        vtoRef.clear()
    }
}

internal class OneShotPreDrawFlip(
    host: ViewGroup,
    private val snapshots: List<Pair<WeakReference<View>, Float>>,
    private val offsetXToContents: (View, ViewGroup) -> Int?,
    private val onStartFlip: (View, Int, Float) -> Unit,
    private val onRemoved: (OneShotPreDrawFlip) -> Unit
) : ViewTreeObserver.OnPreDrawListener {
    private val hostRef = WeakReference(host)
    private val vtoRef = WeakReference(host.viewTreeObserver)
    private var disposed = false

    init {
        val tree = vtoRef.get()?.takeIf { it.isAlive }
        if (tree != null) tree.addOnPreDrawListener(this) else disposed = true
    }

    override fun onPreDraw(): Boolean {
        if (disposed) return true
        val host = hostRef.get()
        dispose()
        onRemoved(this)
        if (host == null || !host.isAttachedToWindow || !host.isShown) return true
        for ((ref, oldVis) in snapshots) {
            val view = ref.get() ?: continue
            if (!view.isAttachedToWindow || view.visibility == View.GONE) continue
            val newLeft = offsetXToContents(view, host) ?: continue
            val startTx = oldVis - newLeft
            if (abs(startTx) > ORDER_FLIP_MIN_DELTA_PX) {
                onStartFlip(view, newLeft, startTx)
            }
        }
        return true
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        val original = vtoRef.get()?.takeIf { it.isAlive }
        if (original != null) {
            original.removeOnPreDrawListener(this)
        } else {
            hostRef.get()?.viewTreeObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(this)
        }
        vtoRef.clear()
    }
}

/** Single lazy ValueAnimator driving smooth ease-out FLIP transitions across multiple views. */
internal class HorizontalFlipAnimator {
    private class Entry(
        val viewRef: WeakReference<View>,
        var targetLeftPx: Int,
        var startTx: Float,
        var startMs: Long,
        var durationMs: Long
    )

    private val entries = ArrayList<Entry>(10)
    private val interpolator by lazy { PathInterpolator(0.22f, 1f, 0.36f, 1f) }
    private var ticker: ValueAnimator? = null

    private fun getOrCreateTicker(): ValueAnimator = ticker ?: ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000L
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener { tick() }
    }.also { ticker = it }

    fun isAnimating(view: View): Boolean = targetLeftOf(view) != null

    fun targetLeftOf(view: View): Int? {
        for (i in entries.indices) {
            if (entries[i].viewRef.get() === view) return entries[i].targetLeftPx
        }
        return null
    }

    fun visualLeftOf(view: View): Float? {
        for (i in entries.indices) {
            if (entries[i].viewRef.get() === view) return entries[i].targetLeftPx + view.translationX
        }
        return null
    }

    fun start(view: View, targetLeftPx: Int, startTx: Float, durationMs: Long = ORDER_FLIP_DURATION_MS) {
        if (!view.isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled() || abs(startTx) <= ORDER_FLIP_MIN_DELTA_PX) {
            cancel(view, resetToZero = true)
            return
        }
        val now = SystemClock.uptimeMillis()
        view.translationX = startTx
        for (i in entries.indices) {
            val e = entries[i]
            if (e.viewRef.get() === view) {
                e.targetLeftPx = targetLeftPx
                e.startTx = startTx
                e.startMs = now
                e.durationMs = durationMs
                val anim = getOrCreateTicker()
                if (!anim.isRunning) anim.start()
                return
            }
        }
        entries.add(Entry(WeakReference(view), targetLeftPx, startTx, now, durationMs))
        val anim = getOrCreateTicker()
        if (!anim.isRunning) anim.start()
    }

    fun cancel(view: View, resetToZero: Boolean) {
        for (i in entries.indices.reversed()) {
            val v = entries[i].viewRef.get()
            if (v == null || v === view) {
                entries.removeAt(i)
                if (v === view && resetToZero && v.translationX != 0f) {
                    v.translationX = 0f
                }
            }
        }
        if (entries.isEmpty()) ticker?.takeIf { it.isRunning }?.cancel()
    }

    fun cancelAll(resetToZero: Boolean) {
        if (resetToZero) {
            for (i in entries.indices) {
                val v = entries[i].viewRef.get() ?: continue
                if (v.translationX != 0f) v.translationX = 0f
            }
        }
        entries.clear()
        ticker?.takeIf { it.isRunning }?.cancel()
    }

    private fun tick() {
        if (entries.isEmpty()) {
            ticker?.cancel()
            return
        }
        val now = SystemClock.uptimeMillis()
        for (i in entries.indices.reversed()) {
            val e = entries[i]
            val v = e.viewRef.get()
            if (v == null || !v.isAttachedToWindow) {
                entries.removeAt(i)
                continue
            }
            val elapsed = (now - e.startMs).coerceAtLeast(0L)
            if (elapsed >= e.durationMs) {
                if (v.translationX != 0f) v.translationX = 0f
                entries.removeAt(i)
            } else {
                val t = elapsed.toFloat() / e.durationMs.toFloat()
                v.translationX = e.startTx * (1f - interpolator.getInterpolation(t))
            }
        }
        if (entries.isEmpty()) ticker?.cancel()
    }
}
