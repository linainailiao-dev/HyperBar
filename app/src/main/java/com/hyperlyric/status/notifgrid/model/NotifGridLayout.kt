package com.hyperlyric.status.notifgrid.model

import com.hyperlyric.status.common.model.NotifGridMode

import kotlin.math.ceil

/** One geometry for measurement, ordering and drawing. A cell or a +N badge is indivisible. */
internal class NotifGridLayout(config: NotifGridConfig, density: Float, private val count: Int) {
    companion object {
        const val NORMAL_ICON_DP = 15f
    }

    private val miniPx = config.miniIconSizeDp * density
    val cellGapPx = config.cellGapDp * density
    val groupGapPx = config.groupGapDp * density
    val pillPadPx = when (config.mode) {
        NotifGridMode.SINGLE_BADGE, NotifGridMode.PILL_2X2 -> 2.2f * density
        else -> 0f
    }
    private val badgeWidth = 19f * density
    private val singleBadge = config.mode == NotifGridMode.SINGLE_BADGE
    private val maxGroups = if (singleBadge) 1 else config.maxGroups.coerceIn(1, 3)

    // Only the last group can be partial. Count the fourth cell even if it later
    // becomes an inline +N badge, so reducing the budget cannot change the grid shape.
    class Cluster(
        val cells: Int, val columns: Int, val rows: Int,
        val iconPx: Float, val widthPx: Float, val heightPx: Float
    )

    private fun span(cells: Int, iconPx: Float) =
        cells * iconPx + (cells - 1) * cellGapPx + 2f * pillPadPx

    private val clusters = Array(minOf(maxGroups, (count + 3) / 4)) { index ->
        val cells = minOf(4, count - index * 4)
        val columns = when (cells) {
            1 -> 1
            2 -> if (config.compactTwoIcons) 2 else 1
            else -> 2
        }
        val rows = (cells + columns - 1) / columns
        // A 4+1 or 4+4+1 tail uses the same size as a lone smart-mode notification.
        // Keep standalone compact modes and the fourth-cell overflow badge unchanged.
        val normalIcon = cells == 1 && (index > 0 || config.mode == NotifGridMode.SMART_HYBRID)
        val iconPx = if (normalIcon) NORMAL_ICON_DP * density else miniPx
        Cluster(cells, columns, rows, iconPx, span(columns, iconPx), span(rows, iconPx))
    }

    fun cluster(index: Int): Cluster = clusters[index]
    val minimumWidthPx = ceil(clusters.firstOrNull()?.widthPx ?: 0f).toInt()

    data class Plan(
        val visibleClusterCount: Int = 0,
        val totalWidthPx: Int = 0,
        val overflowCount: Int = 0,
        val useSingleCellOverflow: Boolean = false,
        val overflowBadgeW: Float = 0f
    )

    // Use the renderer itself to enumerate reachable sizes, including the folded +N cell.
    // Two groups can be cheaper than one group plus a separate badge.
    fun slotWidths(padding: Int): List<Int> = buildList {
        var width = plan(Int.MAX_VALUE).totalWidthPx
        while (width > 0) {
            add(width + padding)
            width = plan(width - 1).totalWidthPx
        }
    }

    fun plan(budgetPx: Int): Plan {
        if (clusters.isEmpty() || budgetPx < minimumWidthPx) return Plan()
        for (n in clusters.size downTo 1) {
            val overflow = (count - n * 4).coerceAtLeast(0)
            val badge = if (overflow > 0) badgeWidth else 0f
            // All preceding groups are full. Round once, after adding the actual tail.
            val body = (n - 1) * (clusters[0].widthPx + groupGapPx) + clusters[n - 1].widthPx
            val width = ceil(body + if (overflow > 0) groupGapPx + badge else 0f).toInt()
            if (width <= budgetPx && !(singleBadge && overflow > 0)) {
                return Plan(n, width, overflow, overflowBadgeW = badge)
            }
        }
        // The first full group fits, but a trailing badge does not. Use its fourth cell.
        return Plan(1, minimumWidthPx, count - 3, useSingleCellOverflow = true)
    }
}
