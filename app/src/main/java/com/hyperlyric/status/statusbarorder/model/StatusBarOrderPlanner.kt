package com.hyperlyric.status.statusbarorder.model

import kotlin.math.roundToInt

internal data class BatteryShiftResult(
    val afterIconOffsetPx: Int,
    val batteryTargetLeftPx: Int
)

internal data class ZoneBounds(
    val leftStart: Int,
    val leftEnd: Int,
    val rightStart: Int,
    val rightEnd: Int
)

internal data class LayoutPieceInput(
    val id: Int,
    val item: StatusBarItem,
    val width: Int,
    val gapStart: Int = 0,
    val gapEnd: Int = 0,
    val flexible: Boolean = false,
    val minWidth: Int = 0,
    val isPlaceholder: Boolean = false,
    // Only STATUS_ICONS needs its SystemUI slot to distinguish different icons in one group.
    val iconSlot: String? = null,
    val gridWidths: List<Int> = emptyList(),
    val fixedGap: Boolean = false
)

internal data class LayoutPieceOutput(
    val id: Int,
    val targetLeftPx: Int,
    val visible: Boolean,
    val allocatedWidthPx: Int
)

/** Capture the native measurement before the hook narrows the strip. Empty strips release it. */
internal class NativeNotificationDemand {
    private var preferredPx = 0
    private var count = 0

    fun measured(widthPx: Int, childCount: Int, previousBudget: Int) {
        if (childCount == 0 || count != childCount || previousBudget < 0 || widthPx != previousBudget ||
            widthPx > preferredPx
        ) {
            preferredPx = if (childCount == 0) 0 else widthPx.coerceAtLeast(0)
        }
        count = childCount
    }

    fun desired(currentWidth: Int, minimum: Int): Int = when {
        count == 0 -> 0
        preferredPx > 0 -> preferredPx
        else -> maxOf(currentWidth, minimum) // A new icon may still be measured against a zero slot.
    }
}

/** Resting phone clock geometry, relative to the system_icons edge that HyperOS mirrors. */
internal data class MirrorClockSlot(
    val endInsetPx: Int,
    val widthPx: Int,
    val innerGapPx: Int,
    val isRtl: Boolean,
    val rightOrder: List<StatusBarItem>
) {
    /** Only SHADE (0) mirrors the unlocked phone. Reject stale orders and unknown sources. */
    fun matches(statusBarState: Int, config: StatusBarOrderConfig, rtl: Boolean): Boolean =
        statusBarState == 0 && config.enabled && config.rightOrder == rightOrder && isRtl == rtl
}

internal data class DropTarget(
    val side: BarSide,
    val index: Int
)

/**
 * Pure layout-ordering & cross-list drag helpers for HyperOS 4 status bars.
 * Kept free of `android.view.*` types so every edge case runs in offline JVM unit tests.
 */
internal object StatusBarOrderPlanner {

    /** Intersect, do not add: operator/privacy reservations may already include this inset. */
    fun preserveOuterInsets(base: ZoneBounds, width: Int, start: Int, end: Int, rtl: Boolean): ZoneBounds {
        val left = (if (rtl) end else start).coerceIn(base.leftStart, base.leftEnd)
        val right = (width - if (rtl) start else end).coerceIn(base.rightStart, base.rightEnd)
        return if (left == base.leftStart && right == base.rightEnd) base
        else base.copy(leftStart = left, rightEnd = right)
    }

    /** Parent geometry only: a child may already carry a previous reorder offset. */
    fun nativeOuterInset(
        hostLeft: Int, hostWidth: Int, contentsWidth: Int, fromRight: Boolean,
        hostPadding: Int, firstMargin: Int, fallback: Int
    ): Int {
        if (hostWidth <= 0 || hostLeft < 0 || hostLeft + hostWidth > contentsWidth) return fallback
        val edge = if (fromRight) contentsWidth - hostLeft - hostWidth else hostLeft
        return maxOf(fallback, edge + hostPadding + firstMargin)
    }

    /** Native status icons are end-aligned in their own host. The battery is a sibling,
     * not another icon: the space between those slots is already in the host layout. */
    fun nativeBatteryGap(
        hostWidth: Int, endPadding: Int, batteryWidth: Int,
        iconsLeft: Int, iconsWidth: Int, iconsEndPadding: Int, isRtl: Boolean, fallback: Int
    ): Int {
        if (hostWidth <= 0 || iconsWidth <= 0 || batteryWidth <= 0) return fallback
        val iconsEnd = if (isRtl) hostWidth - iconsLeft else iconsLeft + iconsWidth
        val gap = hostWidth - endPadding - batteryWidth - iconsEnd + iconsEndPadding
        // Ignore stale frames while the two hosts are being measured independently.
        return gap.takeIf { it in 0..maxOf(fallback * 2, iconsEndPadding) } ?: fallback
    }

    fun classifyRightSlot(slot: String?, simpleName: String?): StatusBarItem = when {
        slot == "network_speed" || simpleName == "NetworkSpeedView" -> StatusBarItem.NETWORK_SPEED
        slot == "mobile" || slot == "demo_mobile" || slot == "no_sim" ||
            simpleName == "ModernStatusBarMobileView" -> StatusBarItem.MOBILE_SIGNAL
        slot == "wifi" || slot == "demo_wifi" ||
            simpleName == "ModernStatusBarWifiView" -> StatusBarItem.WIFI
        else -> StatusBarItem.STATUS_ICONS
    }

    /**
     * Slot-preserving permutation for the fast same-side `phone_status_bar_left_container` path.
     * Same-item views (e.g. `clock` + `BilingualLyricView`) travel together as one unit while
     * unmanaged siblings stay anchored. Exact involution on toggle.
     */
    fun computeLeftPermutation(
        blocks: List<StatusBarItem?>,
        targetOrder: List<StatusBarItem>
    ): IntArray? {
        val grouped = LinkedHashMap<StatusBarItem, MutableList<Int>>()
        for (i in blocks.indices) {
            val block = blocks[i] ?: continue
            grouped.getOrPut(block) { ArrayList(2) }.add(i)
        }
        if (grouped.size < 2) return null

        val desiredBlocks = targetOrder.filter { it in grouped }
        if (desiredBlocks.size < 2) return null

        val firstIndexOf = HashMap<StatusBarItem, Int>(grouped.size)
        for ((block, indices) in grouped) firstIndexOf[block] = indices[0]

        val out = IntArray(blocks.size)
        var cursor = 0
        var nextDesired = 0
        for (i in blocks.indices) {
            val block = blocks[i]
            if (block == null) {
                out[cursor++] = i
            } else if (firstIndexOf[block] == i) {
                val chosen = desiredBlocks[nextDesired++]
                for (m in grouped.getValue(chosen)) out[cursor++] = m
            }
        }
        return if (isIdentity(out)) null else out
    }

    /**
     * Stable source-index permutation for the fast same-side `MiuiStatusIconContainer` path.
     */
    fun computeRightIconPermutation(
        blocks: List<StatusBarItem>,
        iconOrder: List<StatusBarItem>
    ): IntArray? {
        if (blocks.size < 2 || iconOrder == StatusBarOrderConfig.DEFAULT_FAST_RIGHT_ICONS) return null
        val rank = IntArray(StatusBarItem.entries.size) { iconOrder.size }
        for (i in iconOrder.indices) rank[iconOrder[i].ordinal] = i

        val order = IntArray(blocks.size) { it }
        for (i in 1 until order.size) {
            val key = order[i]
            val keyRank = rank[blocks[key].ordinal]
            var j = i - 1
            while (j >= 0 && rank[blocks[order[j]].ordinal] > keyRank) {
                order[j + 1] = order[j]
                j--
            }
            order[j + 1] = key
        }
        return if (isIdentity(order)) null else order
    }

    /**
     * Restores `current[0 until currentCount]` back to `saved`'s relative identity order.
     * Any item removed synchronously during `onLayout` is omitted; newly added items are appended.
     */
    fun <T> restoreSnapshotOrder(
        current: Array<T?>,
        currentCount: Int,
        saved: Array<T?>,
        scratch: Array<T?>
    ): Boolean {
        if (currentCount <= 0 || current.size < currentCount || scratch.size < currentCount) return false
        var outIdx = 0
        for (i in saved.indices) {
            val item = saved[i] ?: continue
            if (indexOfIdentity(current, currentCount, item) >= 0) {
                scratch[outIdx++] = item
            }
        }
        if (outIdx < currentCount) {
            for (i in 0 until currentCount) {
                val item = current[i] ?: continue
                if (indexOfIdentity(scratch, outIdx, item) < 0) {
                    scratch[outIdx++] = item
                }
            }
        }
        if (outIdx != currentCount) return false
        var changed = false
        for (i in 0 until currentCount) {
            if (current[i] !== scratch[i]) {
                current[i] = scratch[i]
                changed = true
            }
            scratch[i] = null
        }
        return changed
    }

    fun shouldSwapBatterySpace(
        batteryVisible: Boolean,
        isHideBattery: Boolean,
        privacyStateName: String?,
        batteryWidth: Int,
        batteryIsLast: Boolean
    ): Boolean {
        if (batteryIsLast || !batteryVisible || isHideBattery || batteryWidth <= 0) return false
        return !isPrivacyShowing(privacyStateName)
    }

    fun isPrivacyShowing(privacyStateName: String?): Boolean =
        privacyStateName == "START_SHOW_PRIVACY" || privacyStateName == "COMPLETE_SHOW_PRIVACY"

    fun computeBatteryShift(
        isRtl: Boolean,
        containerWidth: Int,
        paddingStart: Int,
        paddingEnd: Int,
        statusLeft: Int,
        batteryWidth: Int,
        afterMinLeft: Int,
        afterMaxRight: Int,
        hasVisibleAfter: Boolean
    ): BatteryShiftResult {
        val bw = batteryWidth.coerceAtLeast(0)
        if (!isRtl) {
            val nativeLeft = (containerWidth - paddingEnd - bw).coerceAtLeast(paddingStart)
            if (!hasVisibleAfter || bw == 0) return BatteryShiftResult(0, nativeLeft)
            val targetLeft = (statusLeft + afterMinLeft).coerceIn(paddingStart, nativeLeft)
            return BatteryShiftResult(afterIconOffsetPx = bw, batteryTargetLeftPx = targetLeft)
        }
        val nativeLeft = paddingEnd
        val maxLeft = (containerWidth - paddingStart - bw).coerceAtLeast(nativeLeft)
        if (!hasVisibleAfter || bw == 0) return BatteryShiftResult(0, nativeLeft)
        val targetLeft = (statusLeft + afterMaxRight - bw).coerceIn(nativeLeft, maxLeft)
        return BatteryShiftResult(afterIconOffsetPx = -bw, batteryTargetLeftPx = targetLeft)
    }

    fun computeNotifAreaMaxWidth(
        containerWidth: Int,
        paddingStart: Int,
        paddingEnd: Int,
        occupiedSiblingWidth: Int
    ): Int = (containerWidth - paddingStart - paddingEnd - occupiedSiblingWidth).coerceAtLeast(0)

    /**
     * Computes usable `[leftStart, leftEnd]` and `[rightStart, rightEnd]` ranges in physical X
     * inside `status_bar_contents` (or `keyguard_status_bar_content`), accounting for cutout,
     * optional Super Island overlap, leading carrier/operator reserve, and trailing privacy reserve.
     */
    fun computeZoneBounds(
        totalWidth: Int,
        paddingLeft: Int,
        paddingRight: Int,
        hasCutout: Boolean,
        cutoutLeft: Int,
        cutoutRight: Int,
        islandShowing: Boolean,
        islandLeft: Int,
        islandRight: Int,
        islandGapPx: Int,
        leadingLeftReservePx: Int,
        trailingRightReservePx: Int
    ): ZoneBounds {
        val outerLeft = (paddingLeft + leadingLeftReservePx.coerceAtLeast(0)).coerceIn(0, totalWidth)
        val outerRight = (totalWidth - paddingRight - trailingRightReservePx.coerceAtLeast(0)).coerceIn(outerLeft, totalWidth)
        val mid = (outerLeft + outerRight) / 2
        var lEnd = if (hasCutout) cutoutLeft.coerceIn(outerLeft, outerRight) else mid
        var rStart = if (hasCutout) cutoutRight.coerceIn(lEnd, outerRight) else mid
        if (islandShowing && islandRight > islandLeft) {
            val gap = islandGapPx.coerceAtLeast(0)
            lEnd = minOf(lEnd, (islandLeft - gap).coerceAtLeast(outerLeft))
            rStart = maxOf(rStart, (islandRight + gap).coerceAtMost(outerRight))
        }
        if (rStart < lEnd) {
            val split = (lEnd + rStart) / 2
            lEnd = split
            rStart = split
        }
        return ZoneBounds(outerLeft, lEnd, rStart, outerRight)
    }

    /**
     * Fit the clock on the edge it moves away from, not by inserting a negative spacer.
     * Inputs belong to this pass only. Both the flexible width budgets and actual placement
     * consume the resulting gaps and widths. Returns the signed inset of the outer edge.
     */
    fun fitZone(
        pieces: MutableList<LayoutPieceInput>,
        zoneWidth: Int,
        endZone: Boolean,
        isRtl: Boolean,
        clockOffsetXPx: Int,
        edgeRoomPx: Int,
        minGapPx: Int,
        island: Boolean
    ): Int {
        if (pieces.isEmpty() || (!island && clockOffsetXPx == 0)) return 0
        var required = 0
        var clock = -1
        for (i in pieces.indices) {
            val p = pieces[i]
            if (p.item == StatusBarItem.CLOCK && !p.flexible) clock = i
            required += p.gapStart + p.gapEnd + if (p.flexible) minOf(p.width, p.minWidth) else p.width
        }
        // Each gap belongs to the later item in logical order (also in RTL).
        fun gap(i: Int): Int = if (isRtl) pieces[i].gapEnd else pieces[i].gapStart
        fun setGap(i: Int, width: Int) {
            val p = pieces[i]
            required += width - gap(i)
            pieces[i] = if (isRtl) p.copy(gapEnd = width) else p.copy(gapStart = width)
        }

        val edgeRoom = edgeRoomPx.coerceAtLeast(0)
        var inset = 0
        if (clock >= 0 && clockOffsetXPx != 0) {
            val fromRight = endZone != isRtl
            val inward = if (fromRight) -clockOffsetXPx else clockOffsetXPx
            val spare = (zoneWidth - required).coerceAtLeast(0)
            if (clock == (if (endZone) pieces.lastIndex else 0)) {
                inset = inward.coerceIn(-edgeRoom, spare)
            } else {
                val index = if (endZone) clock + 1 else clock
                val oldGap = gap(index)
                val closable = (oldGap - minGapPx).coerceAtLeast(0)
                setGap(index, oldGap + inward.coerceIn(-closable, spare))
            }
        }
        if (!island || required + inset <= zoneWidth) return inset

        // Tighten internal gaps only. Borrowing from the outer inset before packZone
        // drops icons would pin the surviving clock/battery against the screen edge.
        fun slack(i: Int) = if (pieces[i].fixedGap) 0 else (gap(i) - minGapPx).coerceAtLeast(0)
        var availableGaps = 0
        for (i in 1 until pieces.size) availableGaps += slack(i)
        var take = minOf(required + inset - zoneWidth, availableGaps)
        for (i in 1 until pieces.size) {
            if (take == 0) break
            val room = slack(i)
            if (room == 0) continue
            val delta = (take * room.toFloat() / availableGaps).roundToInt().coerceAtMost(room)
            if (delta != 0) setGap(i, gap(i) - delta)
            availableGaps -= room
            take -= delta
        }
        return inset
    }

    /**
     * Plans exact physical X coordinates for the unified dual-zone layout.
     * In LTR: `leftPieces` pack left-to-right from `bounds.leftStart`; `rightPieces` pack
     * right-to-left ending at `bounds.rightEnd`. In RTL, `leftPieces` are the start side (physical
     * right, packing right-to-left) and `rightPieces` are the end side (physical left, packing left-to-right).
     */
    fun planDualZoneLayout(
        isRtl: Boolean,
        bounds: ZoneBounds,
        leftPieces: List<LayoutPieceInput>,
        rightPieces: List<LayoutPieceInput>
    ): List<LayoutPieceOutput> {
        val out = ArrayList<LayoutPieceOutput>(leftPieces.size + rightPieces.size)
        if (!isRtl) {
            packZone(bounds.leftStart, bounds.leftEnd, leftPieces, packFromRight = false, out = out)
            packZone(bounds.rightStart, bounds.rightEnd, rightPieces, packFromRight = true, out = out)
        } else {
            // RTL mirror: logical start (leftOrder) starts at rightEnd moving left; logical end (rightOrder) ends at leftStart moving right.
            packZone(bounds.rightStart, bounds.rightEnd, leftPieces, packFromRight = true, reverseVisual = true, out = out)
            packZone(bounds.leftStart, bounds.leftEnd, rightPieces, packFromRight = false, reverseVisual = true, out = out)
        }
        return out
    }

    /** Space actually occupied after gap trimming, overflow removal and discrete grid packing. */
    fun slotBudget(
        bounds: ZoneBounds, side: BarSide, isRtl: Boolean, pieces: List<LayoutPieceInput>,
        outputs: List<LayoutPieceOutput>, item: StatusBarItem
    ): Int {
        val fromRight = (side == BarSide.RIGHT) != isRtl
        val width = if (fromRight) bounds.rightEnd - bounds.rightStart else bounds.leftEnd - bounds.leftStart
        var first = Int.MAX_VALUE
        var last = Int.MIN_VALUE
        var slot = 0
        for (piece in pieces) {
            val result = outputs.getOrNull(piece.id)?.takeIf { it.id == piece.id }
                ?: outputs.firstOrNull { it.id == piece.id } ?: continue
            if (piece.item == item) {
                if (!result.visible) return 0
                slot = result.allocatedWidthPx
                if (piece.gridWidths.isNotEmpty()) return slot
            }
            if (!result.visible) continue
            first = minOf(first, result.targetLeftPx)
            last = maxOf(last, result.targetLeftPx + result.allocatedWidthPx)
        }
        val span = if (first == Int.MAX_VALUE) 0 else last - first
        return slot + (width - span).coerceAtLeast(0)
    }

    /** A minimum-size probe is never placed or animated. Only solve overflow when necessary. */
    fun probeLyricBudget(
        bounds: ZoneBounds, side: BarSide, isRtl: Boolean, pieces: List<LayoutPieceInput>
    ): Int {
        val fromRight = (side == BarSide.RIGHT) != isRtl
        val width = if (fromRight) bounds.rightEnd - bounds.rightStart else bounds.leftEnd - bounds.leftStart
        var remaining = width
        var minimum = 0
        for (piece in pieces) {
            remaining -= piece.gapStart + piece.gapEnd
            if (piece.item == StatusBarItem.LYRIC) minimum = piece.minWidth else remaining -= piece.width
        }
        if (remaining >= minimum) return remaining
        if (width < minimum) return 0
        val outputs = ArrayList<LayoutPieceOutput>(pieces.size)
        packZone(0, width, pieces, fromRight, isRtl, outputs)
        return slotBudget(bounds, side, isRtl, pieces, outputs, StatusBarItem.LYRIC)
    }

    /** Use the final, allocated clock, never a dropped piece. */
    fun mirrorClockSlot(
        isRtl: Boolean,
        rightOrder: List<StatusBarItem>,
        systemIconsLeftPx: Int,
        systemIconsWidthPx: Int,
        firstRightId: Int,
        clockId: Int,
        outputs: List<LayoutPieceOutput>,
        defaultGapPx: Int
    ): MirrorClockSlot? {
        if (systemIconsWidthPx <= 0 || clockId < firstRightId || StatusBarItem.CLOCK !in rightOrder) return null
        // Dual layout emits one output per view in input order, including hidden pieces.
        val clock = outputs.getOrNull(clockId) ?: return null
        if (clock.id != clockId || !clock.visible || clock.allocatedWidthPx <= 0) return null
        val left = clock.targetLeftPx
        val right = left + clock.allocatedWidthPx
        val inset = if (isRtl) left - systemIconsLeftPx else systemIconsLeftPx + systemIconsWidthPx - right
        var gap = defaultGapPx
        for (i in clockId - 1 downTo firstRightId) {
            val previous = outputs[i]
            if (!previous.visible) continue
            gap = if (isRtl) previous.targetLeftPx - right
                else left - previous.targetLeftPx - previous.allocatedWidthPx
            break
        }
        return MirrorClockSlot(inset, clock.allocatedWidthPx, gap.coerceAtLeast(0), isRtl, rightOrder)
    }

    fun planSingleEndZoneLayout(
        isRtl: Boolean,
        zoneStart: Int,
        zoneEnd: Int,
        pieces: List<LayoutPieceInput>,
        mirrorClock: MirrorClockSlot? = null,
        containerWidthPx: Int = zoneEnd
    ): List<LayoutPieceOutput> {
        val out = ArrayList<LayoutPieceOutput>(pieces.size)
        if (!isRtl) {
            packZone(zoneStart, zoneEnd, pieces, packFromRight = true, out = out)
        } else {
            packZone(zoneStart, zoneEnd, pieces, packFromRight = false, reverseVisual = true, out = out)
        }
        // A fake status bar is sized to the original system_icons, which never contained
        // MiuiClock. Reserve its slot AFTER overflow selection: the unclipped mirror can
        // extend inward beyond its local bounds without evicting a signal or the battery.
        val slot = mirrorClock ?: return out
        if (slot.isRtl != isRtl || containerWidthPx <= 0) return out
        val clockIndex = slot.rightOrder.indexOf(StatusBarItem.CLOCK)
        if (clockIndex < 0) return out
        val clockLeft = if (isRtl) slot.endInsetPx else containerWidthPx - slot.endInsetPx - slot.widthPx
        val clockRight = clockLeft + slot.widthPx
        var shift = 0
        for (i in out.indices.reversed()) {
            val piece = out[i]
            if (!piece.visible) continue
            if (shift == 0) {
                val left = piece.targetLeftPx
                val right = left + piece.allocatedWidthPx
                // The mirror may have different icons or battery widths. Keep only the
                // outer suffix that actually fits; move the rest together, preserving gaps.
                val afterClock = slot.rightOrder.indexOf(pieces[i].item) > clockIndex
                val fitsOuterEdge = if (isRtl) right <= clockLeft else left >= clockRight
                if (afterClock && fitsOuterEdge) continue
                shift = if (isRtl) (clockRight + slot.innerGapPx - left).coerceAtLeast(0)
                    else (clockLeft - slot.innerGapPx - right).coerceAtMost(0)
                if (shift == 0) break
            }
            out[i] = piece.copy(targetLeftPx = piece.targetLeftPx + shift)
        }
        return out
    }

    private fun packZone(
        zoneStart: Int,
        zoneEnd: Int,
        pieces: List<LayoutPieceInput>,
        packFromRight: Boolean,
        reverseVisual: Boolean = false,
        out: MutableList<LayoutPieceOutput>
    ) {
        if (pieces.isEmpty()) return
        val avail = (zoneEnd - zoneStart).coerceAtLeast(0)
        val n = pieces.size
        val visible = BooleanArray(n) { pieces[it].width > 0 || pieces[it].flexible }
        val allocW = IntArray(n) { pieces[it].width.coerceAtLeast(0) }

        // Gaps adjoining a padded grid may give up their spare space before an entire
        // group is dropped. Never tighten the iOS signal / type / battery gaps.
        val gaps = IntArray(n) { pieces[it].gapStart + pieces[it].gapEnd }
        fun span(i: Int): Int = if (!visible[i]) 0 else gaps[i] + allocW[i]
        fun totalSpan(): Int {
            var sum = 0
            var first = true
            for (i in 0 until n) {
                if (!visible[i]) continue
                // The gap before a new first item disappeared with the preceding item.
                sum += if (first && i > 0) allocW[i] else span(i)
                first = false
            }
            return sum
        }

        // First drop flexible pieces with 0 desired width.
        for (i in 0 until n) {
            if (visible[i] && allocW[i] == 0) visible[i] = false
        }

        // Step 0: Drop invisible placeholders first (innermost-first) so a hidden slot (e.g.
        // MiuiClock hidden with View.INVISIBLE while the shade is expanded) keeps its slot
        // when space permits, without shrinking flexible views or evicting visible icons.
        var excess = totalSpan() - avail
        if (excess > 0) {
            val innermost = if (packFromRight != reverseVisual) (0 until n) else (n - 1 downTo 0)
            for (i in innermost) {
                if (excess <= 0) break
                if (!visible[i] || !pieces[i].isPlaceholder) continue
                excess -= span(i)
                visible[i] = false
                allocW[i] = 0
            }
        }

        val grid = pieces.indexOfFirst { it.gridWidths.isNotEmpty() }
        if (grid >= 0 && visible[grid] && excess > 0) {
            excess = totalSpan() - avail
            val next = (grid + 1 until n).firstOrNull { visible[it] }
            val before = if ((0 until grid).any { visible[it] } && !pieces[grid].fixedGap) gaps[grid] else 0
            val after = if (next != null && !pieces[next].fixedGap) gaps[next] else 0
            val spare = before + after
            // Only spend spacing if it buys another full group or badge.
            val budget = allocW[grid] - excess
            val fit = pieces[grid].gridWidths.firstOrNull { it <= budget + spare }
            if (fit != null && fit > budget) {
                val take = fit - budget
                val first = (take / 2).coerceIn(maxOf(0, take - after), minOf(before, take))
                gaps[grid] -= first
                if (next != null) gaps[next] -= take - first
                excess -= take
            }
        }

        // Step 1: Shrink flexible pieces (notifications / lyric) before hiding anything.
        if (excess > 0) {
            for (i in n - 1 downTo 0) {
                if (excess <= 0) break
                val p = pieces[i]
                if (!visible[i] || !p.flexible) continue
                val shrinkable = (allocW[i] - p.minWidth).coerceAtLeast(0)
                if (shrinkable >= excess) {
                    allocW[i] -= excess
                    excess = 0
                } else {
                    allocW[i] -= shrinkable
                    excess -= shrinkable
                }
                if (allocW[i] < p.minWidth || allocW[i] == 0) {
                    val freed = span(i)
                    visible[i] = false
                    allocW[i] = 0
                    excess -= freed
                }
            }
        }

        // Step 2: If still overflowing, drop the lowest-priority piece; break ties by dropping the
        // piece closest to the center cutout (innermost edge).
        while (totalSpan() > avail) {
            var dropIdx = -1
            var bestPrio = Int.MAX_VALUE
            var bestInnerDist = Int.MAX_VALUE
            for (i in 0 until n) {
                if (!visible[i]) continue
                val p = pieces[i]
                val prio = p.item.overflowPriority
                // Inner edge is near `n - 1` for start-side (left) and near `0` for end-side (right).
                val innerDist = if (packFromRight != reverseVisual) i else (n - 1 - i)
                if (prio < bestPrio || (prio == bestPrio && innerDist < bestInnerDist)) {
                    bestPrio = prio
                    bestInnerDist = innerDist
                    dropIdx = i
                }
            }
            if (dropIdx < 0) break
            visible[dropIdx] = false
            allocW[dropIdx] = 0
        }

        if (grid >= 0 && visible[grid]) {
            // Reclaim space after drops, then pack neighbours against real ink, not the
            // arbitrary pixel budget that caused the renderer to switch to fewer groups.
            val budget = allocW[grid] + avail - totalSpan()
            allocW[grid] = pieces[grid].gridWidths.firstOrNull { it <= budget } ?: 0
            visible[grid] = allocW[grid] > 0
        }
        // A dropped neighbour may free an entire slot. Give that space back before
        // computing positions so a surviving native strip is not clipped to its minimum.
        var spare = -1
        for (i in 0 until n) {
            val p = pieces[i]
            if (!visible[i] || !p.flexible || i == grid || allocW[i] >= p.width) continue
            if (spare < 0) spare = avail - totalSpan()
            if (spare <= 0) break
            val grow = minOf(spare, p.width - allocW[i])
            allocW[i] += grow
            spare -= grow
        }
        val first = visible.indexOfFirst { it }
        val leftX = IntArray(n)
        var cursor = if (packFromRight) zoneEnd else zoneStart
        val indices = if (packFromRight != reverseVisual) n - 1 downTo 0 else 0 until n
        for (i in indices) {
            if (!visible[i]) continue
            val trimmed = pieces[i].gapStart + pieces[i].gapEnd - gaps[i]
            val gapStart = if (i == first && i > 0) 0 else (pieces[i].gapStart - trimmed).coerceAtLeast(0)
            val gapEnd = if (i == first && i > 0) 0 else gaps[i] - gapStart
            if (packFromRight) {
                cursor -= gapEnd + allocW[i]
                leftX[i] = cursor
                cursor -= gapStart
            } else {
                cursor += gapStart
                leftX[i] = cursor
                cursor += allocW[i] + gapEnd
            }
        }

        for (i in 0 until n) {
            val p = pieces[i]
            out.add(LayoutPieceOutput(p.id, leftX[i], visible[i], allocW[i]))
        }
    }

    /**
     * Resolves which list box (`LEFT` or `RIGHT`) and insertion index the dragged pointer targets.
     * Supports dragging within a box, crossing between boxes, and dropping into an empty box.
     */
    fun resolveDropTarget(
        pointerY: Float,
        leftZoneTop: Float,
        leftZoneBottom: Float,
        rightZoneTop: Float,
        rightZoneBottom: Float,
        currentSide: BarSide,
        leftOtherMidpointsY: List<Float>,
        rightOtherMidpointsY: List<Float>
    ): DropTarget {
        val midBoundary = (leftZoneBottom + rightZoneTop) * 0.5f
        val targetSide = when {
            leftZoneBottom <= leftZoneTop || rightZoneBottom <= rightZoneTop -> currentSide
            pointerY <= leftZoneBottom -> BarSide.LEFT
            pointerY >= rightZoneTop -> BarSide.RIGHT
            pointerY < midBoundary -> BarSide.LEFT
            else -> BarSide.RIGHT
        }
        val mids = if (targetSide == BarSide.LEFT) leftOtherMidpointsY else rightOtherMidpointsY
        var insertIndex = 0
        for (mid in mids) {
            if (pointerY > mid) insertIndex++ else break
        }
        return DropTarget(targetSide, insertIndex)
    }

    /**
     * Computes the FLIP `translationX` needed to glide a view smoothly from its last visual X to
     * [newTargetLeftPx] after `offsetLeftAndRight`, immune to parent `onLayout()` passes resetting
     * `view.left` back to its native position. Returns `null` when an active animation is already
     * traveling to the exact same [newTargetLeftPx].
     */
    fun computeFlipStartOffset(
        currentLayoutLeftPx: Int,
        currentTranslationX: Float,
        lastPlacedLeftPx: Int?,
        animatingTargetLeftPx: Int?,
        newTargetLeftPx: Int
    ): Float? {
        if (animatingTargetLeftPx != null && animatingTargetLeftPx == newTargetLeftPx) {
            return null
        }
        val oldVisualX = when {
            animatingTargetLeftPx != null -> animatingTargetLeftPx + currentTranslationX
            lastPlacedLeftPx != null -> lastPlacedLeftPx.toFloat()
            else -> currentLayoutLeftPx + currentTranslationX
        }
        return oldVisualX - newTargetLeftPx
    }

    /**
     * Resolves the settled screen X of the reordered status bar clock (without transient layout
     * resets or parent/view `translationX`), returning `null` if the cached anchor no longer
     * matches the current clock side or bar width (e.g. during rotation).
     */
    fun resolveAnchoredClockScreenX(
        contentsScreenLeftPx: Int,
        contentsAncestorTranslationX: Float,
        contentsWidthPx: Int,
        anchorTargetLeftPx: Int?,
        anchorContentsWidthPx: Int,
        anchorSideMatches: Boolean
    ): Int? {
        if (contentsWidthPx <= 0 || anchorTargetLeftPx == null || !anchorSideMatches) return null
        if (anchorContentsWidthPx != contentsWidthPx) return null
        return contentsScreenLeftPx - contentsAncestorTranslationX.roundToInt() + anchorTargetLeftPx
    }

    /**
     * Computes the `translationX` applied by HyperOS `NotificationHeaderExpandController` to the
     * expanded shade header clock and date while expanding or collapsing vertically. Returns
     * `null` when the header must not be overwritten (non-portrait, switching between shade and
     * control center, or progress outside `[0f, 1f)`).
     */
    fun computeShadeHeaderClockTranslationX(
        notificationTranslationXPx: Int,
        progress: Float,
        isPortrait: Boolean,
        isSwitching: Boolean
    ): Float? {
        if (!isPortrait || isSwitching || progress.isNaN() || progress < 0f || progress >= 1f) return null
        return notificationTranslationXPx.toFloat() * (1f - progress)
    }

    private fun isIdentity(order: IntArray): Boolean {
        for (i in order.indices) if (order[i] != i) return false
        return true
    }

    private fun <T> indexOfIdentity(array: Array<T?>, count: Int, target: T): Int {
        for (i in 0 until count) if (array[i] === target) return i
        return -1
    }
}
