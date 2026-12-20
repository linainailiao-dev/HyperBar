package com.hyperlyric.status.customclock.model

import java.util.UUID

/** A group remains one selection even if some of its sources are hidden or disconnected. */
internal fun List<ClockNode>.componentSelection(picked: Set<String>): List<ClockNode> {
    if (picked.isEmpty()) return emptyList()
    val groups = filter { it.type.isPositionSource && it.id in picked && it.groupId.isNotBlank() }
        .mapTo(hashSetOf()) { it.groupId }
    return filter { it.type.isPositionSource && (it.id in picked || it.groupId in groups) }
}

/** Allowed translation, in unscaled dp. Clamp the delta once so the group stays rigid. */
internal class ClockMoveLimits(members: List<ClockNode>) {
    val x = (-120f - members.minOf { it.oxDp })..(120f - members.maxOf { it.oxDp })
    val y = (-20f - members.minOf { it.oyDp })..(20f - members.maxOf { it.oyDp })
}

/** The requested coordinates are absolute offsets of the grabbed source, never card positions. */
internal fun CustomClockGraph.moveComponent(id: String, x: Float, y: Float): CustomClockGraph {
    if (!x.isFinite() || !y.isFinite()) return this
    val anchor = nodeById(id)?.takeIf { it.type.isPositionSource } ?: return this
    val members = nodes.componentSelection(setOf(id))
    if (members.any { it.locked }) return this
    val range = ClockMoveLimits(members)
    // Quantize the anchor once so rounding to 0.01 dp cannot change relative distances.
    val moved = anchor.positioned(
        anchor.oxDp + (x - anchor.oxDp).coerceIn(range.x),
        anchor.oyDp + (y - anchor.oyDp).coerceIn(range.y)
    )
    val dx = moved.oxDp - anchor.oxDp
    val dy = moved.oyDp - anchor.oyDp
    if (dx == 0f && dy == 0f) return this
    val ids = members.mapTo(hashSetOf()) { it.id }
    return copy(nodes = nodes.map { node ->
        when (node.id) {
            id -> moved
            in ids -> node.positioned(node.oxDp + dx, node.oyDp + dy)
            else -> node
        }
    })
}

/** One source can reach the output several times through different modifiers. */
internal fun List<ClockBox>.boundsOfLayers(): ClockBox = ClockBox(
    first().id, minOf { it.left }, minOf { it.top }, maxOf { it.right }, maxOf { it.bottom }
)

/** Commands operate on one graph snapshot, so each action produces at most one history entry. */
internal class ClockArrangement(private val graph: CustomClockGraph, picked: Set<String>) {
    private val members = graph.nodes.componentSelection(picked)
    val ids: Set<String> = members.mapTo(linkedSetOf()) { it.id }
    val locked = members.any { it.locked }
    val grouped = members.any { it.groupId.isNotBlank() }
    val canGroup = ids.size >= 2 && (!grouped || members.any { it.groupId != members.first().groupId })

    private inline fun update(transform: (ClockNode) -> ClockNode): CustomClockGraph =
        graph.copy(nodes = graph.nodes.map { if (it.id in ids) transform(it) else it })

    fun group(): CustomClockGraph {
        if (!canGroup) return graph
        val group = UUID.randomUUID().toString()
        return update { it.copy(groupId = group) }
    }

    fun ungroup() = if (grouped) update { it.copy(groupId = "") } else graph

    fun setLocked(value: Boolean) = update { it.copy(locked = value) }

    /** Equalize gaps between measured edges. A selected group can also be spaced internally. */
    fun distribute(boxes: List<ClockBox>, horizontal: Boolean): CustomClockGraph {
        if (locked) return graph
        fun ClockBox.start() = if (horizontal) left else top
        fun ClockBox.end() = if (horizontal) right else bottom
        fun ClockNode.offset() = if (horizontal) oxDp else oyDp
        val ordered = boxes.filter { it.id in ids }.groupBy { it.id }.values
            .map { it.boundsOfLayers() }.sortedBy { it.start() + it.end() }
        if (ordered.size < 3) return graph

        val start = ordered.first().start()
        val end = ordered.last().end()
        val occupied = ordered.fold(0f) { sum, box -> sum + (box.end() - box.start()) }
        var gap = (end - start - occupied) / ordered.lastIndex
        var cursor = start
        // Keep both outer edges unless the layers overlap. Spread stacked layers around
        // their midpoint with a 1dp gap where possible, using spare room on either side.
        if (gap < 0f) {
            val limit = if (horizontal) 120f else 20f
            val before = limit + graph.nodeById(ordered.first().id)!!.offset()
            val after = limit - graph.nodeById(ordered.last().id)!!.offset()
            val extra = minOf((1f - gap) * ordered.lastIndex, before + after)
            cursor -= minOf(before, maxOf(extra / 2f, extra - after))
            gap += extra / ordered.lastIndex
        }
        val moved = mutableMapOf<String, ClockNode>()
        for (box in ordered) {
            val node = graph.nodeById(box.id) ?: return graph
            val delta = cursor - box.start()
            val x = if (horizontal) node.oxDp + delta else node.oxDp
            val y = if (horizontal) node.oyDp else node.oyDp + delta
            // Reject an impossible arrangement instead of committing unequal, clipped gaps.
            if (x !in -120.005f..120.005f || y !in -20.005f..20.005f) return graph
            val next = node.positioned(x, y)
            if (next != node) moved[node.id] = next
            cursor += box.end() - box.start() + gap
        }
        return if (moved.isEmpty()) graph else update { moved[it.id] ?: it }
    }
}
