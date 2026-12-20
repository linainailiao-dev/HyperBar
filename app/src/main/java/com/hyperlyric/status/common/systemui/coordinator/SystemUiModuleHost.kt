package com.hyperlyric.status.common.systemui.coordinator

import android.content.Context
import android.os.Process
import android.view.ViewGroup
import com.hyperlyric.status.combinedstatus.hook.CombinedStatusHook
import com.hyperlyric.status.common.config.AppConfig
import com.hyperlyric.status.common.hook.HookBridge
import com.hyperlyric.status.common.ipc.IpcDiagnostics
import com.hyperlyric.status.common.ipc.SystemUiStatus
import com.hyperlyric.status.common.systemui.StatusBarClockSecondsHook
import com.hyperlyric.status.customclock.hook.CustomClockHook
import com.hyperlyric.status.lyric.hook.HyperOsStatusBarHook
import com.hyperlyric.status.lyric.island.LeftIslandClickAction
import com.hyperlyric.status.lyric.media.SystemMediaTracker
import com.hyperlyric.status.notifgrid.hook.HyperOsNotifGridHook
import com.hyperlyric.status.statusbarorder.hook.HyperOsStatusBarOrderHook
import com.hyperlyric.status.statusgrid.hook.HyperOsStatusIconGridHook
import com.hyperlyric.status.statusgrid.model.STATUS_ICON_GRID_VISIBLE

/**
 * Owns the SystemUI UI-layer hook modules, their cross-module signals, differential output
 * updates, and independent retry of failed hook installations.
 */
internal class SystemUiModuleHost {
    interface Callbacks {
        fun onStatusChanged()
        fun onStatusBarAttached(statusBar: ViewGroup, barHook: HyperOsStatusBarHook)
        fun onBarDetached()
        fun onLeftIslandClicked()
        fun onLyricDisplayChanged()
    }

    var statusBarHook: HyperOsStatusBarHook? = null
    var combinedHook: CombinedStatusHook? = null
    var statusBarOrderHook: HyperOsStatusBarOrderHook? = null
    var notifGridHook: HyperOsNotifGridHook? = null
    var statusGridHook: HyperOsStatusIconGridHook? = null
    var clockSecondsHook: StatusBarClockSecondsHook? = null
    var customClockHook: CustomClockHook? = null

    private var lastContext: Context? = null
    var bindings: SystemUiBindings? = null
    var appliedConfig: AppConfig? = null
    var screenInteractive: Boolean = true; private set

    fun createAndCapture(classLoader: ClassLoader, callbacks: Callbacks) {
        val sbHook = HyperOsStatusBarHook(
            classLoader = classLoader,
            onStatusChanged = callbacks::onStatusChanged
        )
        val gridHook = HyperOsNotifGridHook(
            classLoader = classLoader,
            onStateChanged = {
                sbHook.refreshCoexistenceLayout()
                callbacks.onStatusChanged()
            }
        )
        val rightGridHook = if (STATUS_ICON_GRID_VISIBLE) {
            HyperOsStatusIconGridHook(
                classLoader = classLoader,
                onStateChanged = callbacks::onStatusChanged
            )
        } else {
            null
        }
        sbHook.onStatusBarAttached = { sb ->
            if (bindings?.notificationGrid == true) gridHook.attachToStatusBar(sb)
            rightGridHook?.attachToStatusBar(sb)
            if (bindings?.combined == true) combinedHook?.attachToStatusBar(sb)
            if (bindings?.statusBarOrder == true) statusBarOrderHook?.attachToStatusBar(sb)
            if (bindings?.clockSeconds == true) clockSecondsHook?.attachToStatusBar(sb)
            if (bindings?.customClock == true) customClockHook?.attachToStatusBar(sb)
            callbacks.onStatusBarAttached(sb, sbHook)
        }
        sbHook.onBarDetached = {
            gridHook.onBarDetached()
            callbacks.onBarDetached()
        }
        sbHook.onTintUpdated = { color ->
            gridHook.onTintChanged(color)
            rightGridHook?.onTintChanged(color)
            combinedHook?.onTint(color)
            customClockHook?.onTintChanged(color)
        }
        sbHook.onIslandChanged = { showing, rect ->
            gridHook.onIslandUpdated(showing, rect)
            rightGridHook?.onIslandUpdated(showing, rect)
            combinedHook?.onIslandUpdated(showing, rect)
            statusBarOrderHook?.onIslandUpdated(showing, rect)
        }
        sbHook.notifGridWidthProvider = { gridHook.getRenderedWidthPx() }
        sbHook.onNotificationAreaAvailable = gridHook::requestRefresh
        sbHook.onBeforeStatusBarDraw = gridHook::beforeStatusBarDraw
        sbHook.onLeftIslandClicked = callbacks::onLeftIslandClicked
        sbHook.onLyricDisplayChanged = callbacks::onLyricDisplayChanged
        sbHook.onClockVisibilityChanged = { clock ->
            clockSecondsHook?.onClockVisibilityChanged(clock)
            customClockHook?.onClockVisibilityChanged(clock)
        }

        statusBarHook = sbHook
        notifGridHook = gridHook
        statusGridHook = rightGridHook
        sbHook.installCaptureHook()
    }

    fun updateScreenInteractive(interactive: Boolean) {
        screenInteractive = interactive
        statusBarHook?.setScreenInteractive(interactive)
        notifGridHook?.setScreenInteractive(interactive)
        statusGridHook?.setScreenInteractive(interactive)
        combinedHook?.setScreenInteractive(interactive)
        clockSecondsHook?.setScreenInteractive(interactive)
        customClockHook?.setScreenInteractive(lastContext, interactive)
    }

    fun onUserPresent() {
        notifGridHook?.requestRefresh()
        statusGridHook?.requestRefresh()
        clockSecondsHook?.onUserPresent()
        customClockHook?.onUserPresent()
    }

    fun syncOutputs(
        ctx: Context,
        loader: ClassLoader,
        appConfig: AppConfig,
        change: SystemUiConfigChange,
        onStatusChanged: () -> Unit
    ) {
        val plan = change.plan
        lastContext = ctx.applicationContext ?: ctx
        if (change.notificationGrid) notifGridHook?.updateConfig(appConfig.notifGrid)
        if (change.statusGrid) {
            if (plan.statusGrid) statusGridHook?.activateAfterUnlock()
            statusGridHook?.updateConfig(appConfig.statusIconGrid)
        }
        val orderNeedsSignals = statusBarOrderHook == null || statusBarOrderHook?.needsInstallRetry == true
        if (change.order || change.combined) {
            prepareBatteryAndOrder(ctx, loader, appConfig, updateOrder = change.order, onStatusChanged = onStatusChanged)
        }
        if (change.bar) statusBarHook?.updateConfig(appConfig.lyric, plan, change.rebind)
        if (change.order) updateOrdering(loader, appConfig, change.rebind || orderNeedsSignals)
        if (change.customClock && !plan.customClock) {
            customClockHook?.update(ctx, loader, appConfig.customClock)
        }
        if (change.clockSeconds) {
            (if (plan.clockSeconds) ensureClockSecondsHook() else clockSecondsHook)?.update(loader, plan.clockSeconds)
        }
        if (change.customClock && plan.customClock) {
            ensureCustomClockHook().update(ctx, loader, appConfig.customClock)
        }
    }

    private fun ensureClockSecondsHook(): StatusBarClockSecondsHook =
        clockSecondsHook ?: StatusBarClockSecondsHook(
            onClockLayoutChanged = { statusBarHook?.refreshCoexistenceLayout() }
        ).also {
            it.setScreenInteractive(screenInteractive)
            clockSecondsHook = it
        }

    private fun ensureCustomClockHook(): CustomClockHook =
        customClockHook ?: CustomClockHook(
            onClockLayoutChanged = { statusBarHook?.refreshCoexistenceLayout() }
        ).also {
            it.setScreenInteractive(lastContext, screenInteractive)
            customClockHook = it
        }

    fun retryPendingOutputs(
        ctx: Context,
        loader: ClassLoader,
        current: AppConfig,
        alreadyUpdated: SystemUiConfigChange?,
        onStatusChanged: () -> Unit
    ) {
        val plan = bindings ?: return
        if (alreadyUpdated?.notificationGrid != true && plan.notificationGrid) {
            notifGridHook?.retryInstallation()
        }
        if (alreadyUpdated?.statusGrid != true && plan.statusGrid && statusGridHook?.needsInstallRetry == true) {
            statusGridHook?.activateAfterUnlock()
        }
        if (alreadyUpdated?.bar != true) {
            statusBarHook?.retryInstallation(plan)
        }
        val retryCombined = alreadyUpdated?.combined != true &&
            (combinedHook?.needsInstallRetry == true || (plan.combined && combinedHook == null))
        val retryOrder = alreadyUpdated?.order != true &&
            (statusBarOrderHook?.needsInstallRetry == true || (plan.statusBarOrder && statusBarOrderHook == null))
        if (retryCombined || retryOrder) {
            prepareBatteryAndOrder(ctx, loader, current, updateOrder = retryOrder, onStatusChanged = onStatusChanged)
            if (retryOrder) updateOrdering(loader, current, sendSignals = true)
        }
        if (alreadyUpdated?.clockSeconds != true && plan.clockSeconds &&
            (clockSecondsHook == null || clockSecondsHook?.needsInstallRetry == true)
        ) {
            ensureClockSecondsHook().update(loader, true)
        }
        if (alreadyUpdated?.customClock != true && plan.customClock &&
            (customClockHook == null || customClockHook?.needsInstallRetry == true)
        ) {
            ensureCustomClockHook().update(ctx, loader, current.customClock)
        }
    }

    private fun prepareBatteryAndOrder(
        ctx: Context,
        loader: ClassLoader,
        appConfig: AppConfig,
        updateOrder: Boolean,
        onStatusChanged: () -> Unit
    ) {
        val plan = bindings ?: return
        if (plan.combined && combinedHook == null) {
            val hook = CombinedStatusHook(onStatusChanged) { statusBarHook?.setExternalClockVisible(it) }
            hook.onSplitPartsUpdated = { statusBarOrderHook?.onSplitPartsUpdated() }
            hook.setScreenInteractive(screenInteractive)
            statusBarHook?.sendCurrentSignals(hook::onTint, hook::onIslandUpdated)
            combinedHook = hook
        }
        val combined = appConfig.combinedStatus
        val orderReady = statusBarOrderHook?.isUnifiedInstalled == true
        val split = orderReady && appConfig.statusBarOrder.needsIos26Split(combined.enabled, combined.style)
        runCatching {
            combinedHook?.let { hook ->
                // Appearance-only updates must never re-enable layout takeover flags after an order failure.
                // Only arm takeover before order.update() when unified hooks are already installed; first-time
                // and retried installs arm them in updateOrdering() after succeeding, avoiding false->true->false churn.
                if (updateOrder) {
                    hook.ios26SplitEnabled = split
                    hook.suppressIslandAvoidance = orderReady && plan.statusBarOrderNeedsIsland
                }
                hook.updateNetworkLabelMapping(appConfig.statusBarOrder.activeNetworkLabelMapping)
                if (hook.config != combined || hook.needsInstallRetry) hook.update(ctx, loader, combined)
            }
        }.onFailure { HookBridge.logError("CombinedStatus activation", it) }
        if (plan.statusBarOrder && statusBarOrderHook == null) {
            statusBarOrderHook = HyperOsStatusBarOrderHook(
                onLeftLayoutChanged = {
                    statusBarHook?.refreshCoexistenceLayout()
                    notifGridHook?.requestRefresh()
                },
                onLyricMaxWidthChanged = { resting, island ->
                    statusBarHook?.setExternalLyricBudget(resting, island)
                },
                onNotifMaxWidthChanged = { notifGridHook?.setExternalMaxWidth(it) },
                splitPartsProvider = { combinedHook?.getIos26SplitParts(it) },
                onNativeNetworkLabelChanged = { combinedHook?.syncNativeNetworkLabels() },
                onBatteryVisibilityChanged = { view, visible -> combinedHook?.onOrderVisibilityChanged(view, visible) }
            )
        }
    }

    private fun updateOrdering(loader: ClassLoader, appConfig: AppConfig, sendSignals: Boolean) {
        val plan = bindings ?: return
        val combined = appConfig.combinedStatus
        val order = statusBarOrderHook
        if (order == null) {
            statusBarHook?.setClockAndLyricOppositeSides(false)
            return
        }
        if (sendSignals && plan.statusBarOrderNeedsIsland) {
            statusBarHook?.sendCurrentSignals({}, order::onIslandUpdated)
        }
        var failed = false
        runCatching {
            order.update(loader, appConfig.statusBarOrder, combined.enabled, combined.style, combined.active.inShade)
        }.onFailure {
            failed = true
            HookBridge.logError("StatusBarOrder activation", it)
        }
        // A missing optional network-label callback must not revoke an installed layout hook.
        val activeUnified = !failed && order.isUnifiedInstalled && plan.statusBarOrderNeedsIsland
        val split = activeUnified && appConfig.statusBarOrder.needsIos26Split(combined.enabled, combined.style)
        statusBarHook?.setClockAndLyricOppositeSides(
            activeUnified && appConfig.statusBarOrder.isClockAndLyricOppositeSides
        )
        combinedHook?.let { hook ->
            if (hook.ios26SplitEnabled != split) hook.ios26SplitEnabled = split
            if (hook.suppressIslandAvoidance != activeUnified) hook.suppressIslandAvoidance = activeUnified
        }
    }

    fun handleLeftIslandClicked(ctx: Context, action: LeftIslandClickAction, mediaTracker: SystemMediaTracker?) {
        when (action) {
            LeftIslandClickAction.OPEN_CONTROL_CENTER -> statusBarHook?.openHyperOsControlCenter(ctx)
            LeftIslandClickAction.OPEN_MUSIC_APP -> mediaTracker?.openActiveMusicApp()
            LeftIslandClickAction.TOGGLE_PLAY_PAUSE -> mediaTracker?.togglePlayPause()
            LeftIslandClickAction.NONE -> Unit
        }
    }

    fun buildStatus(
        notifHooked: Boolean,
        mediaHooked: Boolean,
        activeSource: String,
        currentTrackTitle: String,
        currentMainLine: String,
        currentSubLine: String,
        syncDebugInfo: String
    ): SystemUiStatus {
        val sb = statusBarHook
        return SystemUiStatus(
            connected = true,
            systemUiPid = Process.myPid(),
            statusBarBound = sb?.statusBarBound == true,
            clockHooked = sb?.clockHooked == true,
            clockSecondsAttached = clockSecondsHook?.attached == true,
            customClockAttached = customClockHook?.attached == true,
            supportsClockPosition = true,
            darkHooked = sb?.darkHooked == true,
            islandHooked = sb?.islandHooked == true,
            notifHooked = notifHooked,
            notifGridHooked = notifGridHook?.hooked == true && notifGridHook?.attached == true,
            statusGridHooked = statusGridHook?.hooked == true && statusGridHook?.attached == true,
            mediaHooked = mediaHooked,
            activeSource = activeSource,
            currentTrackTitle = currentTrackTitle,
            currentMainLine = currentMainLine,
            currentSubLine = currentSubLine,
            islandDebugInfo = sb?.islandDebugInfo.orEmpty(),
            widthDebugInfo = sb?.widthDebugInfo.orEmpty(),
            combinedStatusInfo = combinedHook?.summary.orEmpty(),
            notifGridDebugInfo = notifGridHook?.debugInfo.orEmpty(),
            statusGridDebugInfo = statusGridHook?.debugInfo.orEmpty(),
            syncDebugInfo = syncDebugInfo,
            frameworkInfo = HookBridge.frameworkInfo,
            lastError = sb?.lastError.orEmpty().ifBlank { IpcDiagnostics.latest }
        )
    }

    fun reset() {
        statusBarHook = null
        combinedHook = null
        statusBarOrderHook = null
        notifGridHook = null
        statusGridHook = null
        clockSecondsHook?.reset()
        clockSecondsHook = null
        customClockHook?.reset()
        customClockHook = null
        lastContext = null
        bindings = null
        appliedConfig = null
        screenInteractive = true
    }
}
