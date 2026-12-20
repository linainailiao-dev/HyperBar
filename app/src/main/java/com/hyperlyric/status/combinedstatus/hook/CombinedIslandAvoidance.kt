package com.hyperlyric.status.combinedstatus.hook

import com.hyperlyric.status.combinedstatus.model.CombinedStatusConfig
import com.hyperlyric.status.combinedstatus.model.CombinedStyle
import com.hyperlyric.status.combinedstatus.model.Ios26Metrics
import com.hyperlyric.status.combinedstatus.model.SimMode
import kotlin.math.roundToInt

/**
 * Resolved layout budget for the combined right-side status bar when HyperOS Super Island is showing.
 * Reuses the exact screen-coordinate `islandRect` reported by `HyperOsStatusBarHook`.
 */
internal data class CombinedIslandFit(
    val effectiveConfig: CombinedStatusConfig,
    val hideNetwork: Boolean = false,
    val maxWidthPx: Int = Int.MAX_VALUE,
    val hidden: Boolean = false
)

internal fun CombinedIslandFit.isTrimmedFrom(base: CombinedStatusConfig): Boolean =
    hidden || hideNetwork || maxWidthPx != Int.MAX_VALUE || effectiveConfig != base

internal fun CombinedIslandFit.needsSeconds(orderVisible: Boolean): Boolean =
    orderVisible && !hidden && effectiveConfig.showSeconds

/** All updates between two measures use the same parent-constrained size, even while hidden. */
internal class CombinedIslandLayout(config: CombinedStatusConfig) {
    var fit = CombinedIslandFit(config)
        private set
    var heightLimitPx = 0
        private set
    var paddingPx = 0
        private set

    fun measure(desiredHeightPx: Int, resolvedHeightPx: Int, paddingPx: Int) {
        heightLimitPx = minOf(desiredHeightPx, resolvedHeightPx)
        this.paddingPx = paddingPx
    }

    fun update(
        config: CombinedStatusConfig,
        availableWidthPx: Int,
        density: Float,
        startInsetPx: Int = 0,
        baseShowNetwork: Boolean = true,
        networkSlotWidthOverride: Float? = null
    ): Boolean {
        // Spend spare width on the Duo inset before shrinking its square.
        val next = if (config.isDuo && availableWidthPx - heightLimitPx - paddingPx in 0 until startInsetPx) {
            CombinedIslandFit(config, maxWidthPx = availableWidthPx)
        } else {
            resolveCombinedIslandFit(
                config, availableWidthPx, heightLimitPx, paddingPx, density,
                baseShowNetwork, networkSlotWidthOverride
            )
        }
        if (next == fit) return false
        fit = next
        return true
    }
}

/**
 * Computes horizontal pixel budget between the Super Island's outer edge and the battery host's
 * resting anchor edge (matching `HyperOsStatusBarHook` / `HyperOsNotifGridHook` geometry, mirrored
 * for the right status bar cluster).
 *
 * Returns [Int.MAX_VALUE] when the Super Island is hidden, not yet measured, or does not overlap
 * this status bar vertically.
 */
internal fun computeRightAvailableWidthPx(
    islandShowing: Boolean,
    islandLeft: Int,
    islandTop: Int,
    islandRight: Int,
    islandBottom: Int,
    anchorEndX: Int,
    anchorTopY: Int,
    anchorBottomY: Int,
    isRtl: Boolean,
    density: Float,
    safetyMarginDp: Float = 4f
): Int {
    if (!islandShowing || islandRight <= islandLeft) return Int.MAX_VALUE
    if (islandBottom > islandTop && anchorBottomY > anchorTopY) {
        val verticalOverlap = anchorBottomY > islandTop && anchorTopY < islandBottom
        if (!verticalOverlap) return Int.MAX_VALUE
    }
    val safetyPx = (safetyMarginDp * density).roundToInt()
    val gap = if (!isRtl) {
        anchorEndX - islandRight - safetyPx
    } else {
        islandLeft - anchorEndX - safetyPx
    }
    return gap.coerceAtLeast(0)
}

/**
 * Progressively trims or scales the combined status bar to stay clear of the Super Island:
 * - iOS 26: Full -> Drop Signal -> Battery only -> Scale Battery -> Hide
 * - Capsule: Full -> Drop Seconds -> Compact (no inside text) -> Scale -> Hide
 * - Ring / Crescent: Full -> Scale -> Hide
 */
internal fun resolveCombinedIslandFit(
    config: CombinedStatusConfig,
    availableWidthPx: Int,
    heightLimitPx: Int,
    paddingPx: Int,
    density: Float,
    baseShowNetwork: Boolean = true,
    networkSlotWidthOverride: Float? = null
): CombinedIslandFit {
    if (!config.avoidIsland || availableWidthPx == Int.MAX_VALUE || heightLimitPx <= 0) {
        return CombinedIslandFit(effectiveConfig = config)
    }

    fun neededWidth(candidate: CombinedStatusConfig, hideNetwork: Boolean = false): Int =
        (heightLimitPx * candidate.aspect(
            showNetwork = baseShowNetwork && !hideNetwork,
            networkSlotWidthOverride = if (hideNetwork) null else networkSlotWidthOverride
        )).roundToInt() + paddingPx

    if (neededWidth(config) <= availableWidthPx) {
        return CombinedIslandFit(effectiveConfig = config)
    }

    return when (config.style) {
        CombinedStyle.IOS26 -> {
            val noSignal = if (config.active.sim != SimMode.NONE) {
                config.edit(CombinedStyle.IOS26) { it.copy(sim = SimMode.NONE) }
            } else {
                config
            }
            if (noSignal !== config && neededWidth(noSignal, hideNetwork = false) <= availableWidthPx) {
                return CombinedIslandFit(effectiveConfig = noSignal, hideNetwork = false)
            }
            if (baseShowNetwork && neededWidth(noSignal, hideNetwork = true) <= availableWidthPx) {
                return CombinedIslandFit(effectiveConfig = noSignal, hideNetwork = true)
            }
            val minBatteryWidthPx = (16f * density).roundToInt() + paddingPx
            if (availableWidthPx >= minBatteryWidthPx) {
                CombinedIslandFit(
                    effectiveConfig = noSignal,
                    hideNetwork = baseShowNetwork,
                    maxWidthPx = availableWidthPx
                )
            } else {
                CombinedIslandFit(
                    effectiveConfig = noSignal,
                    hideNetwork = baseShowNetwork,
                    maxWidthPx = 0,
                    hidden = true
                )
            }
        }

        CombinedStyle.CAPSULE -> {
            if (config.showSeconds) {
                val noSeconds = config.edit(CombinedStyle.CAPSULE) { it.copy(seconds = false) }
                if (neededWidth(noSeconds) <= availableWidthPx) {
                    return CombinedIslandFit(effectiveConfig = noSeconds)
                }
            }
            val compact = if (config.showTime || config.batteryInside) {
                config.edit(CombinedStyle.CAPSULE) { it.copy(clock = false, seconds = false, numbers = false) }
            } else {
                config
            }
            if (compact !== config && neededWidth(compact) <= availableWidthPx) {
                return CombinedIslandFit(effectiveConfig = compact)
            }
            val minCapsuleWidthPx = (16f * density).roundToInt() + paddingPx
            if (availableWidthPx >= minCapsuleWidthPx) {
                CombinedIslandFit(effectiveConfig = compact, maxWidthPx = availableWidthPx)
            } else {
                CombinedIslandFit(effectiveConfig = compact, maxWidthPx = 0, hidden = true)
            }
        }

        CombinedStyle.RING, CombinedStyle.CRESCENT -> {
            val minSquareWidthPx = (14f * density).roundToInt() + paddingPx
            if (availableWidthPx >= minSquareWidthPx) {
                CombinedIslandFit(effectiveConfig = config, maxWidthPx = availableWidthPx)
            } else {
                CombinedIslandFit(effectiveConfig = config, maxWidthPx = 0, hidden = true)
            }
        }
    }
}
