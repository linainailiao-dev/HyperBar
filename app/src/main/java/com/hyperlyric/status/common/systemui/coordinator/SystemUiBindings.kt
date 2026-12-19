package com.hyperlyric.status.common.systemui.coordinator

import com.hyperlyric.status.common.config.AppConfig
import com.hyperlyric.status.lyric.media.needsArtwork
import com.hyperlyric.status.statusgrid.model.STATUS_ICON_GRID_VISIBLE

/** The bar is also a source of tint/island events for non-lyric clients. */
internal data class SystemUiBindings(
    val lyrics: Boolean,
    val notificationLyrics: Boolean,
    val artwork: Boolean,
    val notificationGrid: Boolean,
    val combined: Boolean,
    val statusGrid: Boolean,
    val needsClockVisibility: Boolean,
    val statusBarOrder: Boolean = false,
    val statusBarOrderNeedsIsland: Boolean = false,
    val clockSeconds: Boolean = false,
    val customClock: Boolean = false
) {
    val needsBar get() = lyrics || notificationGrid || combined || statusGrid || statusBarOrderNeedsIsland
    val hasAnyActive get() = needsBar || statusBarOrder || clockSeconds || customClock

    companion object {
        fun from(config: AppConfig) = SystemUiBindings(
            config.lyric.enabled,
            config.lyric.enabled && config.lyric.enableNotificationLyric,
            config.lyric.needsArtwork,
            config.notifGrid.enabled,
            config.combinedStatus.enabled,
            STATUS_ICON_GRID_VISIBLE && config.statusIconGrid.enabled,
            // Keep the interception installed across temporary island/shade visibility changes.
            config.lyric.enabled || (config.combinedStatus.enabled && config.combinedStatus.showTime),
            config.statusBarOrder.enabled,
            config.statusBarOrder.isActive &&
                config.statusBarOrder.needsUnifiedLayout(config.combinedStatus.enabled, config.combinedStatus.style),
            config.showClockSeconds && !config.customClock.enabled,
            config.customClock.enabled
        )
    }
}
