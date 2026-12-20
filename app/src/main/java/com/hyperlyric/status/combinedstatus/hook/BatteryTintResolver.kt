package com.hyperlyric.status.combinedstatus.hook

/** Reuse a stable sample until a tint callback, native invalidation, audit or move across tint areas. */
internal class BatteryTintCache(private val read: () -> Int) {
    private var x = 0
    private var y = 0
    private var width = 0
    private var height = 0
    private var alpha = 0f
    private var shared = 0
    private var color = 0
    private var initialized = false
    private var transitioning = false

    fun sample(dirty: Boolean, x: Int, y: Int, width: Int, height: Int, alpha: Float, shared: Int): Int {
        if (initialized && !dirty && !transitioning && this.x == x && this.y == y &&
            this.width == width && this.height == height && this.alpha == alpha && this.shared == shared
        ) return color

        this.x = x
        this.y = y
        this.width = width
        this.height = height
        this.alpha = alpha
        this.shared = shared
        val next = read()
        // Follow a running fade on existing frames until the sampled color settles.
        transitioning = initialized && color != next
        initialized = true
        color = next
        return next
    }
}

/**
 * Resolves the authoritative foreground tint of a single `MiuiBatteryMeterView` instance from
 * HyperOS 4's own dark/light fields (updated by `DarkIconDispatcherImpl`, `CcStatusBarIcons`,
 * `CcFakeStatusBarIcons`, `MiuiQSHeaderView`, and `MiuiKeyguardStatusBarView`).
 *
 * Pure Kotlin bit-masking is used instead of `android.graphics.Color` so unit tests run directly
 * on the JVM without Android framework stubs.
 */
internal fun resolveBatteryNativeTint(
    useTint: Boolean,
    darkState: Int,
    lightColor: Int,
    darkColor: Int,
    tintColor: Int,
    darkIntensity: Float,
    inDarkArea: Boolean,
    percentTextColor: Int
): Int? {
    val hasNativeState = useTint ||
        darkState == 1 ||
        darkState == 2 ||
        hasOpaqueEnoughAlpha(lightColor) ||
        hasOpaqueEnoughAlpha(darkColor) ||
        hasOpaqueEnoughAlpha(tintColor)
    if (!hasNativeState) return null

    if (useTint) {
        // Matches MiuiBatteryMeterView.onDarkChangedInternal() when mUseTint == true:
        // color = DarkIconDispatcher.getTint(mTintAreas, this, mTintColor) (WHITE when outside areas).
        val resolved = if (inDarkArea) tintColor else OPAQUE_WHITE
        return normalizeOpaqueTint(resolved) ?: normalizeOpaqueTint(percentTextColor)
    }

    // Matches MiuiBatteryMeterView.onDarkChangedInternal() when mUseTint == false:
    // mDark == 2 (intensity > 0f) -> mDarkColor; mDark == 1 (intensity <= 0f) -> mLightColor.
    val resolved = when (darkState) {
        2 -> darkColor
        1 -> lightColor
        else -> if (inDarkArea && darkIntensity > 0f) darkColor else lightColor
    }
    return normalizeOpaqueTint(resolved)
        ?: normalizeOpaqueTint(percentTextColor)
        ?: if (inDarkArea) normalizeOpaqueTint(tintColor) else null
}

internal fun hasOpaqueEnoughAlpha(color: Int): Boolean =
    ((color ushr 24) and 0xFF) >= 0x40

internal fun normalizeOpaqueTint(color: Int): Int? =
    if (hasOpaqueEnoughAlpha(color)) (color or OPAQUE_ALPHA_MASK) else null

private const val OPAQUE_ALPHA_MASK = 0xFF000000.toInt()
private const val OPAQUE_WHITE = 0xFFFFFFFF.toInt()
