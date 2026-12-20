package com.hyperlyric.status.common.systemui.coordinator

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.UserManager
import android.view.ViewGroup
import com.hyperlyric.status.common.config.AppConfig
import com.hyperlyric.status.common.hook.HookBridge
import com.hyperlyric.status.lyric.engine.LrcParser
import com.hyperlyric.status.lyric.hook.HyperOsStatusBarHook
import com.hyperlyric.status.lyric.hook.NotificationLyricHook
import com.hyperlyric.status.lyric.media.SystemMediaTracker
import com.hyperlyric.status.lyric.media.TrackIdentity
import com.hyperlyric.status.lyric.model.LyricConfig
import com.hyperlyric.status.lyric.model.TimedLyricTrack
import com.hyperlyric.status.lyric.model.TrackMetadata

/**
 * Boot-safe central facade running inside com.android.systemui.
 *
 * Boot safety guarantee:
 * - Stage 1 (in handleLoadPackage): hooks ONLY SystemUIApplicationImpl.onCreate() (1 hook, zero boot-classpath hooks).
 * - Inside Application.onCreate(): installs 1 tiny WeakReference capture hook on MiuiPhoneStatusBarView,
 *   then WAITS until UserManager.isUserUnlocked == true (ACTION_USER_UNLOCKED) + settle delay.
 * - Stage 2 (post-unlock): delegates UI hooks to [SystemUiModuleHost], online matching to
 *   [LyricLookupController], tick scheduling to [LyricTicker], IPC status to [CompanionStatusReporter],
 *   and broadcast dispatch to [SystemUiIntentRouter].
 */
object SystemUiLyricCoordinator {
    internal val reporter = CompanionStatusReporter()
    internal val modules = SystemUiModuleHost()
    internal val lookup = LyricLookupController(object : LyricLookupController.Host {
        override val context: Context? get() = appContext
        override val handler: Handler? get() = mainHandler
        override val config: LyricConfig get() = SystemUiLyricCoordinator.config
        override val activeTrackKey: String get() = SystemUiLyricCoordinator.activeTrackKey
        override val activeTimedTrack: TimedLyricTrack? get() = SystemUiLyricCoordinator.activeTimedTrack
        override val playbackActive: Boolean get() = SystemUiLyricCoordinator.playbackActive
        override val isTestMode: Boolean get() = SystemUiLyricCoordinator.isTestMode
        override fun applyTimedTrack(track: TimedLyricTrack) = SystemUiLyricCoordinator.applyTimedTrack(track)
        override fun promotePreviewTrack(track: TimedLyricTrack) {
            SystemUiLyricCoordinator.activeTimedTrack = track
            reportStatusAsync()
        }
        override fun reportStatus() = reportStatusAsync()
    })
    internal val ticker = LyricTicker(
        handler = { mainHandler },
        isInteractive = { modules.screenInteractive },
        onTick = ::onTick
    )
    private val intentRouter = SystemUiIntentRouter(object : SystemUiIntentRouter.Callbacks {
        override fun onCompanionInteraction() = reporter.openWatchWindow()
        override fun onConfigJson(config: AppConfig, configId: Long) {
            reporter.advanceConfigGeneration()
            applyNewConfig(config)
            if (configId > 0L && modules.appliedConfig == config) {
                reporter.appliedConfigId = configId
                reportStatusAsync()
            }
        }
        override fun onClockPosition(config: AppConfig) {
            val ctx = appContext ?: return
            val previous = modules.appliedConfig ?: return
            if (modules.bindings?.customClock != true || previous.customClock.presetId != config.customClock.presetId) return
            val hook = modules.customClockHook ?: return
            hook.update(ctx, hostClassLoader ?: ctx.classLoader, config.customClock)
            // This absolute frame belongs to an established preview. Do not retry unrelated
            // media, network or layout hooks on every pointer update.
            modules.appliedConfig = previous.copy(customClock = config.customClock)
        }
        override fun onReloadConfig() = loadConfigFromProviderAsync()
        override fun onStartTestDemo(track: TimedLyricTrack) {
            if (config.enabled) startTestDemo(track)
        }
        override fun onStopTestDemo() = stopTestDemo()
        override fun onPing(restartRequest: String?, probeId: Long) =
            reportStatusAsync(restartRequest, immediate = true, probeId = probeId)
        override fun onRematchLyric() = handleRematchRequest()
        override fun onExternalLyric(main: String, sub: String, durationMs: Long) =
            applyExternalLyric(main, sub, durationMs)
        override fun onClearExternalLyric() {
            if (config.enabled && config.enableExternalProtocol) clearExternalLyric()
        }
        override fun onUserPresent() = modules.onUserPresent()
        override fun onScreenOff() = handleScreenOff()
        override fun onScreenOn() = handleScreenOn()
    })

    internal var mainHandler: Handler? = null
    internal var hostClassLoader: ClassLoader? = null
    internal var appContext: Context? = null

    @Volatile private var bootHookInstalled = false
    @Volatile private var stage2Started = false
    private var watchdogRunning = false
    private var checkingSessions = false
    private var sessionPackageName: String? = null
    internal val sessionActive get() = sessionPackageName != null
    internal var playbackActive = false
    internal var recheckTrackMetadata = false

    private var notificationHook: NotificationLyricHook? = null
    internal var mediaTracker: SystemMediaTracker? = null

    internal var config = LyricConfig(enabled = false)

    private fun newEmbeddedLoader() = EmbeddedLyricLoader(postToMain = { mainHandler?.post(it) })
    internal var embeddedLyrics = newEmbeddedLoader()
    internal var activeTimedTrack: TimedLyricTrack? = null
    internal var activeTrackKey: String = ""
    // Keep the canonical metadata delivered by the tracker, not a MediaController or its artwork.
    // A paused player may resume without another metadata callback.
    internal var activeMetadata: TrackMetadata? = null
    internal var currentTimedLineIndex: Int = -1

    internal var external: ExternalLyric? = null
    private val liveLyrics = LiveLyrics()
    internal val liveFallback get() = liveLyrics.latest

    internal var isTestMode: Boolean = false
    internal var testTrack: TimedLyricTrack? = null
    private var testStartElapsedMs: Long = 0L
    private var testLineIndex: Int = -1

    internal var activeSourceLabel: String = "待机"
    internal var displayedMain: String = ""
    internal var displayedSub: String = ""

    internal val pauseHideRunnable = Runnable {
        if (!isTestMode && mediaTracker?.isCurrentlyPlaying() != true && !isExternalActive()) {
            modules.statusBarHook?.setLyricVisible(false)
            activeSourceLabel = "已暂停"
            reportStatusAsync()
        }
    }

    private val expireExternal = Runnable {
        if (!isExternalActive()) clearExternalLyric()
    }

    /** One delayed check per transition. No self-posting, including when no player exists. */
    private val sessionWatchdogRunnable = Runnable {
        watchdogRunning = false
        if (modules.screenInteractive && config.enabled && !isTestMode) {
            checkingSessions = true
            try {
                mediaTracker?.refreshSessions()
            } finally {
                checkingSessions = false
                recheckTrackMetadata = false
            }
            ensurePlayingLookup()
        }
    }

    /**
     * Stage 1 entry: called from ModernXposedEntry.onPackageReady (or legacy XposedEntry.handleLoadPackage).
     * Does ZERO heavy classloading, ZERO view manipulation, ZERO IPC.
     */
    fun initBootSafe(classLoader: ClassLoader) {
        if (bootHookInstalled) return
        bootHookInstalled = true
        hostClassLoader = classLoader

        val appCls = HookBridge.findClassOrNull(
            "com.android.systemui.application.impl.SystemUIApplicationImpl",
            classLoader
        ) ?: HookBridge.findClassOrNull(
            "com.android.systemui.SystemUIApplication",
            classLoader
        )

        if (appCls == null) {
            HookBridge.log("SystemUIApplication class not found; aborting safely")
            return
        }

        val ok = HookBridge.hookAfter(appCls, "onCreate") { thisObj, _ ->
            try {
                val app = thisObj as? Application ?: return@hookAfter
                onSystemUiApplicationCreated(app)
            } catch (t: Throwable) {
                HookBridge.logError("onSystemUiApplicationCreated failed", t)
            }
        }
        if (ok) {
            HookBridge.log("Hooked ${appCls.name}.onCreate (boot-safe entry via ${HookBridge.frameworkInfo})")
        } else {
            HookBridge.log("Failed to hook ${appCls.name}.onCreate")
        }
    }

    private fun onSystemUiApplicationCreated(app: Application) {
        if (appContext != null) return
        val ctx = app.applicationContext ?: app
        appContext = ctx
        mainHandler = Handler(Looper.getMainLooper())

        val cl = hostClassLoader ?: app.classLoader
        modules.createAndCapture(cl, object : SystemUiModuleHost.Callbacks {
            override fun onStatusChanged() = reportStatusAsync()
            override fun onStatusBarAttached(statusBar: ViewGroup, barHook: HyperOsStatusBarHook) =
                restoreLyricsOnBarAttach(barHook)
            override fun onBarDetached() = refreshTickerState()
            override fun onLeftIslandClicked() {
                appContext?.let { modules.handleLeftIslandClicked(it, config.leftIsland.clickAction, mediaTracker) }
            }
            override fun onLyricDisplayChanged() = refreshTickerState()
        })

        val userManager = ctx.getSystemService(UserManager::class.java)
        val unlocked = try {
            userManager?.isUserUnlocked == true
        } catch (_: Throwable) {
            false
        }

        if (unlocked) {
            HookBridge.log("User already unlocked; scheduling Stage 2 activation in 4000ms")
            mainHandler?.postDelayed({ activateStage2(ctx) }, 4000L)
        } else {
            HookBridge.log("Direct Boot detected; waiting for ACTION_USER_UNLOCKED before Stage 2")
            val unlockFilter = IntentFilter(Intent.ACTION_USER_UNLOCKED)
            val unlockReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    try {
                        ctx.unregisterReceiver(this)
                    } catch (_: Throwable) {
                    }
                    HookBridge.log("ACTION_USER_UNLOCKED received; scheduling Stage 2 in 2000ms")
                    mainHandler?.postDelayed({ activateStage2(ctx) }, 2000L)
                }
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ctx.registerReceiver(unlockReceiver, unlockFilter, Context.RECEIVER_EXPORTED)
                } else {
                    @Suppress("DEPRECATION")
                    ctx.registerReceiver(unlockReceiver, unlockFilter)
                }
            } catch (t: Throwable) {
                HookBridge.logError("Failed to register ACTION_USER_UNLOCKED receiver", t)
            }
        }
    }

    private fun restoreLyricsOnBarAttach(sbHook: HyperOsStatusBarHook) {
        if (!config.enabled) return
        // A theme can replace the entire bar mid-line without causing a media event.
        val protocol = external?.takeUnless { isTestMode }
        if (protocol != null) {
            if (!isExternalActive()) {
                clearExternalLyric()
            } else {
                sbHook.updateLyricContent(protocol.main, protocol.sub, protocol.durationMs, false, 0, false)
            }
            return
        }
        val track = if (isTestMode) testTrack else activeTimedTrack
        val index = if (isTestMode) testLineIndex else currentTimedLineIndex
        if (track != null) {
            track.lines.getOrNull(index)?.let { line ->
                sbHook.updateTrackLines(track.lines, index)
                sbHook.updateLyricContent(line.main, line.sub, line.durationMs, false, index, true)
            }
        } else if (displayedMain.isNotBlank()) {
            sbHook.updateLyricContent(displayedMain, displayedSub, 4000L, false, 0, false)
        }
        refreshTickerState()
    }

    private fun activateStage2(ctx: Context) {
        if (stage2Started) return
        stage2Started = true
        HookBridge.log("Stage 2: waiting for AppConfig")

        try {
            val interactive = ctx.getSystemService(PowerManager::class.java)?.isInteractive != false
            modules.updateScreenInteractive(interactive)
            intentRouter.register(ctx)
            loadConfigFromProviderAsync()
        } catch (t: Throwable) {
            HookBridge.logError("activateStage2 failed", t)
        }
    }

    private fun handleScreenOff() {
        modules.updateScreenInteractive(false)
        ticker.stop()
        stopSessionWatchdog()
    }

    private fun handleScreenOn() {
        modules.updateScreenInteractive(true)
        if (external != null && !isExternalActive()) clearExternalLyric()
        mediaTracker?.refreshSessions()
        startSessionWatchdog()
        refreshTickerState()
    }

    private fun handleRematchRequest() {
        lookup.cancelPendingRetry()
        lookup.exhaustedTrackKey = ""
        mediaTracker?.refreshSessions()
        val meta = mediaTracker?.getCurrentTrack()
        if (meta != null && config.enabled && config.enableOnlineLookup) {
            activeMetadata = meta
            activeTrackKey = meta.stableKey
            lookup.request(metadata = meta, explicitRematch = true, retryAttempt = 0)
        }
        reportStatusAsync()
    }

    private fun syncLyricSources(ctx: Context, classLoader: ClassLoader, plan: SystemUiBindings) {
        if (!plan.notificationLyrics) {
            notificationHook?.stop()
            notificationHook = null
        } else if (notificationHook == null) {
            lateinit var notifHook: NotificationLyricHook
            fun postNotificationEvent(action: () -> Unit) {
                val generation = liveLyrics.generation
                mainHandler?.post {
                    if (notificationHook === notifHook && generation == liveLyrics.generation) action()
                }
            }
            notifHook = NotificationLyricHook(
                classLoader = classLoader,
                activeMediaPackageProvider = { mediaTracker?.activePackageName },
                onLyricReceived = { pkg, key, rawText ->
                    postNotificationEvent {
                        onLiveFallbackLyric(pkg, rawText, fromNotification = true, notificationKey = key)
                    }
                },
                onLyricCleared = { pkg, key -> postNotificationEvent { clearNotificationLyric(pkg, key) } }
            )
            notificationHook = notifHook
        }
        notificationHook?.install()
        if (!plan.lyrics) {
            isTestMode = false
            testTrack = null
            testLineIndex = -1
            external = null
            mainHandler?.removeCallbacks(expireExternal)
            mainHandler?.removeCallbacks(pauseHideRunnable)
            mediaTracker?.stop()
            mediaTracker = null
            handleSessionStopped()
            displayedMain = ""
            displayedSub = ""
            return
        }
        if (mediaTracker == null) {
            mediaTracker = SystemMediaTracker(
                context = ctx,
                listener = object : SystemMediaTracker.Listener {
                    override fun onSessionSwitched(newPackageName: String) = handleSessionSwitched(newPackageName)
                    override fun onTrackChanged(metadata: TrackMetadata) = handleTrackChanged(metadata)
                    override fun onPlaybackStateChanged(isPlaying: Boolean, positionMs: Long, speed: Float) =
                        handlePlaybackStateChanged(isPlaying)
                    override fun canReadTrackAnchor(): Boolean =
                        config.enabled && modules.screenInteractive && !isTestMode && !isExternalActive() &&
                            modules.statusBarHook?.canShowFirstLine() == true
                    override fun onPlaybackAnchorAdjusted() {
                        val bar = modules.statusBarHook
                        if (!isTestMode && ticker.running && ticker.queued && ticker.waitingStatic &&
                            (bar?.isLyricActuallyShown() == true ||
                                (currentTimedLineIndex < 0 && bar?.canShowFirstLine() == true))
                        ) refreshTickerState()
                    }
                    override fun onEmbeddedLrcReceived(metadata: TrackMetadata, rawLrc: String) {
                        requestEmbeddedLyrics(metadata, rawLrc)
                    }
                    override fun onCarLyricLineReceived(packageName: String, lyricLine: String) =
                        onLiveFallbackLyric(packageName, lyricLine, fromNotification = false)
                    override fun onArtworkChanged(artwork: Bitmap?, accentColor: Int) {
                        if (!isTestMode) modules.statusBarHook?.updateMediaVisuals(artwork, accentColor)
                    }
                    override fun onSessionStopped() = handleSessionStopped()
                }
            )
        }
        mediaTracker?.setArtworkEnabled(plan.artwork)
        mediaTracker?.start()
    }

    private fun loadConfigFromProviderAsync(attempt: Int = 0) {
        val ctx = appContext ?: return
        reporter.loadConfigAsync(ctx, mainHandler, attempt, ::applyNewConfig)
    }

    internal fun applyNewConfig(appConfig: AppConfig) {
        val ctx = appContext ?: return
        val loader = hostClassLoader ?: ctx.classLoader
        val previous = modules.appliedConfig
        // Replay a failed install without reapplying settings, touching the ticker or rebinding views.
        if (appConfig == previous) {
            retryPendingInstallations(ctx, loader, appConfig, alreadyUpdated = null)
            return
        }
        val change = SystemUiConfigChange(previous, appConfig, modules.bindings)
        val plan = change.plan
        val newConfig = appConfig.lyric
        val wasEnabled = config.enabled
        val wasOnline = config.enabled && config.enableOnlineLookup
        val nowOnline = newConfig.enabled && newConfig.enableOnlineLookup
        val onlineChanged = !wasOnline && nowOnline
        if (wasOnline && !nowOnline) {
            lookup.onOnlineDisabled()
        } else if (onlineChanged) {
            lookup.exhaustedTrackKey = ""
        }
        modules.bindings = plan
        config = newConfig
        if (change.outputs) modules.syncOutputs(ctx, loader, appConfig, change) { reportStatusAsync() }
        if (change.sources) syncLyricSources(ctx, loader, plan)
        retryPendingInstallations(ctx, loader, appConfig, alreadyUpdated = change)
        if (change.lyrics) {
            discardDisabledSources()
            if (!newConfig.enabled) {
                modules.statusBarHook?.setLyricVisible(false)
                ticker.stop()
                stopSessionWatchdog()
            } else {
                if (!wasEnabled) {
                    currentTimedLineIndex = -1
                    if (isTestMode || isExternalActive()) modules.statusBarHook?.setLyricVisible(true)
                }
                if (recheckTrackMetadata) startSessionWatchdog()
                if (onlineChanged) ensurePlayingLookup()
                refreshTickerState()
            }
        }
        modules.appliedConfig = appConfig
        reportStatusAsync()
    }

    private fun retryPendingInstallations(
        ctx: Context,
        loader: ClassLoader,
        current: AppConfig,
        alreadyUpdated: SystemUiConfigChange?
    ) {
        val plan = modules.bindings ?: return
        if (alreadyUpdated?.sources != true && plan.lyrics && (mediaTracker?.attached != true ||
                (plan.notificationLyrics && notificationHook?.hooked != true))
        ) {
            syncLyricSources(ctx, loader, plan)
        }
        modules.retryPendingOutputs(ctx, loader, current, alreadyUpdated) { reportStatusAsync() }
    }

    private fun startTestDemo(track: TimedLyricTrack) {
        if (track.lines.isEmpty()) return
        isTestMode = true
        stopSessionWatchdog()
        testTrack = track
        testStartElapsedMs = SystemClock.elapsedRealtime()
        testLineIndex = -1
        mainHandler?.removeCallbacks(pauseHideRunnable)
        val sb = modules.statusBarHook
        sb?.updateTrackLines(track.lines, 0)
        sb?.updateMediaVisuals(null, DEFAULT_ACCENT_COLOR)
        sb?.setPlaybackActive(true)
        sb?.setLyricVisible(true)
        activeSourceLabel = "实时测试演示"
        refreshTickerState()
        reportStatusAsync()
    }

    private fun stopTestDemo() {
        if (!isTestMode) return
        isTestMode = false
        testTrack = null
        testLineIndex = -1
        val tracker = mediaTracker
        val playing = tracker?.isCurrentlyPlaying() == true
        modules.statusBarHook?.setPlaybackActive(playing)
        modules.statusBarHook?.updateMediaVisuals(tracker?.getCurrentArtwork(), tracker?.getCurrentAccentColor() ?: DEFAULT_ACCENT_COLOR)
        restorePlaybackDisplay()
        if (sessionActive) {
            ensurePlayingLookup()
            startSessionWatchdog()
        }
        reportStatusAsync()
    }

    private fun isExternalActive(): Boolean =
        external?.isActive(config, SystemClock.elapsedRealtime()) == true

    internal fun applyExternalLyric(main: String, sub: String, durationMs: Long) {
        if (isTestMode || !config.enabled || !config.enableExternalProtocol || main.isBlank()) return
        val line = ExternalLyric(main.trim(), sub.trim(), SystemClock.elapsedRealtime(), durationMs)
        external = line
        currentTimedLineIndex = -1
        mainHandler?.removeCallbacks(pauseHideRunnable)
        mainHandler?.removeCallbacks(expireExternal)
        mainHandler?.postDelayed(expireExternal, ExternalLyric.TIMEOUT_MS)
        ticker.stop()
        showUntimed(line.main, line.sub, EXTERNAL_LABEL, durationMs, animate = true)
        reportStatusAsync()
    }

    private fun clearExternalLyric() {
        if (external == null) return
        mainHandler?.removeCallbacks(expireExternal)
        external = null
        if (isTestMode) return
        restorePlaybackDisplay()
        reportStatusAsync()
    }

    /** Prune all ineligible owners before restoring anything, even on a simultaneous multi-switch. */
    private fun discardDisabledSources() {
        val removed = liveLyrics.discardDisabled(config)
        if (external != null && !isExternalActive()) {
            clearExternalLyric()
        } else if (removed && !isTestMode && !isExternalActive() && activeTimedTrack == null) {
            restorePlaybackDisplay()
        }
    }

    private fun restorePlaybackDisplay() {
        currentTimedLineIndex = -1
        val protocol = external
        val playing = mediaTracker?.isCurrentlyPlaying() == true
        val track = activeTimedTrack
        val fallback = eligibleLiveLine()
        ticker.stop()
        when {
            protocol != null && isExternalActive() -> showUntimed(protocol.main, protocol.sub, EXTERNAL_LABEL, protocol.durationMs)
            playing && track != null -> {
                activeSourceLabel = track.source
                // Restore both the timeline and the actual current line in one pass. During
                // screen-off leave the display empty until the next eligible sample.
                if (modules.screenInteractive) refreshTickerState(immediate = true) else clearDisplayedLyric()
            }
            fallback != null -> showUntimed(fallback.main, fallback.sub, fallback.source.label)
            else -> {
                clearDisplayedLyric()
                activeSourceLabel = if (sessionActive) "暂无歌词" else "待机"
            }
        }
    }

    private fun clearDisplayedLyric() {
        displayedMain = ""
        displayedSub = ""
        modules.statusBarHook?.clearLyric()
    }

    internal fun handleSessionSwitched(newPackageName: String) {
        sessionPackageName = newPackageName
        playbackActive = false
        embeddedLyrics.invalidate()
        startSessionWatchdog()
        lookup.cancelPendingRetry()
        lookup.invalidate()
        mainHandler?.removeCallbacks(pauseHideRunnable)
        activeTimedTrack = null
        activeMetadata = null
        activeTrackKey = ""
        lookup.exhaustedTrackKey = ""
        currentTimedLineIndex = -1
        liveLyrics.clear()
        if (isTestMode) return
        modules.statusBarHook?.setPlaybackActive(false)
        ticker.stop()
        if (!isExternalActive()) {
            clearDisplayedLyric()
            activeSourceLabel = "切换播放器"
        }
        reportStatusAsync()
    }

    internal fun handleTrackChanged(incoming: TrackMetadata) {
        val previous = activeMetadata
        val metadata = TrackIdentity.resolve(previous, incoming)
        if (metadata == previous) return
        val continuing = TrackIdentity.continues(previous, metadata)
        lookup.cancelPendingRetry()
        lookup.invalidate()
        if (!continuing) mainHandler?.removeCallbacks(pauseHideRunnable)
        activeMetadata = metadata
        activeTrackKey = metadata.stableKey
        recheckTrackMetadata = true
        startSessionWatchdog()
        lookup.exhaustedTrackKey = ""
        if (continuing) {
            // A lookup key can change without changing the media item. Retain the current lines
            // while querying for a more precise match; never override a user-selected version.
            val track = activeTimedTrack
            if (track != null && (track.source == EMBEDDED_LYRIC_SOURCE || track.userRematched)) {
                activeTimedTrack = track.copy(trackKey = activeTrackKey, title = metadata.title, artist = metadata.artist)
            }
        } else {
            embeddedLyrics.invalidate()
            activeTimedTrack = null
            currentTimedLineIndex = -1
            liveLyrics.clear()
            if (!isTestMode && !isExternalActive()) {
                ticker.stop()
                clearDisplayedLyric()
                activeSourceLabel = "暂无歌词"
            }
        }
        ensurePlayingLookup()
        reportStatusAsync()
    }

    private fun startSessionWatchdog() {
        val handler = mainHandler ?: return
        if (checkingSessions || !modules.screenInteractive || !config.enabled || isTestMode) return
        if (watchdogRunning) handler.removeCallbacks(sessionWatchdogRunnable)
        watchdogRunning = handler.postDelayed(sessionWatchdogRunnable, WATCHDOG_DELAY_MS)
    }

    private fun stopSessionWatchdog() {
        watchdogRunning = false
        mainHandler?.removeCallbacks(sessionWatchdogRunnable)
    }

    internal fun ensurePlayingLookup() = lookup.ensurePlayingLookup(activeMetadata, EMBEDDED_LYRIC_SOURCE)

    private fun acceptsEmbedded(trackKey: String): Boolean {
        if (!config.enabled || activeTrackKey != trackKey) return false
        val current = activeTimedTrack?.takeIf { it.trackKey == trackKey } ?: return true
        return !current.userRematched && (!config.enableOnlineLookup || current.source == EMBEDDED_LYRIC_SOURCE)
    }

    private fun requestEmbeddedLyrics(song: TrackMetadata, raw: String) {
        // The media tracker already de-duplicates unchanged text for this recording.
        if (song != activeMetadata || !acceptsEmbedded(song.stableKey)) return
        embeddedLyrics.request(song, raw) { parsed ->
            val current = activeMetadata ?: return@request
            if (!TrackIdentity.continues(song, current)) return@request
            // Artist, album or duration may have arrived while the original was parsing.
            val track = if (current == song) parsed else parsed.copy(
                trackKey = current.stableKey, title = current.title, artist = current.artist
            )
            applyEmbeddedTimedTrack(activeTrackKey, track)
        }
    }

    internal fun applyEmbeddedTimedTrack(trackKey: String, track: TimedLyricTrack) {
        if (track.trackKey != trackKey || !acceptsEmbedded(trackKey)) return
        applyTimedTrack(track)
    }

    internal fun applyTimedTrack(track: TimedLyricTrack) {
        activeTimedTrack = track
        if (!acceptsEmbedded(track.trackKey)) embeddedLyrics.invalidate()
        currentTimedLineIndex = -1
        if (isTestMode || isExternalActive()) return
        activeSourceLabel = track.source
        if (mediaTracker?.isCurrentlyPlaying() == true) {
            mainHandler?.removeCallbacks(pauseHideRunnable)
            refreshTickerState()
        }
        reportStatusAsync()
    }

    internal fun handlePlaybackStateChanged(isPlaying: Boolean) {
        val transition = playbackActive != isPlaying
        playbackActive = isPlaying
        if (isTestMode) return
        if (!transition) {
            if (isPlaying) refreshTickerState()
            return
        }
        val sb = modules.statusBarHook
        sb?.setPlaybackActive(isPlaying)
        startSessionWatchdog()
        if (isPlaying) {
            mainHandler?.removeCallbacks(pauseHideRunnable)
            val track = activeTimedTrack
            when {
                isExternalActive() -> sb?.setLyricVisible(true)
                track != null && currentTimedLineIndex >= 0 -> {
                    activeSourceLabel = track.source
                    sb?.setLyricVisible(true)
                }
                track == null -> eligibleLiveLine()?.let { showUntimed(it.main, it.sub, it.source.label) }
            }
            reportStatusAsync()
            ensurePlayingLookup()
            refreshTickerState()
        } else {
            ticker.stop()
            mainHandler?.removeCallbacks(pauseHideRunnable)
            mainHandler?.postDelayed(pauseHideRunnable, config.hideWhenPausedDelayMs.toLong())
        }
    }

    private fun handleSessionStopped() {
        if (!sessionActive && !playbackActive && activeTimedTrack == null && activeTrackKey.isEmpty() &&
            lookup.inFlightTrackKey.isEmpty() && !lookup.hasPendingRetry && liveFallback == null
        ) return
        sessionPackageName = null
        embeddedLyrics.invalidate()
        playbackActive = false
        recheckTrackMetadata = false
        stopSessionWatchdog()
        mainHandler?.removeCallbacks(pauseHideRunnable)
        lookup.cancelPendingRetry()
        activeTimedTrack = null
        activeMetadata = null
        activeTrackKey = ""
        lookup.invalidate()
        lookup.exhaustedTrackKey = ""
        currentTimedLineIndex = -1
        liveLyrics.clear()
        if (isTestMode) return
        ticker.stop()
        val sb = modules.statusBarHook
        sb?.setPlaybackActive(false)
        sb?.updateMediaVisuals(null, DEFAULT_ACCENT_COLOR)
        if (!isExternalActive()) {
            clearDisplayedLyric()
            activeSourceLabel = "待机"
        }
        reportStatusAsync()
    }

    private fun eligibleLiveLine(): LiveLyric? = liveFallback?.takeIf {
        it.source.enabledIn(config) && (playbackActive || (!sessionActive && it.source == LiveSource.NOTIFICATION))
    }

    internal fun onLiveFallbackLyric(
        pkg: String, rawText: String, fromNotification: Boolean, notificationKey: String? = null
    ) {
        val source = if (fromNotification) LiveSource.NOTIFICATION else LiveSource.CAR
        if (!source.enabledIn(config) || (sessionActive && pkg != sessionPackageName)) return
        if (!sessionActive && !fromNotification) return
        val (main, sub) = LrcParser.splitBilingualInline(rawText)
        if (main.isBlank()) return
        liveLyrics.accept(LiveLyric(source, pkg, main, sub, notificationKey))
        // Store while covered or paused, but never preempt timed lyrics or cancel a pending hide.
        if (!isTestMode && !isExternalActive() && activeTimedTrack?.lines.isNullOrEmpty() && eligibleLiveLine() != null) {
            showUntimed(main, sub, source.label, animate = true)
            reportStatusAsync()
        }
    }

    private fun showUntimed(main: String, sub: String, source: String, duration: Long = 4000L, animate: Boolean = false) {
        activeSourceLabel = source
        showLine(main, sub, duration, animate, lineIndex = 0, isTimed = false)
        modules.statusBarHook?.updateLineProgress(1f, isTimed = false)
        modules.statusBarHook?.setLyricVisible(true)
    }

    internal fun clearNotificationLyric(packageName: String, key: String) {
        if (!liveLyrics.removeNotification(packageName, key)) return
        if (!isTestMode && activeTimedTrack == null && !isExternalActive()) {
            restorePlaybackDisplay()
            reportStatusAsync()
        }
    }

    private fun refreshTickerState(immediate: Boolean = false) {
        val shouldTick = config.enabled && modules.screenInteractive && (
            isTestMode || (mediaTracker?.isCurrentlyPlaying() == true && activeTimedTrack != null && !isExternalActive())
            )
        ticker.refresh(shouldTick, immediate)
    }

    private fun onTick(): Long {
        val track: TimedLyricTrack
        val position: Long
        val speed: Float
        val timelineMs: Long
        val index: Int
        val bar = modules.statusBarHook
        val shown = bar?.isLyricActuallyShown() == true
        var loopEnd = 0L
        var sleepCapMs = LyricTicker.STATIC_TICK_MS
        if (isTestMode) {
            track = testTrack ?: return LyricTicker.STATIC_TICK_MS
            loopEnd = track.lines.lastOrNull()?.endTimeMs?.coerceAtLeast(1000L) ?: return LyricTicker.STATIC_TICK_MS
            position = (SystemClock.elapsedRealtime() - testStartElapsedMs) % loopEnd
            speed = 1f
            timelineMs = position
            index = track.findLineIndexAt(position).coerceAtLeast(0)
        } else {
            if (isExternalActive()) return LyricTicker.STATIC_TICK_MS
            track = activeTimedTrack ?: return LyricTicker.STATIC_TICK_MS
            val tracker = mediaTracker ?: return LyricTicker.STATIC_TICK_MS
            if (!tracker.isCurrentlyPlaying()) return LyricTicker.STATIC_TICK_MS
            val allowLivePoll = shown || (currentTimedLineIndex < 0 && bar?.canShowFirstLine() == true)
            val raw = tracker.computeCurrentPositionMs(allowLivePoll)
            if (!tracker.isCurrentlyPlaying()) return LyricTicker.STATIC_TICK_MS
            if (allowLivePoll) sleepCapMs = minOf(sleepCapMs, tracker.untilLivePollMs(true).coerceAtLeast(1L))
            timelineMs = raw + config.lyricOffsetMs
            position = timelineMs.coerceAtLeast(0L)
            speed = tracker.positionSpeed(raw)
            index = track.findLineIndexAt(timelineMs)
        }

        val next = track.lines.getOrNull(index + 1)?.timeMs ?: loopEnd
        val untilNext = nextTickDelayMs(next - timelineMs, speed, sleepCapMs)
        if (index < 0) {
            if (currentTimedLineIndex != -1 || displayedMain.isNotEmpty() || displayedSub.isNotEmpty()) {
                currentTimedLineIndex = -1
                clearDisplayedLyric()
            }
            return untilNext
        }

        val line = track.lines[index]
        val previous = if (isTestMode) testLineIndex else currentTimedLineIndex
        if (index != previous) {
            if (isTestMode) testLineIndex = index else {
                currentTimedLineIndex = index
                activeSourceLabel = track.source
            }
            if (previous < 0) bar?.updateTrackLines(track.lines, index)
            showLine(line.main, line.sub, line.durationMs, animate = previous >= 0, lineIndex = index, isTimed = true)
            if (!isTestMode) {
                bar?.setLyricVisible(true)
                reportStatusAsync()
            }
        }
        if (bar == null || (!shown && (index == previous || !bar.isLyricActuallyShown()))) return untilNext
        return track.withLineProgress(index, position) { ratio, chars ->
            bar.updateLineProgress(ratio, isTimed = true, charProgress = chars)
            if (speed > 0f && ratio < 1f && bar.needsContinuousProgress()) {
                minOf(LyricTicker.PROGRESS_TICK_MS, untilNext)
            } else untilNext
        }
    }

    internal fun nextTickDelayMs(remainingMs: Long, speed: Float, sleepCapMs: Long): Long =
        LyricTicker.nextTickDelayMs(remainingMs, speed, sleepCapMs)

    private fun showLine(
        main: String,
        sub: String,
        durationMs: Long,
        animate: Boolean,
        lineIndex: Int,
        isTimed: Boolean
    ) {
        displayedMain = main
        displayedSub = sub
        modules.statusBarHook?.updateLyricContent(main, sub, durationMs, animate, lineIndex, isTimed)
    }

    private fun buildSyncDebugInfo(): String {
        val isExternal = !isTestMode && isExternalActive()
        val track = when {
            isTestMode -> testTrack
            isExternal -> null
            else -> activeTimedTrack
        }
        val posMs = if (isTestMode) {
            (SystemClock.elapsedRealtime() - testStartElapsedMs) %
                (track?.lines?.lastOrNull()?.endTimeMs ?: 0L).coerceAtLeast(1000L)
        } else {
            mediaTracker?.computeCurrentPositionMs(allowLivePoll = false) ?: 0L
        }
        return SyncDebugFormatter.format(
            packageName = mediaTracker?.activePackageName.orEmpty(),
            isTestMode = isTestMode,
            isExternal = isExternal,
            track = track,
            lineIndex = if (isTestMode) testLineIndex else currentTimedLineIndex,
            activeSourceLabel = activeSourceLabel,
            lookupTag = lookup.statusTag(activeTrackKey, track),
            positionMs = posMs,
            lyricOffsetMs = config.lyricOffsetMs.toLong()
        )
    }

    private fun reportStatusAsync(restartRequest: String? = null, immediate: Boolean = false, probeId: Long = 0L) {
        reporter.scheduleReport(mainHandler, appContext, restartRequest, immediate) {
            modules.buildStatus(
                notifHooked = notificationHook?.hooked == true,
                mediaHooked = mediaTracker?.attached == true,
                activeSource = activeSourceLabel,
                currentTrackTitle = when {
                    isTestMode -> testTrack?.title.orEmpty()
                    isExternalActive() -> ""
                    else -> activeMetadata?.title.orEmpty()
                },
                currentMainLine = displayedMain,
                currentSubLine = displayedSub,
                syncDebugInfo = buildSyncDebugInfo()
            ).copy(probeId = probeId, appliedConfigId = reporter.appliedConfigId)
        }
    }

    internal fun resetForTest() {
        mainHandler?.removeCallbacks(pauseHideRunnable)
        mainHandler?.removeCallbacks(expireExternal)
        mainHandler?.removeCallbacks(sessionWatchdogRunnable)
        ticker.reset()
        lookup.reset()
        embeddedLyrics.invalidate()
        embeddedLyrics = newEmbeddedLoader()
        reporter.reset(mainHandler)
        modules.reset()
        mainHandler = null
        hostClassLoader = null
        appContext = null
        bootHookInstalled = false
        stage2Started = false
        watchdogRunning = false
        checkingSessions = false
        sessionPackageName = null
        playbackActive = false
        recheckTrackMetadata = false
        notificationHook?.stop()
        notificationHook = null
        mediaTracker?.stop()
        mediaTracker = null
        config = LyricConfig(enabled = false)
        activeTimedTrack = null
        activeTrackKey = ""
        activeMetadata = null
        currentTimedLineIndex = -1
        external = null
        liveLyrics.clear()
        isTestMode = false
        testTrack = null
        testStartElapsedMs = 0L
        testLineIndex = -1
        activeSourceLabel = "待机"
        displayedMain = ""
        displayedSub = ""
    }

    private const val WATCHDOG_DELAY_MS = 1_800L
    private const val DEFAULT_ACCENT_COLOR = 0xFFFFB240.toInt()
}
