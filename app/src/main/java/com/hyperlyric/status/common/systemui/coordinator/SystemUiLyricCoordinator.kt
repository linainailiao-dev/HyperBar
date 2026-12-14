package com.hyperlyric.status.common.systemui.coordinator

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.os.UserManager
import com.hyperlyric.status.combinedstatus.hook.CombinedStatusHook
import com.hyperlyric.status.common.config.AppConfig
import com.hyperlyric.status.common.hook.HookBridge
import com.hyperlyric.status.common.ipc.AsyncLyricClient
import com.hyperlyric.status.common.ipc.IpcContract
import com.hyperlyric.status.common.ipc.SystemUiStatus
import com.hyperlyric.status.lyric.engine.LrcParser
import com.hyperlyric.status.lyric.engine.LyricRequestEpoch
import com.hyperlyric.status.lyric.hook.HyperOsStatusBarHook
import com.hyperlyric.status.lyric.hook.NotificationLyricHook
import com.hyperlyric.status.lyric.island.LeftIslandClickAction
import com.hyperlyric.status.lyric.media.SystemMediaTracker
import com.hyperlyric.status.lyric.model.LyricConfig
import com.hyperlyric.status.lyric.model.TimedLyricTrack
import com.hyperlyric.status.lyric.model.TrackMetadata
import com.hyperlyric.status.lyric.preview.DemoTracks
import com.hyperlyric.status.notifgrid.hook.HyperOsNotifGridHook
import java.util.concurrent.Executors

/**
 * Boot-safe central state machine running inside com.android.systemui.
 *
 * Boot safety guarantee:
 * - Stage 1 (in handleLoadPackage): hooks ONLY SystemUIApplicationImpl.onCreate() (1 hook, zero boot-classpath hooks).
 * - Inside Application.onCreate(): installs 1 tiny WeakReference capture hook on MiuiPhoneStatusBarView,
 *   then WAITS until UserManager.isUserUnlocked == true (ACTION_USER_UNLOCKED) + settle delay.
 * - Stage 2 (post-unlock): installs minimal hooks, attaches BilingualLyricView, starts MediaSessionTracker & IPC.
 *   During the entire boot animation and initial lockscreen startup, zero UI/IPC/MediaSession work runs.
 */
object SystemUiLyricCoordinator {
    private const val EMBEDDED_LYRIC_SOURCE = "媒体元数据 LRC"

    private const val COMPANION_WATCH_MS = 60_000L
    private const val STATUS_INTERVAL_MS = 450L
    private const val STATIC_TICK_MS = 800L
    private const val PROGRESS_TICK_MS = 33L
    private const val EXTERNAL_TIMEOUT_MS = 15_000L

    private var mainHandler: Handler? = null
    @Volatile private var companionWatchUntilMs = 0L
    private var statusPending = false
    private var lastReportedStatus: SystemUiStatus? = null // statusExecutor only, without timestamp
    private val statusRunnable = Runnable {
        statusPending = false
        sendStatus(null, immediate = false)
    }
    private val statusExecutor by lazy {
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "HyperBar-Status").apply { isDaemon = true }
        }
    }
    private val lyricClient by lazy { AsyncLyricClient() }
    private val lyricRequestEpoch = LyricRequestEpoch()

    @Volatile private var bootHookInstalled = false
    @Volatile private var stage2Started = false
    @Volatile private var inFlightTrackKey: String = ""
    private var exhaustedTrackKey: String = ""
    private var pendingRetryRunnable: Runnable? = null
    private var watchdogRunning = false
    private var checkingSessions = false
    private var sessionActive = false
    private var playbackActive = false
    private var recheckTrackMetadata = false
    private var liveFallbackPackage: String = ""

    private var hostClassLoader: ClassLoader? = null
    private var appContext: Context? = null
    private var statusBarHook: HyperOsStatusBarHook? = null
    private var combinedHook: CombinedStatusHook? = null
    private var notifGridHook: HyperOsNotifGridHook? = null
    private var notificationHook: NotificationLyricHook? = null
    private var mediaTracker: SystemMediaTracker? = null

    private var config: LyricConfig = LyricConfig()

    private var activeTimedTrack: TimedLyricTrack? = null
    private var activeTrackKey: String = ""
    // Keep the canonical metadata delivered by the tracker, not a MediaController or its artwork.
    // A paused player may resume without another metadata callback.
    private var activeMetadata: TrackMetadata? = null
    private var requestAutomaticLookup: (TrackMetadata) -> Unit = { requestBilingualLyricAsync(it) }
    private var currentTimedLineIndex: Int = -1

    private var externalMain: String = ""
    private var externalSub: String = ""
    private var externalLastTimeMs: Long = 0L

    private var liveFallbackMain: String = ""
    private var liveFallbackSub: String = ""
    private var liveFallbackSource: String = ""
    private var liveFallbackTimeMs: Long = 0L

    private var isTestMode: Boolean = false
    private var testTrack: TimedLyricTrack? = null
    private var testStartElapsedMs: Long = 0L
    private var testLineIndex: Int = -1

    private var activeSourceLabel: String = "待机"
    private var displayedMain: String = ""
    private var displayedSub: String = ""
    private var screenInteractive: Boolean = true
    private var tickerRunning: Boolean = false

    private val pauseHideRunnable = Runnable {
        if (!isTestMode && mediaTracker?.isCurrentlyPlaying() != true && !isExternalActive()) {
            statusBarHook?.setLyricVisible(false)
            activeSourceLabel = "已暂停"
            reportStatusAsync()
        }
    }

    private val tickRunnable = object : Runnable {
        override fun run() {
            tickQueued = false
            if (!tickerRunning || !screenInteractive) return
            val delayMs = onTick()
            // A playback callback or a visibility change during onTick may already have rescheduled us.
            if (tickerRunning && screenInteractive && !tickQueued) scheduleTick(delayMs)
        }
    }
    private var tickQueued = false
    private var waitingStaticTick = false

    private val expireExternal = Runnable {
        if (!isExternalActive()) clearExternalLyric()
    }

    /** One delayed check per transition. No self-posting, including when no player exists. */
    private val sessionWatchdogRunnable = Runnable {
        watchdogRunning = false
        if (screenInteractive && config.enabled && !isTestMode) {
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
        appContext = app.applicationContext ?: app
        mainHandler = Handler(Looper.getMainLooper())

        val cl = hostClassLoader ?: app.classLoader
        val sbHook = HyperOsStatusBarHook(
            classLoader = cl,
            onStatusChanged = { reportStatusAsync() }
        )
        val gridHook = HyperOsNotifGridHook(
            classLoader = cl,
            onStateChanged = {
                sbHook.refreshCoexistenceLayout()
                reportStatusAsync()
            }
        )
        sbHook.onStatusBarAttached = { sb ->
            gridHook.attachToStatusBar(sb)
            combinedHook?.attachToStatusBar(sb)
            // A theme can replace the entire bar mid-line without causing a media event.
            val track = if (isTestMode) testTrack else activeTimedTrack
            val index = if (isTestMode) testLineIndex else currentTimedLineIndex
            if (track != null && !isExternalActive()) {
                sbHook.updateTrackLines(track.lines, index.coerceAtLeast(0))
                track.lines.getOrNull(index)?.let { line ->
                    sbHook.updateLyricContent(line.main, line.sub, line.durationMs, false, index, true)
                }
            } else if (displayedMain.isNotBlank()) {
                sbHook.updateLyricContent(displayedMain, displayedSub, 4000L, false, 0, false)
            }
            refreshTickerState()
        }
        sbHook.onTintUpdated = { color ->
            gridHook.onTintChanged(color)
            combinedHook?.onTint(color)
        }
        sbHook.onIslandChanged = { showing, rect -> gridHook.onIslandUpdated(showing, rect) }
        sbHook.notifGridWidthProvider = { gridHook.getRenderedWidthPx() }
        sbHook.onNotificationAreaAvailable = gridHook::requestRefresh
        sbHook.onBeforeStatusBarDraw = gridHook::beforeStatusBarDraw
        sbHook.onLeftIslandClicked = { handleLeftIslandClicked() }
        sbHook.onLyricDisplayChanged = { refreshTickerState() }

        statusBarHook = sbHook
        notifGridHook = gridHook
        sbHook.installCaptureHook()
        combinedHook = runCatching {
            CombinedStatusHook({ reportStatusAsync() }, sbHook::setExternalClockVisible).also { it.installCapture(cl) }
        }.onFailure { HookBridge.logError("CombinedStatus capture", it) }.getOrNull()

        val ctx = appContext ?: return
        val userManager = ctx.getSystemService(UserManager::class.java)
        val unlocked = try {
            userManager?.isUserUnlocked == true
        } catch (_: Throwable) {
            false
        }

        if (unlocked) {
            // Already unlocked (e.g. SystemUI restarted after boot or device has no PIN lock):
            // Wait 4s so boot animation / launcher settle completely before installing Stage 2.
            HookBridge.log("User already unlocked; scheduling Stage 2 activation in 4000ms")
            mainHandler?.postDelayed({ activateStage2(ctx, cl) }, 4000L)
        } else {
            // Direct Boot (still booting / at initial lockscreen): do NOTHING until user unlocks!
            HookBridge.log("Direct Boot detected; waiting for ACTION_USER_UNLOCKED before Stage 2")
            val unlockFilter = IntentFilter(Intent.ACTION_USER_UNLOCKED)
            val unlockReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    try {
                        ctx.unregisterReceiver(this)
                    } catch (_: Throwable) {
                    }
                    HookBridge.log("ACTION_USER_UNLOCKED received; scheduling Stage 2 in 2000ms")
                    mainHandler?.postDelayed({ activateStage2(ctx, cl) }, 2000L)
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

    private fun activateStage2(ctx: Context, classLoader: ClassLoader) {
        if (stage2Started) return
        stage2Started = true
        HookBridge.log("Activating Stage 2 hooks, MediaSessionTracker, and IPC")

        try {
            screenInteractive = ctx.getSystemService(PowerManager::class.java)?.isInteractive != false
            statusBarHook?.setScreenInteractive(screenInteractive)
            notifGridHook?.setScreenInteractive(screenInteractive)
            combinedHook?.setScreenInteractive(screenInteractive)
            runCatching { combinedHook?.activate(ctx, classLoader) }
                .onFailure { HookBridge.logError("CombinedStatus activation", it) }
            notifGridHook?.activateAfterUnlock()
            statusBarHook?.activateAfterUnlock()

            val notifHook = NotificationLyricHook(
                classLoader = classLoader,
                activeMediaPackageProvider = { mediaTracker?.activePackageName },
                onLyricReceived = { pkg, rawText ->
                    mainHandler?.post { onLiveFallbackLyric(pkg, rawText, fromNotification = true) }
                },
                onLyricCleared = { pkg ->
                    mainHandler?.post { clearLiveFallbackIfSource("系统通知歌词", pkg) }
                }
            )
            notificationHook = notifHook
            notifHook.install()

            registerBroadcastReceivers(ctx)
            loadConfigFromProviderAsync()

            val tracker = SystemMediaTracker(
                context = ctx,
                listener = object : SystemMediaTracker.Listener {
                    override fun onSessionSwitched(newPackageName: String) {
                        handleSessionSwitched(newPackageName)
                    }

                    override fun onTrackChanged(metadata: TrackMetadata) {
                        handleTrackChanged(metadata)
                    }

                    override fun onPlaybackStateChanged(isPlaying: Boolean, positionMs: Long, speed: Float) {
                        handlePlaybackStateChanged(isPlaying)
                    }

                    override fun canReadTrackAnchor(): Boolean =
                        config.enabled && screenInteractive && !isTestMode && !isExternalActive() &&
                            statusBarHook?.canShowFirstLine() == true

                    override fun onPlaybackAnchorAdjusted() {
                        // A sub-frame correction changes the next line deadline. Continuous sweeps
                        // already see it within one frame; hidden copies need no extra callbacks.
                        if (!isTestMode && tickerRunning && tickQueued && waitingStaticTick &&
                            (statusBarHook?.isLyricActuallyShown() == true ||
                                (currentTimedLineIndex < 0 && statusBarHook?.canShowFirstLine() == true))
                        ) refreshTickerState()
                    }

                    override fun onEmbeddedLrcReceived(metadata: TrackMetadata, rawLrc: String) {
                        val parsed = LrcParser.parseCombined(
                            trackKey = metadata.stableKey,
                            title = metadata.title,
                            artist = metadata.artist,
                            source = EMBEDDED_LYRIC_SOURCE,
                            mainLrc = rawLrc,
                            durationMs = metadata.durationMs
                        )
                        if (parsed != null && metadata.stableKey == activeTrackKey) {
                            applyEmbeddedTimedTrack(metadata.stableKey, parsed)
                        }
                    }

                    override fun onCarLyricLineReceived(packageName: String, lyricLine: String) {
                        onLiveFallbackLyric(packageName, lyricLine, fromNotification = false)
                    }

                    override fun onArtworkChanged(artwork: Bitmap?, accentColor: Int) {
                        if (!isTestMode) statusBarHook?.updateMediaVisuals(artwork, accentColor)
                    }

                    override fun onSessionStopped() {
                        handleSessionStopped()
                    }
                }
            )
            mediaTracker = tracker
            tracker.start()
        } catch (t: Throwable) {
            HookBridge.logError("activateStage2 failed", t)
        }
    }

    private fun registerBroadcastReceivers(ctx: Context) {
        val filter = IntentFilter().apply {
            addAction(IpcContract.ACTION_CONFIG_CHANGED)
            addAction(IpcContract.ACTION_TEST_LYRIC)
            addAction(IpcContract.ACTION_STOP_TEST)
            addAction(IpcContract.ACTION_PING_SYSTEMUI)
            addAction(IpcContract.ACTION_REMATCH_LYRIC)
            addAction(IpcContract.ACTION_EXTERNAL_LYRIC)
            addAction(IpcContract.ACTION_LYRIC_SERVER_COMPAT)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                try {
                    val action = intent?.action ?: return
                    // External lyric, media, layout and screen events never open the IPC window.
                    when (action) {
                        IpcContract.ACTION_PING_SYSTEMUI, IpcContract.ACTION_CONFIG_CHANGED,
                        IpcContract.ACTION_TEST_LYRIC, IpcContract.ACTION_STOP_TEST,
                        IpcContract.ACTION_REMATCH_LYRIC -> openCompanionWindow()
                    }
                    when (action) {
                        IpcContract.ACTION_CONFIG_CHANGED -> {
                            val json = intent.getStringExtra(IpcContract.KEY_CONFIG_JSON)
                            if (!json.isNullOrBlank()) {
                                applyNewConfig(AppConfig.fromJson(json))
                            } else {
                                loadConfigFromProviderAsync()
                            }
                        }

                        IpcContract.ACTION_TEST_LYRIC -> {
                            val songIdx = intent.getIntExtra(IpcContract.EXTRA_SONG_INDEX, 0)
                            val trackJson = intent.getStringExtra(IpcContract.EXTRA_TRACK_JSON)
                            val track = TimedLyricTrack.fromJson(trackJson)
                                ?: DemoTracks.tracks.getOrElse(songIdx) { DemoTracks.tracks.first() }
                            startTestDemo(track)
                        }

                        IpcContract.ACTION_STOP_TEST -> stopTestDemo()

                        IpcContract.ACTION_PING_SYSTEMUI -> reportStatusAsync(
                            intent.getStringExtra(IpcContract.KEY_RESTART_REQUEST), immediate = true
                        )

                        IpcContract.ACTION_REMATCH_LYRIC -> {
                            cancelPendingRetry()
                            exhaustedTrackKey = ""
                            mediaTracker?.refreshSessions()
                            val meta = mediaTracker?.getCurrentTrack()
                            if (meta != null && config.enableOnlineLookup) {
                                activeMetadata = meta
                                activeTrackKey = meta.stableKey
                                requestBilingualLyricAsync(
                                    metadata = meta,
                                    explicitRematch = true,
                                    retryAttempt = 0
                                )
                            }
                            reportStatusAsync()
                        }

                        IpcContract.ACTION_EXTERNAL_LYRIC -> {
                            if (!config.enableExternalProtocol) return
                            val playing = intent.getBooleanExtra(IpcContract.EXTRA_PLAYING, true)
                            if (!playing) {
                                clearExternalLyric()
                            } else {
                                val main = intent.getStringExtra(IpcContract.EXTRA_MAIN).orEmpty()
                                val sub = intent.getStringExtra(IpcContract.EXTRA_SUB).orEmpty()
                                val dur = intent.getLongExtra(IpcContract.EXTRA_DURATION_MS, 4000L)
                                if (main.isNotBlank()) applyExternalLyric(main, sub, dur)
                            }
                        }

                        IpcContract.ACTION_LYRIC_SERVER_COMPAT -> {
                            if (!config.enableExternalProtocol) return
                            val type = intent.getStringExtra("Lyric_Type").orEmpty()
                            val data = intent.getStringExtra("Lyric_Data").orEmpty()
                            if (type.equals("stop", ignoreCase = true) || data.isBlank()) {
                                clearExternalLyric()
                            } else {
                                val (m, s) = LrcParser.splitBilingualInline(data)
                                applyExternalLyric(m, s, 4000L)
                            }
                        }

                        // SCREEN_ON can precede keyguard dismissal by an arbitrary amount. No media
                        // rescan or companion IPC is needed when only the phone icons return.
                        Intent.ACTION_USER_PRESENT -> notifGridHook?.requestRefresh()

                        Intent.ACTION_SCREEN_OFF -> {
                            screenInteractive = false
                            statusBarHook?.setScreenInteractive(false)
                            notifGridHook?.setScreenInteractive(false)
                            combinedHook?.setScreenInteractive(false)
                            stopTicker()
                            stopSessionWatchdog()
                        }

                        Intent.ACTION_SCREEN_ON -> {
                            screenInteractive = true
                            statusBarHook?.setScreenInteractive(true)
                            notifGridHook?.setScreenInteractive(true)
                            combinedHook?.setScreenInteractive(true)
                            if (externalMain.isNotBlank() && !isExternalActive()) clearExternalLyric()
                            mediaTracker?.refreshSessions()
                            startSessionWatchdog()
                            refreshTickerState()
                        }
                    }
                } catch (_: Throwable) {
                }
            }
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ctx.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                ctx.registerReceiver(receiver, filter)
            }
        } catch (t: Throwable) {
            HookBridge.logError("registerBroadcastReceivers", t)
        }
    }

    private fun loadConfigFromProviderAsync() {
        val ctx = appContext ?: return
        statusExecutor.execute {
            try {
                val res = ctx.contentResolver.call(
                    IpcContract.PROVIDER_URI,
                    IpcContract.METHOD_GET_CONFIG,
                    null,
                    null
                )
                val json = res?.getString(IpcContract.KEY_CONFIG_JSON)
                if (!json.isNullOrBlank()) {
                    val loaded = AppConfig.fromJson(json)
                    mainHandler?.post { applyNewConfig(loaded) }
                }
            } catch (t: Throwable) {
                HookBridge.log("Config provider not ready yet (using defaults): ${t.message}")
            }
        }
    }

    private fun applyNewConfig(appConfig: AppConfig) {
        val newConfig = appConfig.lyric
        val wasEnabled = config.enabled
        val wasOnline = config.enabled && config.enableOnlineLookup
        val nowOnline = newConfig.enabled && newConfig.enableOnlineLookup
        val onlineChanged = !wasOnline && nowOnline
        val onlineDisabled = wasOnline && !nowOnline
        if (onlineDisabled) {
            invalidateLookup()
            exhaustedTrackKey = ""
            cancelPendingRetry()
        } else if (onlineChanged) {
            exhaustedTrackKey = ""
        }
        combinedHook?.update(appConfig.combinedStatus)
        config = newConfig
        notifGridHook?.updateConfig(appConfig.notifGrid)
        statusBarHook?.updateConfig(newConfig)
        if (!newConfig.enableExternalProtocol && externalMain.isNotEmpty()) clearExternalLyric()
        if (!newConfig.enabled) {
            statusBarHook?.setLyricVisible(false)
            stopTicker()
            stopSessionWatchdog()
        } else {
            if (!wasEnabled) {
                currentTimedLineIndex = -1
                if (isTestMode || isExternalActive()) statusBarHook?.setLyricVisible(true)
            }
            if (recheckTrackMetadata) startSessionWatchdog()
            if (onlineChanged) ensurePlayingLookup()
            refreshTickerState()
        }
        reportStatusAsync()
    }

    private fun startTestDemo(track: TimedLyricTrack) {
        if (track.lines.isEmpty()) return
        isTestMode = true
        stopSessionWatchdog()
        testTrack = track
        testStartElapsedMs = SystemClock.elapsedRealtime()
        testLineIndex = -1
        mainHandler?.removeCallbacks(pauseHideRunnable)
        statusBarHook?.updateTrackLines(track.lines, 0)
        statusBarHook?.updateMediaVisuals(null, 0xFFFFB240.toInt())
        statusBarHook?.setPlaybackActive(true)
        statusBarHook?.setLyricVisible(true)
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
        val track = activeTimedTrack
        currentTimedLineIndex = -1
        statusBarHook?.setPlaybackActive(playing)
        statusBarHook?.updateMediaVisuals(tracker?.getCurrentArtwork(), tracker?.getCurrentAccentColor() ?: 0xFFFFB240.toInt())
        if (isExternalActive()) {
            activeSourceLabel = "外部协议 (SuperLyric/广播)"
            showLine(externalMain, externalSub, 4000L, animate = false, lineIndex = 0, isTimed = false)
            stopTicker()
        } else if (playing && track != null) {
            statusBarHook?.updateTrackLines(track.lines, 0)
            refreshTickerState()
        } else {
            displayedMain = ""
            displayedSub = ""
            statusBarHook?.clearLyric()
            activeSourceLabel = "待机"
            stopTicker()
        }
        if (sessionActive) {
            ensurePlayingLookup()
            startSessionWatchdog()
        }
        reportStatusAsync()
    }

    private fun isExternalActive(): Boolean =
        config.enableExternalProtocol &&
            externalMain.isNotBlank() &&
            (SystemClock.elapsedRealtime() - externalLastTimeMs) < EXTERNAL_TIMEOUT_MS

    private fun applyExternalLyric(main: String, sub: String, durationMs: Long) {
        if (isTestMode) return
        externalMain = main.trim()
        externalSub = sub.trim()
        externalLastTimeMs = SystemClock.elapsedRealtime()
        stopTicker()
        mainHandler?.removeCallbacks(expireExternal)
        mainHandler?.postDelayed(expireExternal, EXTERNAL_TIMEOUT_MS)
        mainHandler?.removeCallbacks(pauseHideRunnable)
        activeSourceLabel = "外部协议 (SuperLyric/广播)"
        showLine(externalMain, externalSub, durationMs, animate = true, lineIndex = 0, isTimed = false)
        statusBarHook?.updateLineProgress(1f, isTimed = false)
        statusBarHook?.setLyricVisible(true)
        reportStatusAsync()
    }

    private fun clearExternalLyric() {
        if (externalMain.isEmpty()) return
        mainHandler?.removeCallbacks(expireExternal)
        externalMain = ""
        externalSub = ""
        externalLastTimeMs = 0L
        if (!isTestMode) {
            if (mediaTracker?.isCurrentlyPlaying() == true && activeTimedTrack != null) {
                currentTimedLineIndex = -1
                refreshTickerState()
            } else {
                displayedMain = ""
                displayedSub = ""
                activeSourceLabel = if (sessionActive) "暂无歌词" else "待机"
                statusBarHook?.setLyricVisible(false)
            }
            reportStatusAsync()
        }
    }

    private fun handleSessionSwitched(newPackageName: String) {
        sessionActive = true
        playbackActive = false
        startSessionWatchdog()
        cancelPendingRetry()
        invalidateLookup()
        mainHandler?.removeCallbacks(pauseHideRunnable)
        activeTimedTrack = null
        activeMetadata = null
        activeTrackKey = ""
        exhaustedTrackKey = ""
        currentTimedLineIndex = -1
        liveFallbackMain = ""
        liveFallbackSub = ""
        liveFallbackSource = ""
        liveFallbackPackage = ""
        if (isTestMode) return
        statusBarHook?.setPlaybackActive(false)
        stopTicker()
        if (!isExternalActive()) {
            displayedMain = ""
            displayedSub = ""
            statusBarHook?.clearLyric()
            activeSourceLabel = "切换播放器"
        }
        reportStatusAsync()
    }

    private fun handleTrackChanged(metadata: TrackMetadata) {
        val prevKey = activeTrackKey
        val sameSongDurationResolved = prevKey.isNotEmpty() &&
            metadata.durationMs > 0L &&
            prevKey == metadata.copy(durationMs = 0L).stableKey

        cancelPendingRetry()
        invalidateLookup()
        if (!sameSongDurationResolved) mainHandler?.removeCallbacks(pauseHideRunnable)
        activeMetadata = metadata
        activeTrackKey = metadata.stableKey
        recheckTrackMetadata = true
        startSessionWatchdog()
        exhaustedTrackKey = ""
        if (!sameSongDurationResolved) {
            activeTimedTrack = null
            currentTimedLineIndex = -1
            liveFallbackMain = ""
            liveFallbackSub = ""
            liveFallbackPackage = ""
            if (!isTestMode && !isExternalActive()) {
                stopTicker()
                displayedMain = ""
                displayedSub = ""
                activeSourceLabel = "暂无歌词"
                statusBarHook?.clearLyric()
            }
        }

        // A restored PAUSED session must not wake the companion just to prefetch lyrics.
        // A real play transition (or a manual rematch) can start the lookup later.
        ensurePlayingLookup()
        reportStatusAsync()
    }

    private fun invalidateLookup() {
        lyricRequestEpoch.invalidate()
        if (inFlightTrackKey.isNotEmpty()) lyricClient.cancel()
        inFlightTrackKey = ""
    }

    private fun cancelPendingRetry() {
        pendingRetryRunnable?.let { mainHandler?.removeCallbacks(it) }
        pendingRetryRunnable = null
    }

    private fun startSessionWatchdog() {
        val handler = mainHandler ?: return
        if (checkingSessions || !screenInteractive || !config.enabled || isTestMode) return
        if (watchdogRunning) handler.removeCallbacks(sessionWatchdogRunnable)
        watchdogRunning = handler.postDelayed(sessionWatchdogRunnable, 1800L)
    }

    private fun stopSessionWatchdog() {
        watchdogRunning = false
        mainHandler?.removeCallbacks(sessionWatchdogRunnable)
    }

    private fun ensurePlayingLookup() {
        if (!config.enabled || !config.enableOnlineLookup || isTestMode || !playbackActive ||
            pendingRetryRunnable != null || inFlightTrackKey.isNotEmpty()
        ) return
        val metadata = activeMetadata ?: return
        val key = activeTrackKey
        val loaded = activeTimedTrack
        if (metadata.title.isBlank() || key == exhaustedTrackKey ||
            (loaded?.trackKey == key && loaded.source != EMBEDDED_LYRIC_SOURCE)
        ) return
        requestAutomaticLookup(metadata)
    }

    private fun requestBilingualLyricAsync(
        metadata: TrackMetadata,
        explicitRematch: Boolean = false,
        retryAttempt: Int = 0
    ) {
        if (!config.enabled || !config.enableOnlineLookup) return
        val ctx = appContext ?: return
        val requestedKey = metadata.stableKey
        val requestEpoch = lyricRequestEpoch.begin()
        inFlightTrackKey = requestedKey
        lyricClient.start(
            ctx.contentResolver, metadata,
            isCurrent = { lyricRequestEpoch.isCurrent(requestEpoch) },
            explicitRematch = explicitRematch
        ) { track, complete ->
            mainHandler?.post {
                if (!lyricRequestEpoch.isCurrent(requestEpoch)) return@post
                if (!complete) {
                    if (track != null && activeTrackKey == requestedKey && track.trackKey == requestedKey) {
                        applyTimedTrack(track)
                    }
                } else if (track != null) {
                    handleLyricLookupSuccess(requestEpoch, requestedKey, explicitRematch, track)
                } else {
                    handleLyricLookupFailure(metadata, requestEpoch, requestedKey, explicitRematch, retryAttempt)
                }
            }
        }
    }

    private fun handleLyricLookupSuccess(
        requestEpoch: Long,
        requestedKey: String,
        explicitRematch: Boolean,
        track: TimedLyricTrack
    ) {
        if (!lyricRequestEpoch.isCurrent(requestEpoch)) return
        if (inFlightTrackKey == requestedKey) inFlightTrackKey = ""
        lyricRequestEpoch.finish(requestEpoch)
        if (activeTrackKey != requestedKey || track.trackKey != requestedKey) return
        // A manual lookup bypasses the provider cache; keep the diagnostic flag out of the cache.
        cancelPendingRetry()
        exhaustedTrackKey = ""
        val selected = if (explicitRematch) track.copy(userRematched = true) else track
        if (activeTimedTrack !== track) {
            applyTimedTrack(selected)
        } else {
            // The IPC client reuses the preview object when no word upgrade was found.
            // Mark completion without restarting the line animation.
            activeTimedTrack = selected
            reportStatusAsync()
        }
    }

    private fun handleLyricLookupFailure(
        metadata: TrackMetadata,
        requestEpoch: Long,
        requestedKey: String,
        explicitRematch: Boolean,
        retryAttempt: Int
    ) {
        if (!lyricRequestEpoch.isCurrent(requestEpoch)) return
        if (inFlightTrackKey == requestedKey) inFlightTrackKey = ""
        if (activeTrackKey == requestedKey && config.enableOnlineLookup && retryAttempt < 2) {
            val delayMs = if (retryAttempt == 0) 1800L else 4000L
            cancelPendingRetry()
            val retryTask = Runnable {
                if (!lyricRequestEpoch.isCurrent(requestEpoch)) return@Runnable
                pendingRetryRunnable = null
                if (activeTrackKey == requestedKey && config.enableOnlineLookup &&
                    (explicitRematch || (playbackActive && !isTestMode))
                ) {
                    requestBilingualLyricAsync(
                        metadata = metadata,
                        explicitRematch = explicitRematch,
                        retryAttempt = retryAttempt + 1
                    )
                } else {
                    lyricRequestEpoch.finish(requestEpoch)
                }
            }
            pendingRetryRunnable = retryTask
            mainHandler?.postDelayed(retryTask, delayMs)
        } else {
            lyricRequestEpoch.finish(requestEpoch)
            if (activeTrackKey == requestedKey) exhaustedTrackKey = requestedKey
        }
        reportStatusAsync()
    }

    private fun applyEmbeddedTimedTrack(trackKey: String, track: TimedLyricTrack) {
        if (activeTrackKey != trackKey || track.trackKey != trackKey) return
        val current = activeTimedTrack
        // Embedded LRC is a fallback, even when it arrives after the network response.
        if (config.enableOnlineLookup && current?.trackKey == trackKey && current.source != EMBEDDED_LYRIC_SOURCE) return
        applyTimedTrack(track)
    }

    private fun applyTimedTrack(track: TimedLyricTrack) {
        activeTimedTrack = track
        currentTimedLineIndex = -1
        if (isTestMode || isExternalActive()) return
        activeSourceLabel = track.source
        statusBarHook?.updateTrackLines(track.lines, 0)
        // The first tick checks the active-read deadline. Preview and final delivery must not
        // each force a Binder read, especially when the status bar is hidden or the song paused.
        if (mediaTracker?.isCurrentlyPlaying() == true) {
            mainHandler?.removeCallbacks(pauseHideRunnable)
            refreshTickerState()
        }
        reportStatusAsync()
    }

    private fun handlePlaybackStateChanged(isPlaying: Boolean) {
        val transition = playbackActive != isPlaying
        playbackActive = isPlaying
        if (isTestMode) return
        if (!transition) {
            if (isPlaying) refreshTickerState() // seek, speed or fresh progress anchor
            return
        }
        statusBarHook?.setPlaybackActive(isPlaying)
        startSessionWatchdog()
        if (isPlaying) {
            mainHandler?.removeCallbacks(pauseHideRunnable)
            // The first tick will reveal a new timeline once its first line actually starts.
            if (isExternalActive() || (activeTimedTrack != null && currentTimedLineIndex >= 0) ||
                (activeTimedTrack == null && liveFallbackMain.isNotBlank())
            ) {
                if (!isExternalActive()) activeSourceLabel = activeTimedTrack?.source ?: liveFallbackSource
                statusBarHook?.setLyricVisible(true)
                reportStatusAsync()
            }
            ensurePlayingLookup()
            refreshTickerState()
        } else {
            stopTicker()
            mainHandler?.removeCallbacks(pauseHideRunnable)
            mainHandler?.postDelayed(pauseHideRunnable, config.hideWhenPausedDelayMs.toLong())
        }
    }

    private fun handleSessionStopped() {
        if (!sessionActive && !playbackActive && activeTimedTrack == null && activeTrackKey.isEmpty() &&
            inFlightTrackKey.isEmpty() && pendingRetryRunnable == null && liveFallbackMain.isEmpty()
        ) return
        sessionActive = false
        playbackActive = false
        recheckTrackMetadata = false
        stopSessionWatchdog()
        mainHandler?.removeCallbacks(pauseHideRunnable)
        cancelPendingRetry()
        activeTimedTrack = null
        activeMetadata = null
        activeTrackKey = ""
        invalidateLookup()
        exhaustedTrackKey = ""
        currentTimedLineIndex = -1
        liveFallbackMain = ""
        liveFallbackSub = ""
        liveFallbackPackage = ""
        liveFallbackSource = ""
        if (isTestMode) return
        stopTicker()
        statusBarHook?.setPlaybackActive(false)
        statusBarHook?.updateMediaVisuals(null, 0xFFFFB240.toInt())
        if (!isExternalActive()) {
            displayedMain = ""
            displayedSub = ""
            statusBarHook?.clearLyric()
            activeSourceLabel = "待机"
        }
        reportStatusAsync()
    }

    private fun onLiveFallbackLyric(pkg: String, rawText: String, fromNotification: Boolean) {
        if (isTestMode || !config.enabled) return
        if (fromNotification && !config.enableNotificationLyric) return
        if (!fromNotification && !config.enableCarLyric) return
        if (isExternalActive()) return

        val (main, sub) = LrcParser.splitBilingualInline(rawText)
        if (main.isBlank()) return

        val sourceName = if (fromNotification) "系统通知歌词" else "车载蓝牙歌词"
        liveFallbackMain = main
        liveFallbackSub = sub
        liveFallbackSource = sourceName
        liveFallbackPackage = pkg
        liveFallbackTimeMs = SystemClock.elapsedRealtime()

        // These channels carry text without a reliable lyric-start timestamp.
        // Their arrival time cannot establish an absolute timeline correction.
        val track = activeTimedTrack
        if (track != null && track.lines.isNotEmpty()) {
            return
        }

        if (mediaTracker?.isCurrentlyPlaying() == true || fromNotification) {
            mainHandler?.removeCallbacks(pauseHideRunnable)
            activeSourceLabel = sourceName
            showLine(main, sub, 4000L, animate = true, lineIndex = 0, isTimed = false)
            statusBarHook?.updateLineProgress(1f, isTimed = false)
            statusBarHook?.setLyricVisible(true)
            reportStatusAsync()
        }
    }

    private fun clearLiveFallbackIfSource(source: String, packageName: String) {
        if (liveFallbackSource == source && liveFallbackPackage == packageName) {
            liveFallbackMain = ""
            liveFallbackSub = ""
            liveFallbackPackage = ""
            if (!isTestMode && activeTimedTrack == null && !isExternalActive()) {
                statusBarHook?.setLyricVisible(false)
            }
        }
    }

    /** State changes (including seek, re-layout and becoming visible) preempt a long static wait. */
    private fun refreshTickerState() {
        val shouldTick = config.enabled && screenInteractive && (
            isTestMode || (mediaTracker?.isCurrentlyPlaying() == true && activeTimedTrack != null && !isExternalActive())
            )
        if (!shouldTick) {
            stopTicker()
            return
        }
        tickerRunning = true
        if (tickQueued) mainHandler?.removeCallbacks(tickRunnable)
        scheduleTick(0L)
    }

    private fun scheduleTick(delayMs: Long) {
        waitingStaticTick = delayMs > PROGRESS_TICK_MS
        tickQueued = mainHandler?.postDelayed(tickRunnable, delayMs) == true
    }

    private fun stopTicker() {
        tickerRunning = false
        if (tickQueued) mainHandler?.removeCallbacks(tickRunnable)
        tickQueued = false
    }

    private fun onTick(): Long {
        val track: TimedLyricTrack
        val position: Long
        val speed: Float
        val timelineMs: Long
        val index: Int
        val bar = statusBarHook
        val shown = bar?.isLyricActuallyShown() == true
        var loopEnd = 0L
        var sleepCapMs = STATIC_TICK_MS
        if (isTestMode) {
            track = testTrack ?: return STATIC_TICK_MS
            loopEnd = track.lines.lastOrNull()?.endTimeMs?.coerceAtLeast(1000L) ?: return STATIC_TICK_MS
            position = (SystemClock.elapsedRealtime() - testStartElapsedMs) % loopEnd
            speed = 1f
            timelineMs = position
            index = track.findLineIndexAt(position).coerceAtLeast(0)
        } else {
            if (isExternalActive()) return STATIC_TICK_MS
            track = activeTimedTrack ?: return STATIC_TICK_MS
            val tracker = mediaTracker ?: return STATIC_TICK_MS
            if (!tracker.isCurrentlyPlaying()) return STATIC_TICK_MS
            val allowLivePoll = shown || (currentTimedLineIndex < 0 && bar?.canShowFirstLine() == true)
            val raw = tracker.computeCurrentPositionMs(allowLivePoll)
            if (!tracker.isCurrentlyPlaying()) return STATIC_TICK_MS
            // Wake for the actual deadline, not another full interval after an intervening tick.
            if (allowLivePoll) sleepCapMs = minOf(sleepCapMs, tracker.untilLivePollMs(true).coerceAtLeast(1L))
            timelineMs = raw + config.lyricOffsetMs
            position = timelineMs.coerceAtLeast(0L)
            speed = tracker.positionSpeed(raw)
            index = track.findLineIndexAt(timelineMs)
        }

        // Even with no visible view the intro must reach line zero, and the current line must
        // follow playback so that a newly visible bar never displays a previous verse.
        // Use the unclamped timeline for negative offsets. Recheck a static deadline one
        // frame early, then sleep exactly the remainder, without forcing another Binder read.
        val next = track.lines.getOrNull(index + 1)?.timeMs ?: loopEnd
        val untilNext = nextTickDelayMs(next - timelineMs, speed, sleepCapMs)
        if (index < 0) {
            if (currentTimedLineIndex != -1 || displayedMain.isNotEmpty() || displayedSub.isNotEmpty()) {
                currentTimedLineIndex = -1
                displayedMain = ""
                displayedSub = ""
                statusBarHook?.clearLyric()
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
            if (previous < 0) statusBarHook?.updateTrackLines(track.lines, index)
            showLine(line.main, line.sub, line.durationMs, animate = previous >= 0, lineIndex = index, isTimed = true)
            if (!isTestMode) {
                statusBarHook?.setLyricVisible(true)
                reportStatusAsync()
            }
        }
        if (bar == null) return untilNext
        if (!shown && index == previous) return untilNext
        return track.withLineProgress(index, position) { ratio, chars ->
            // Seed a new line before layout, even if a seek lands halfway into it. On visibility
            // restoration or a same-line seek also send the sample before testing for overflow.
            bar.updateLineProgress(ratio, isTimed = true, charProgress = chars)
            if (speed > 0f && ratio < 1f && (shown || bar.isLyricActuallyShown()) && bar.needsContinuousProgress()) {
                minOf(PROGRESS_TICK_MS, untilNext)
            } else untilNext
        }
    }

    internal fun nextTickDelayMs(remainingMs: Long, speed: Float, sleepCapMs: Long): Long {
        if (remainingMs <= 0L || speed <= 0f || !speed.isFinite()) return sleepCapMs
        val wallMs = kotlin.math.ceil(remainingMs / speed.toDouble()).toLong().coerceAtLeast(1L)
        return when {
            wallMs > sleepCapMs + PROGRESS_TICK_MS -> sleepCapMs
            wallMs > 2 * PROGRESS_TICK_MS -> wallMs - PROGRESS_TICK_MS
            else -> minOf(sleepCapMs, wallMs)
        }
    }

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
        statusBarHook?.updateLyricContent(main, sub, durationMs, animate, lineIndex, isTimed)
    }

    private fun handleLeftIslandClicked() {
        val ctx = appContext ?: return
        when (config.leftIsland.clickAction) {
            LeftIslandClickAction.OPEN_CONTROL_CENTER -> {
                statusBarHook?.openHyperOsControlCenter(ctx)
            }
            LeftIslandClickAction.OPEN_MUSIC_APP -> {
                mediaTracker?.openActiveMusicApp()
            }
            LeftIslandClickAction.TOGGLE_PLAY_PAUSE -> {
                mediaTracker?.togglePlayPause()
            }
            LeftIslandClickAction.NONE -> Unit
        }
    }

    private fun buildSyncDebugInfo(): String {
        val pkg = mediaTracker?.activePackageName.orEmpty()
        val playerLabel = when {
            pkg.contains("netease") -> "网易云"
            pkg.contains("qqmusic") -> "QQ音乐"
            pkg.contains("kugou") -> "酷狗"
            pkg.contains("apple") -> "AppleMusic"
            pkg.contains("luna") -> "汽水音乐"
            pkg == "com.miui.player" -> "小米音乐"
            pkg.isNotBlank() -> pkg.substringAfterLast('.')
            else -> "无播放器"
        }
        val external = !isTestMode && isExternalActive()
        val track = when {
            isTestMode -> testTrack
            external -> null
            else -> activeTimedTrack
        }
        val curLine = track?.lines?.getOrNull(if (isTestMode) testLineIndex else currentTimedLineIndex)
        val mode = when {
            track == null -> "无时间轴"
            curLine?.hasWordTimings ?: track.lines.any { it.hasWordTimings } -> "逐字"
            else -> "逐行"
        }
        val source = track?.source ?: activeSourceLabel
        val status = when {
            isTestMode || external -> ""
            activeTrackKey.isNotEmpty() && inFlightTrackKey == activeTrackKey -> "（匹配中）"
            pendingRetryRunnable != null -> "（等待重试）"
            activeTrackKey.isNotEmpty() && exhaustedTrackKey == activeTrackKey -> "（匹配失败）"
            track?.userRematched == true -> "（手动重匹）"
            else -> ""
        }
        val posMs = if (isTestMode) {
            (SystemClock.elapsedRealtime() - testStartElapsedMs) % (track?.lines?.lastOrNull()?.endTimeMs ?: 0L).coerceAtLeast(1000L)
        } else mediaTracker?.computeCurrentPositionMs(allowLivePoll = false) ?: 0L
        val lineTs = if (curLine != null) formatMs(curLine.timeMs) else "--:--"
        val offset = config.lyricOffsetMs
        val manual = if (offset > 0) "+$offset" else offset.toString()
        val player = if (isTestMode) "演示" else playerLabel
        // source includes both catalogues and 同轴校验 / 对齐±Nms when a word track was verified.
        return "$player · $source$status · $mode · 播放 ${formatMs(posMs)} / 词行 $lineTs · 手动${manual}ms"
    }

    private fun formatMs(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val sec = clamped / 1000L
        val m = sec / 60L
        val s = sec % 60L
        return "%02d:%02d.%03d".format(m, s, clamped % 1000L)
    }

    private fun openCompanionWindow() {
        companionWatchUntilMs = SystemClock.elapsedRealtime() + COMPANION_WATCH_MS
    }

    private fun reportStatusAsync(restartRequest: String? = null, immediate: Boolean = false) {
        val handler = mainHandler ?: return
        if (restartRequest != null) openCompanionWindow()
        if (SystemClock.elapsedRealtime() >= companionWatchUntilMs) return
        if (Looper.myLooper() !== handler.looper) {
            handler.post { reportStatusAsync(restartRequest, immediate) }
            return
        }
        if (immediate || restartRequest != null) {
            if (statusPending) handler.removeCallbacks(statusRunnable)
            statusPending = false
            sendStatus(restartRequest, immediate = true)
        } else if (!statusPending) {
            // Sample the latest UI state, not the first event in a burst.
            statusPending = handler.postDelayed(statusRunnable, STATUS_INTERVAL_MS)
        }
    }

    private fun sendStatus(restartRequest: String?, immediate: Boolean) {
        if (restartRequest == null && SystemClock.elapsedRealtime() >= companionWatchUntilMs) return
        val ctx = appContext ?: return
        val sb = statusBarHook
        val status = SystemUiStatus(
            connected = true,
            systemUiPid = Process.myPid(),
            statusBarBound = sb?.statusBarBound == true,
            clockHooked = sb?.clockHooked == true,
            darkHooked = sb?.darkHooked == true,
            islandHooked = sb?.islandHooked == true,
            notifHooked = notificationHook?.hooked == true,
            notifGridHooked = notifGridHook?.hooked == true && notifGridHook?.attached == true,
            mediaHooked = mediaTracker?.attached == true,
            activeSource = activeSourceLabel,
            currentTrackTitle = if (isTestMode) (testTrack?.title ?: "") else activeMetadata?.title.orEmpty(),
            currentMainLine = displayedMain,
            currentSubLine = displayedSub,
            calibrationOffsetMs = 0L,
            islandDebugInfo = sb?.islandDebugInfo.orEmpty(),
            widthDebugInfo = sb?.widthDebugInfo.orEmpty(),
            combinedStatusInfo = combinedHook?.summary.orEmpty(),
            notifGridDebugInfo = notifGridHook?.debugInfo.orEmpty(),
            syncDebugInfo = buildSyncDebugInfo(),
            frameworkInfo = HookBridge.frameworkInfo,
            lastError = sb?.lastError.orEmpty()
        )
        statusExecutor.execute {
            try {
                if (!immediate && status == lastReportedStatus) return@execute
                val bundle = Bundle().apply {
                    putString(IpcContract.KEY_STATUS_JSON, status.copy(timestampMs = System.currentTimeMillis()).toJson())
                    if (restartRequest != null) putString(IpcContract.KEY_RESTART_REQUEST, restartRequest)
                }
                // A busy executor or a sleep/wake cycle can outlive the observation window.
                if (restartRequest == null && SystemClock.elapsedRealtime() >= companionWatchUntilMs) return@execute
                val result = ctx.contentResolver.call(
                    IpcContract.PROVIDER_URI,
                    IpcContract.METHOD_REPORT_STATUS,
                    null,
                    bundle
                )
                if (result != null) lastReportedStatus = status
                // A broadcast alone must never restart SystemUI. Require a one-use app approval.
                if (restartRequest != null && result?.getBoolean(IpcContract.KEY_RESTART_APPROVED) == true &&
                    Application.getProcessName() == IpcContract.SYSTEMUI_PACKAGE
                ) {
                    Process.killProcess(Process.myPid())
                }
            } catch (_: Throwable) {
            }
        }
    }
}
