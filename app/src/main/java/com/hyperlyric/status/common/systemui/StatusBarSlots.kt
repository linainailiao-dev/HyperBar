package com.hyperlyric.status.common.systemui

import android.view.View
import android.view.ViewGroup
import kotlin.math.roundToInt

// Stable tags also identify views left by an earlier binding.
internal const val LYRIC_VIEW_TAG = "hyper_status_bilingual_lyric_view"
internal const val NOTIF_GRID_VIEW_TAG = "hyper_status_notif_2x2_grid_view"
internal const val IOS26_PART_VIEW_TAG = "hyperbar_ios26_split_part"

/** The ordering hook only reads the slots. Renderers keep ownership of their views. */
internal interface LyricSlotInfo {
    val replacesClock: Boolean
    val replacesNotifications: Boolean
    val hasLyricContent: Boolean
    val minimumSlotPx: Int
}

internal interface NotificationGridSlot {
    val slotWidthsPx: List<Int>
    val minimumSlotPx: Int get() = slotWidthsPx.lastOrNull() ?: 0
    val preferredSlotPx: Int get() = slotWidthsPx.firstOrNull() ?: 0
}

/** Keep a readable text slot after fixed cover and capsule decorations. The wave can collapse. */
internal fun minimumLyricSlotPx(density: Float, decorationPx: Int = 0): Int =
    (28f * density).roundToInt().coerceAtLeast(1) + decorationPx.coerceAtLeast(0)

internal data class Ios26SplitParts(
    val signalView: View?,
    val networkView: View?,
    val isWifi: Boolean,
    val batteryView: ViewGroup,
    val batteryWidthPx: Int,
    val gapPx: Int
)
