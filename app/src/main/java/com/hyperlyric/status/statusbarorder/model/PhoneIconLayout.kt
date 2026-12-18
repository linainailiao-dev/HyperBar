package com.hyperlyric.status.statusbarorder.model

/**
 * A completed phone layout, scoped to its bar binding. These lists are the planner's immutable
 * inputs/outputs, not Views. Keep dropped entries too: two children can have the same slot.
 * Coordinates are relative to the resting system_icons end, not animated screen coordinates.
 */
internal data class PhoneIconLayout(
    val config: StatusBarOrderConfig,
    val isRtl: Boolean,
    val contentsWidth: Int,
    val iconsEndPx: Int,
    val clockSlot: MirrorClockSlot?,
    val left: List<LayoutPieceInput>,
    val right: List<LayoutPieceInput>,
    val outputs: List<LayoutPieceOutput>
) {
    fun matches(state: Int, order: StatusBarOrderConfig, rtl: Boolean, width: Int): Boolean =
        state == 0 && order.isActive && order == config && isRtl == rtl &&
            width > 0 && width == contentsWidth && clockSlot?.matches(state, order, rtl) != false

    private fun input(index: Int): LayoutPieceInput =
        if (index < left.size) left[index] else right[index - left.size]

    /** Only called for ControlCenterFakeStatusIcons. The expanded header keeps its own layout. */
    fun project(
        pieces: List<LayoutPieceInput>,
        zoneStart: Int,
        zoneEnd: Int,
        containerWidth: Int,
        nativeNetworkInShade: Boolean
    ): List<LayoutPieceOutput> {
        // A combined phone battery may intentionally become several native icons in the shade.
        // Respect that setting; only system icons and speed should follow the phone in that case.
        var repack = nativeNetworkInShade
        val used = BooleanArray(outputs.size)
        val projected = ArrayList<LayoutPieceOutput>(pieces.size)
        for (piece in pieces) {
            val localNetwork = nativeNetworkInShade && piece.item != StatusBarItem.STATUS_ICONS &&
                piece.item != StatusBarItem.NETWORK_SPEED
            if (localNetwork) {
                projected.add(LayoutPieceOutput(piece.id, 0, true, piece.width))
                continue
            }
            // Match by slot, not mirror child index. Consume even a dropped duplicate so that
            // a second instance (dual SIM, split signal parts) gets its own final position.
            val index = outputs.indices.firstOrNull { i ->
                if (used[i]) false else {
                    val src = input(i)
                    src.item == piece.item && src.iconSlot == piece.iconSlot
                }
            }
            if (index == null || !outputs[index].visible) {
                if (index != null) used[index] = true
                projected.add(LayoutPieceOutput(piece.id, 0, false, 0))
                continue
            }
            used[index] = true
            val source = outputs[index]
            // Never squeeze a wider replacement into a smaller slot or across the clock.
            val width = piece.width
            if (width > source.allocatedWidthPx) repack = true
            val leftPx = if (isRtl) source.targetLeftPx - iconsEndPx else
                containerWidth - iconsEndPx + source.targetLeftPx + source.allocatedWidthPx - width
            projected.add(LayoutPieceOutput(piece.id, leftPx, true, width))
        }
        if (!repack) return projected

        // Filter before packing. Excluded icons must neither consume space nor reappear when
        // applyLayoutOutputs restores earlier masks. Keep the existing clock-aware fallback.
        val kept = ArrayList<LayoutPieceInput>(pieces.size)
        val result = ArrayList<LayoutPieceOutput>(pieces.size)
        for (i in pieces.indices) {
            if (projected[i].visible) {
                val piece = pieces[i]
                val fit = projected[i]
                kept.add(piece.copy(
                    gapStart = if (kept.isEmpty()) 0 else piece.gapStart,
                    gapEnd = if (kept.isEmpty()) 0 else piece.gapEnd,
                    width = fit.allocatedWidthPx
                ))
            } else {
                result.add(projected[i])
            }
        }
        result.addAll(StatusBarOrderPlanner.planSingleEndZoneLayout(
            isRtl, zoneStart, zoneEnd, kept, clockSlot, containerWidth
        ))
        return result
    }
}
