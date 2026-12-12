package com.hyperlyric.status.combinedstatus.hook

import android.animation.ValueAnimator
import android.graphics.Color
import android.view.animation.PathInterpolator
import com.hyperlyric.status.combinedstatus.model.CombinedStyle
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import com.hyperlyric.status.combinedstatus.model.RadioState
import com.hyperlyric.status.combinedstatus.model.StatusSnapshot
import com.hyperlyric.status.combinedstatus.renderer.CombinedStatusDrawable
import com.hyperlyric.status.common.hook.HookBridge
import com.hyperlyric.status.common.systemui.StatusBarTextTint
import kotlin.math.roundToInt

/** One binding per real battery. The parent measures this exact child by reference. */
internal class BatteryHost(
    private val battery: ViewGroup,
    private val scene: BarScene,
    private val slots: NetworkSlots,
    private val owner: CombinedStatusHook
) : ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
    private val drawable = CombinedStatusDrawable()
    private val textTint = StatusBarTextTint()
    private val clipped = mutableMapOf<View, IconMask>()
    private var snapshot: StatusSnapshot? = null
    private var overlayAdded = false
    private var measuredForMerge = false
    private var lastAllowed = false
    private var height = 0
    private var drop = 0f
    private var dropTarget: Boolean? = null
    private var motion: ValueAnimator? = null

    private fun updateDrop(target: Boolean?) {
        val old = dropTarget
        if (old == target) return
        dropTarget = target
        motion?.cancel()
        motion = null
        val end = if (target == true) 1f else 0f
        if (old == null || target == null || !overlayAdded) {
            drop = end
            return
        }
        motion = ValueAnimator.ofFloat(drop, end).apply {
            duration = CombinedStatusDrawable.DROP_MS.toLong()
            interpolator = PathInterpolator(.4f, 0f, .2f, 1f)
            addUpdateListener {
                drop = it.animatedValue as Float
                battery.invalidate()
            }
            start()
        }
    }

    init {
        battery.addOnAttachStateChangeListener(this)
        battery.viewTreeObserver.addOnPreDrawListener(this)
    }

    fun afterMeasure(widthSpec: Int, heightSpec: Int) {
        measuredForMerge = false
        val config = owner.config
        lastAllowed = scene.enabled(battery, config)
        // INVISIBLE headers are measured before the pull-down or unlock animation;
        // becoming VISIBLE need not trigger another onMeasure.
        if (!lastAllowed) return
        val density = battery.resources.displayMetrics.density
        val desired = (config.active.heightDp * density).roundToInt()
        val padding = battery.paddingLeft + battery.paddingRight
        val limit = minOf(desired, View.resolveSize(desired, heightSpec))
        val available = View.resolveSize((limit * config.aspect).roundToInt() + padding, widthSpec)
        // Compact headers may cap the battery width. Fit the same drawing inside that slot.
        height = minOf(limit, ((available - padding) / config.aspect).roundToInt())
        if (height <= 0) return
        val measuredHeight = View.resolveSize(maxOf(battery.measuredHeight, height), heightSpec)
        owner.setSize(battery, available, measuredHeight)
        measuredForMerge = true
    }

    override fun onPreDraw(): Boolean {
        try {
            val enabled = scene.enabled(battery, owner.config)
            if (enabled != lastAllowed) {
                lastAllowed = enabled
                battery.requestLayout()
            }
            val level = HookBridge.getIntField(battery, "mLevel", -1)
            if (enabled && measuredForMerge && level in 0..100 && battery.isShown && battery.width > 0 && battery.height > 0) {
                render(level, owner.radio)
            } else restore()
        } catch (error: Throwable) {
            owner.fail(battery, error)
        }
        return true
    }

    private fun render(level: Int, radio: RadioState) {
        val charging = HookBridge.getBooleanField(battery, "mCharging")
        val saving = HookBridge.getBooleanField(battery, "mPowerSave")
        val old = snapshot
        if (old == null || old.battery != level || old.charging != charging || old.saver != saving || old.radio != radio) {
            snapshot = StatusSnapshot(level, charging, saving, radio)
        }
        val config = owner.config
        val animateLabel = config.style == CombinedStyle.CAPSULE && config.active.numbers
        updateDrop(if (animateLabel) config.batteryInside else null)
        drawable.update(config, snapshot ?: return, foreground(), owner.time, drop)
        val top = (battery.height - height) / 2
        drawable.setBounds(battery.paddingLeft, top, battery.width - battery.paddingRight, top + height)
        if (!overlayAdded) {
            battery.overlay.add(drawable)
            overlayAdded = true
            if (scene.location == BarLocation.PHONE) owner.report("已合并 · 状态栏电池位")
        }
        // Preserve native visibility/alpha animations. The battery itself stays in its original parent.
        for (i in 0 until battery.childCount) {
            val child = battery.getChildAt(i)
            clipped.getOrPut(child) { IconMask(child) }.apply()
        }
        slots.sync()
        if (scene.location == BarLocation.PHONE) {
            owner.setPhoneClock(this, config.showTime && owner.time.isNotEmpty() && battery.alpha > 0f)
        }
    }

    private fun foreground(): Int {
        if (HookBridge.getBooleanField(battery, "mToAod")) return Color.WHITE
        // The phone bar consumes the exact same result as the lyric, including clock callbacks.
        // Shade and keyguard can have a different background, so sample their own copy first.
        val shared = owner.tint.takeIf { it != 0 }
        if (scene.location == BarLocation.PHONE && shared != null) return shared
        return textTint.sample(battery.parent as? View, header = scene.header) ?: shared ?: Color.WHITE
    }

    private fun restore() {
        updateDrop(null)
        if (!overlayAdded) return
        if (scene.location == BarLocation.PHONE) owner.setPhoneClock(this, false)
        textTint.reset()
        overlayAdded = false
        battery.overlay.remove(drawable)
        clipped.values.forEach { it.restore() }
        clipped.clear()
        slots.restore()
    }

    fun dispose() {
        battery.removeOnAttachStateChangeListener(this)
        val tree = battery.viewTreeObserver
        if (tree.isAlive) tree.removeOnPreDrawListener(this)
        restore()
        battery.requestLayout()
    }

    override fun onViewAttachedToWindow(v: View) = Unit
    override fun onViewDetachedFromWindow(v: View) = owner.detach(battery)
}
