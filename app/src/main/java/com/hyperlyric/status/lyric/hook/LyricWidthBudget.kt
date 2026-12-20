package com.hyperlyric.status.lyric.hook

internal enum class LyricSlot { HIDDEN, PROBE_PARENT, AVAILABLE }

/** Unified ordering disables ancestor clipping and places the lyric in its planned zone.
 * A narrow native left container must not veto an independently drawable target zone. */
internal fun lyricParentLimitPx(ordered: Boolean, parentPx: Int, minimumPx: Int): Int =
    if (ordered && parentPx < minimumPx) Int.MAX_VALUE else parentPx

/** Never use the animated width. A GONE child has no current parent spec until its first measure. */
internal fun resolveLyricSlot(
    hasContent: Boolean,
    minimumPx: Int,
    budgetPx: Int,
    parentLimitPx: Int? = null
): LyricSlot = when {
    !hasContent || budgetPx < minimumPx -> LyricSlot.HIDDEN
    parentLimitPx != null && parentLimitPx < minimumPx -> LyricSlot.PROBE_PARENT
    else -> LyricSlot.AVAILABLE
}

internal enum class LyricWidthSource(val label: String) {
    FIXED("固定容器"), WEIGHTED("权重容器"), CUTOUT("挖孔"), ICONS("系统图标"),
    PARENT("父级边界"), ESTIMATE("屏宽估算"),
}

internal data class LyricWidthBudget(val pixels: Int, val source: LyricWidthSource)

/** Coordinates are measured in pixels from the parent's logical start (mirrored in RTL). */
internal fun resolveLyricWidthBudget(
    layoutWidth: Int,
    weight: Float,
    allocatedWidth: Int?,
    containerStart: Int,
    parentEnd: Int,
    estimatedWidth: Int,
    cutoutStart: Int?,
    iconStart: Int?,
    reservedWidth: Int,
): LyricWidthBudget {
    var end = parentEnd
    var source = LyricWidthSource.PARENT
    fun limit(candidate: Int, reason: LyricWidthSource) {
        if (candidate <= end) {
            end = candidate
            source = reason
        }
    }

    when {
        layoutWidth > 0 -> limit(containerStart + layoutWidth, LyricWidthSource.FIXED)
        layoutWidth == 0 && weight > 0f && allocatedWidth != null ->
            limit(containerStart + allocatedWidth, LyricWidthSource.WEIGHTED)
        cutoutStart == null && iconStart == null ->
            limit(containerStart + estimatedWidth, LyricWidthSource.ESTIMATE)
    }
    if (cutoutStart != null) limit(cutoutStart, LyricWidthSource.CUTOUT)
    if (iconStart != null) limit(iconStart, LyricWidthSource.ICONS)
    return LyricWidthBudget((end - containerStart - reservedWidth).coerceAtLeast(0), source)
}
