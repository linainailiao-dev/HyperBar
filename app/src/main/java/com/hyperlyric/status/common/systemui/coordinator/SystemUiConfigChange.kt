package com.hyperlyric.status.common.systemui.coordinator

import com.hyperlyric.status.common.config.AppConfig
import com.hyperlyric.status.statusgrid.model.STATUS_ICON_GRID_VISIBLE

/** Diff the last applied snapshot, not the last received broadcast (a load may have been superseded). */
internal class SystemUiConfigChange(
    previous: AppConfig?, next: AppConfig, old: SystemUiBindings? = previous?.let(SystemUiBindings::from)
) {
    val plan = SystemUiBindings.from(next)
    val lyrics = previous?.lyric != next.lyric
    val sources = old == null || old.lyrics != plan.lyrics || old.artwork != plan.artwork ||
        old.notificationLyrics != plan.notificationLyrics
    val notificationGrid = previous?.notifGrid != next.notifGrid
    val statusGrid = STATUS_ICON_GRID_VISIBLE && previous?.statusIconGrid != next.statusIconGrid
    val combined = previous?.combinedStatus != next.combinedStatus
    // Ordering consumes only these three battery inputs. Color, scale etc. belong to the battery host.
    val order = previous == null || previous.statusBarOrder != next.statusBarOrder ||
        previous.combinedStatus.enabled != next.combinedStatus.enabled ||
        previous.combinedStatus.style != next.combinedStatus.style ||
        previous.combinedStatus.active.inShade != next.combinedStatus.active.inShade
    val rebind = old == null || old.lyrics != plan.lyrics || old.notificationGrid != plan.notificationGrid ||
        old.combined != plan.combined || old.statusGrid != plan.statusGrid ||
        old.statusBarOrderNeedsIsland != plan.statusBarOrderNeedsIsland
    val clockSeconds = old?.clockSeconds != plan.clockSeconds
    val customClock = previous?.customClock != next.customClock
    val bar = lyrics || rebind || old?.needsClockVisibility != plan.needsClockVisibility
    val outputs = bar || order || combined || notificationGrid || statusGrid || clockSeconds || customClock
}
