package com.hyperlyric.status.combinedstatus.hook

import android.animation.ValueAnimator
import android.graphics.Color
import android.os.SystemClock
import android.view.animation.PathInterpolator
import com.hyperlyric.status.combinedstatus.model.CombinedStyle
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import com.hyperlyric.status.combinedstatus.model.CombinedStatusConfig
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

    // Resolve once per host, including missing vendor fields. Don't walk the bridge caches every frame.
    private val levelField = HookBridge.findFieldOrNull(battery.javaClass, "mLevel")
    private val chargingField = HookBridge.findFieldOrNull(battery.javaClass, "mCharging")
    private val savingField = HookBridge.findFieldOrNull(battery.javaClass, "mPowerSave")
    private val aodField = HookBridge.findFieldOrNull(battery.javaClass, "mToAod")
    private val islandField = HookBridge.findFieldOrNull(battery.javaClass, "mIsAddBatteryIsland")
    private var wasShown = false
    private var measuredDirty = true
    private var clockSuppressed = false
    private var selfVisible = false
    private var alphaPositive = false
    private var lastNativeDirty = false
    private var nextAudit = 0L
    private var renderedConfig: CombinedStatusConfig? = null
    private var renderedTint = 0
    private var renderedTime = ""
    private var renderedDrop = -1f
    private var toAod = false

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
                if (battery.isShown) battery.invalidate()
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
        measuredDirty = true
        lastAllowed = scene.enabled(battery, config, isToAod())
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
            val phone = scene.location == BarLocation.PHONE
            if (!battery.isShown) {
                // A hidden battery itself must not leave its visible sibling network views masked.
                // An invisible ancestor, on the other hand, is only a temporary scene transition.
                if (wasShown && battery.visibility != View.VISIBLE) restore()
                if (phone && (wasShown || measuredDirty || selfVisible != (battery.visibility == View.VISIBLE) ||
                        alphaPositive != (battery.alpha > 0f) || lastNativeDirty != battery.isDirty)) {
                    // The shade may hide an ancestor, not the battery itself. Never release the clock
                    // based on ancestor visibility, and never render a hidden copy.
                    syncPhoneClock()
                    lastNativeDirty = battery.isDirty
                    measuredDirty = false
                }
                wasShown = false
                return true
            }
            val now = SystemClock.uptimeMillis()
            // Only audit on an existing draw, never schedule a frame to check for ROM clip resets.
            val audit = !wasShown || measuredDirty || now >= nextAudit
            wasShown = true
            measuredDirty = false
            if (audit) nextAudit = now + 500L
            val nativeDirty = audit || battery.isDirty || (phone && alphaPositive != (battery.alpha > 0f))
            if (nativeDirty) {
                toAod = isToAod()
                val enabled = scene.enabled(battery, owner.config, toAod)
                if (enabled != lastAllowed) {
                    lastAllowed = enabled
                    battery.requestLayout()
                }
                val level = if (enabled && measuredForMerge) level() else -1
                if (phone) syncPhoneClock(enabled, level)
                if (level !in 0..100 || battery.width <= 0 || battery.height <= 0) {
                    restore()
                    return true
                }
                val charging = chargingField.flag()
                val saving = savingField.flag()
                val old = snapshot
                if (old == null || old.battery != level || old.charging != charging || old.saver != saving ||
                    old.radio !== owner.radio) {
                    snapshot = StatusSnapshot(level, charging, saving, owner.radio)
                }
            }
            val state = snapshot ?: return true
            val resourcesChanged = renderedConfig !== owner.config || renderedTint != owner.tint ||
                renderedTime != owner.time || renderedDrop != drop || state.radio !== owner.radio
            if (nativeDirty || resourcesChanged || !overlayAdded) render(state)
            if (audit || clipped.size != battery.childCount) syncBatteryMasks()
            if (audit || slots.needsSync()) slots.sync()
        } catch (error: Throwable) {
            owner.fail(battery, error)
        }
        return true
    }

    private fun render(previous: StatusSnapshot) {
        val state = if (previous.radio === owner.radio) previous else previous.copy(radio = owner.radio)
        snapshot = state
        val config = owner.config
        val animateLabel = config.style == CombinedStyle.CAPSULE && config.active.numbers
        updateDrop(if (animateLabel) config.batteryInside else null)
        renderedConfig = config
        renderedTime = owner.time
        renderedTint = owner.tint
        renderedDrop = drop
        drawable.update(config, state, foreground(), renderedTime, drop)
        val top = (battery.height - height) / 2
        drawable.setBounds(battery.paddingLeft, top, battery.width - battery.paddingRight, top + height)
        if (!overlayAdded) {
            battery.overlay.add(drawable)
            overlayAdded = true
            if (scene.location == BarLocation.PHONE) owner.report("已合并 · 状态栏电池位")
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
            hasClockText = owner.time.isNotEmpty(),
            measuredForMerge = measuredForMerge,
            hasValidLevel = level in 0..100,
            hasLayout = overlayAdded || (battery.width > 0 && battery.height > 0),
            batterySelfVisible = battery.visibility == View.VISIBLE,
            batteryAlpha = battery.alpha,
            hiddenByIsland = enabled && owner.config.showTime && islandField.flag()
        )
        if (active == clockSuppressed) return
        clockSuppressed = active
        owner.setPhoneClock(this, active)
    }

    private fun foreground(): Int {
        if (toAod) return Color.WHITE
        // The phone bar consumes the exact same result as the lyric, including clock callbacks.
        // Shade and keyguard can have a different background, so sample their own copy first.
        val shared = owner.tint.takeIf { it != 0 }
        if (scene.location == BarLocation.PHONE && shared != null) return shared
        return textTint.sample(battery.parent as? View, header = scene.header) ?: shared ?: Color.WHITE
    }

    private fun restore() {
        updateDrop(null)
        snapshot = null
        if (clockSuppressed) {
            clockSuppressed = false
            owner.setPhoneClock(this, false)
        }
        if (!overlayAdded) return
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
    hiddenByIsland: Boolean
): Boolean = isPhoneLocation &&
    sceneEnabled &&
    showTime &&
    hasClockText &&
    measuredForMerge &&
    hasValidLevel &&
    hasLayout &&
    batterySelfVisible &&
    batteryAlpha > 0f &&
    !hiddenByIsland
