package com.hyperlyric.status.statusgrid.hook

import com.hyperlyric.status.common.model.NotifGridMode
import com.hyperlyric.status.statusgrid.model.StatusIconGridConfig
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

/** Pure layout plan computed for the 2x2 system status icon cluster. */
internal data class StatusIconGridPlan(
    val iconCount: Int = 0,
    val singleFullIcon: Boolean = false,
    val clusters: Int = 0,
    val useSingleCellOverflow: Boolean = false,
    val overflowCount: Int = 0,
    val miniPx: Float = 0f,
    val cellGapPx: Float = 0f,
    val groupGapPx: Float = 0f,
    val pillPadH: Float = 0f,
    val pillPadV: Float = 0f,
    val clusterWidthPx: Float = 0f,
    val clusterHeightPx: Float = 0f,
    val overflowBadgeW: Float = 0f,
    val totalWidthPx: Int = 0,
    val contentHeightPx: Int = 0,
    val fullIconSizePx: Float = 0f,
    val compactRow: Boolean = false
) {
    val drawPill: Boolean get() = pillPadH > 0f
    val overflowText: String get() = when {
        overflowCount <= 0 -> ""
        overflowCount > 9 -> "9+"
        else -> "+$overflowCount"
    }
}

/**
 * Computes the horizontal pixel budget between the Super Island's outer edge and the leading edge
 * of remaining native right-side icons (or battery), mirrored for LTR/RTL.
 * Returns [Int.MAX_VALUE] when the Super Island is hidden or does not overlap vertically.
 */
internal fun computeStatusGridAvailableWidthPx(
    islandShowing: Boolean,
    islandLeft: Int,
    islandTop: Int,
    islandRight: Int,
    islandBottom: Int,
    gridEndScreenX: Int,
    barTopY: Int,
    barBottomY: Int,
    isRtl: Boolean,
    density: Float,
    safetyMarginDp: Float = 4f
): Int {
    if (!islandShowing || islandRight <= islandLeft) return Int.MAX_VALUE
    if (islandBottom > islandTop && barBottomY > barTopY) {
        val verticalOverlap = barBottomY > islandTop && barTopY < islandBottom
        if (!verticalOverlap) return Int.MAX_VALUE
    }
    val safetyPx = (safetyMarginDp * density).roundToInt()
    val gap = if (!isRtl) {
        gridEndScreenX - islandRight - safetyPx
    } else {
        islandLeft - gridEndScreenX - safetyPx
    }
    return gap.coerceAtLeast(0)
}

/**
 * Resolves exact 2x2 cluster count, overflow badge, and measured bounds for [iconCount] system status icons
 * inside [maxAvailableWidthPx]. Automatically shrinks groups or hides when Super Island narrows space.
 */
internal fun computeStatusIconGridPlan(
    iconCount: Int,
    config: StatusIconGridConfig,
    maxAvailableWidthPx: Int,
    density: Float
): StatusIconGridPlan {
    if (iconCount <= 0 || maxAvailableWidthPx <= 0) return StatusIconGridPlan(iconCount = iconCount)

    // SMART_HYBRID: single system status icon stays crisp full size (~15dp).
    if (config.mode == NotifGridMode.SMART_HYBRID && iconCount == 1) {
        val iconSize = 15.5f * density
        val fullSize = ceil(iconSize).toInt()
        return if (fullSize <= maxAvailableWidthPx) {
            StatusIconGridPlan(
                iconCount = 1,
                singleFullIcon = true,
                fullIconSizePx = iconSize,
                clusters = 1,
                totalWidthPx = fullSize,
                contentHeightPx = fullSize
            )
        } else {
            StatusIconGridPlan(iconCount = 1)
        }
    }

    val miniPx = config.miniIconSizeDp * density
    val cellGapPx = config.cellGapDp * density
    val groupGapPx = config.groupGapDp * density
    val usePill = config.mode == NotifGridMode.PILL_2X2
    val pillPadH = if (usePill) 2.5f * density else 0f
    val pillPadV = if (usePill) 1.5f * density else 0f

    val gridInnerW = miniPx * 2f + cellGapPx
    val isSingleCompactRow = iconCount == 2 && config.compactTwoIcons
    val gridInnerH = if (isSingleCompactRow) miniPx else (miniPx * 2f + cellGapPx)
    val clusterW = gridInnerW + pillPadH * 2f
    val clusterH = gridInnerH + pillPadV * 2f

    if (config.mode == NotifGridMode.SINGLE_BADGE) {
        val totalW = ceil(clusterW).toInt()
        if (totalW > maxAvailableWidthPx) return StatusIconGridPlan(iconCount = iconCount)
        val overflow = (iconCount - 3).coerceAtLeast(0)
        return StatusIconGridPlan(
            iconCount = iconCount,
            clusters = 1,
            useSingleCellOverflow = iconCount > 4,
            compactRow = isSingleCompactRow,
            overflowCount = if (iconCount > 4) overflow else 0,
            miniPx = miniPx,
            cellGapPx = cellGapPx,
            groupGapPx = groupGapPx,
            pillPadH = pillPadH,
            pillPadV = pillPadV,
            clusterWidthPx = clusterW,
            clusterHeightPx = clusterH,
            totalWidthPx = totalW,
            contentHeightPx = ceil(clusterH).toInt()
        )
    }

    val desiredGroups = min(config.maxGroups.coerceIn(1, 3), ceil(iconCount / 4.0).toInt())
    var fittedGroups = 0
    for (g in desiredGroups downTo 1) {
        val w = g * clusterW + (g - 1) * groupGapPx
        if (ceil(w).toInt() <= maxAvailableWidthPx) {
            fittedGroups = g
            break
        }
    }

    if (fittedGroups == 0) return StatusIconGridPlan(iconCount = iconCount)

    val displayedCapacity = fittedGroups * 4
    val overflow = (iconCount - displayedCapacity).coerceAtLeast(0)
    var useSingleCellOverflow = false
    var overflowBadgeW = 0f

    if (overflow > 0) {
        val trailingBadgeEst = 17f * density + groupGapPx * 0.7f
        val withBadge = fittedGroups * clusterW + (fittedGroups - 1) * groupGapPx + trailingBadgeEst
        if (ceil(withBadge).toInt() <= maxAvailableWidthPx) {
            overflowBadgeW = trailingBadgeEst
        } else {
            // Fall back to placing "+N" in the 4th cell of the last cluster so zero extra width is needed.
            useSingleCellOverflow = true
        }
    }

    val totalW = ceil(
        fittedGroups * clusterW +
            (fittedGroups - 1) * groupGapPx +
            overflowBadgeW
    ).toInt()

    return StatusIconGridPlan(
        iconCount = iconCount,
        clusters = fittedGroups,
        useSingleCellOverflow = useSingleCellOverflow,
        compactRow = isSingleCompactRow,
        overflowCount = if (useSingleCellOverflow) (iconCount - (fittedGroups * 4 - 1)).coerceAtLeast(1) else overflow,
        miniPx = miniPx,
        cellGapPx = cellGapPx,
        groupGapPx = groupGapPx,
        pillPadH = pillPadH,
        pillPadV = pillPadV,
        clusterWidthPx = clusterW,
        clusterHeightPx = clusterH,
        overflowBadgeW = overflowBadgeW,
        totalWidthPx = totalW,
        contentHeightPx = ceil(clusterH).toInt()
    )
}
