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
import android.os.Process
import android.os.SystemClock
import android.os.UserManager
import com.hyperlyric.status.combinedstatus.hook.CombinedStatusHook
import com.hyperlyric.status.common.config.AppConfig
import com.hyperlyric.status.common.hook.HookBridge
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
import java.util.concurrent.atomic.AtomicInteger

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

    private var mainHandler: Handler? = null
    private val statusExecutor by lazy {
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "HyperBar-Status").apply { isDaemon = true }
        }
    }
    private val lyricExecutor by lazy {
        val idGen = AtomicInteger(1)
        Executors.newFixedThreadPool(2) { r ->
            Thread(r, "HyperBar-Lyric-${idGen.getAndIncrement()}").apply { isDaemon = true }
        }
    }
    private val lyricRequestEpoch = LyricRequestEpoch()

    @Volatile private var bootHookInstalled = false
    @Volatile private var stage2Started = false
    @Volatile private var inFlightTrackKey: String = ""
    private var exhaustedTrackKey: String = ""
    private var pendingRetryRunnable: Runnable? = null
    private var watchdogRunning: Boolean = false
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
            if (!tickerRunning || !screenInteractive) return
            onTick()
            mainHandler?.postDelayed(this, 25L)
        }
    }

    /**
     * Lightweight standby watchdog (2.2s interval, screen-on only) that reconciles MediaSessions
     * if Android/HyperOS fails to deliver OnActiveSessionsChangedListener when switching apps.
     * Re-read once after a track change: some players fill in the album or duration silently.
     */
    private val sessionWatchdogRunnable = object : Runnable {
        override fun run() {
            if (!watchdogRunning || !screenInteractive) return
            try {
                if (config.enabled && !isTestMode) {
                    val playing = mediaTracker?.isCurrentlyPlaying() == true
                    if (!playing || activeTimedTrack == null || recheckTrackMetadata) {
                        recheckTrackMetadata = false
                        mediaTracker?.refreshSessions()
                        val meta = mediaTracker?.getCurrentTrack()
                        if (meta != null &&
                            mediaTracker?.isCurrentlyPlaying() == true &&
                            activeTimedTrack == null &&
                            config.enableOnlineLookup &&
                            inFlightTrackKey != meta.stableKey &&
                            exhaustedTrackKey != meta.stableKey &&
                            pendingRetryRunnable == null
                        ) {
                            requestBilingualLyricAsync(meta)
                        }
                    }
                }
            } catch (_: Throwable) {
            }
            mainHandler?.postDelayed(this, 2200L)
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
        }
        sbHook.onTintUpdated = { color ->
            gridHook.onTintChanged(color)
            combinedHook?.onTint(color)
        }
        sbHook.onIslandChanged = { showing, rect -> gridHook.onIslandUpdated(showing, rect) }
        sbHook.notifGridWidthProvider = { gridHook.getRenderedWidthPx() }
        sbHook.onLeftIslandClicked = { handleLeftIslandClicked() }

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
                        statusBarHook?.updateMediaVisuals(artwork, accentColor)
                                    }

                    override fun onSessionStopped() {
                        handleSessionStopped()
                    }
                }
            )
            mediaTracker = tracker
            tracker.start()
            startSessionWatchdog()

            reportStatusAsync()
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
        }

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                try {
                    val action = intent?.action ?: return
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
                            intent.getStringExtra(IpcContract.KEY_RESTART_REQUEST)
                        )

                        IpcContract.ACTION_REMATCH_LYRIC -> {
                            cancelPendingRetry()
                            exhaustedTrackKey = ""
                            mediaTracker?.refreshSessions()
                            val meta = mediaTracker?.getCurrentTrack()
                            if (meta != null && config.enableOnlineLookup) {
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

                        Intent.ACTION_SCREEN_OFF -> {
                            screenInteractive = false
                                        statusBarHook?.setScreenInteractive(false)
                            stopTicker()
                            stopSessionWatchdog()
                        }

                        Intent.ACTION_SCREEN_ON -> {
                            screenInteractive = true
                            statusBarHook?.setScreenInteractive(true)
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
        val onlineChanged = (!config.enableOnlineLookup && newConfig.enableOnlineLookup)
        val onlineDisabled = (config.enableOnlineLookup && !newConfig.enableOnlineLookup)
        if (onlineDisabled) {
            lyricRequestEpoch.invalidate()
            inFlightTrackKey = ""
            exhaustedTrackKey = ""
            cancelPendingRetry()
        } else if (onlineChanged) {
            exhaustedTrackKey = ""
        }
        combinedHook?.update(appConfig.combinedStatus)
        config = newConfig
        notifGridHook?.updateConfig(appConfig.notifGrid)
        statusBarHook?.updateConfig(newConfig)
        if (!newConfig.enabled) {
            statusBarHook?.setLyricVisible(false)
            stopTicker()
        } else {
            if (onlineChanged) {
                mediaTracker?.getCurrentTrack()?.let { meta ->
                    activeTrackKey = meta.stableKey
                    requestBilingualLyricAsync(meta)
                }
            }
            refreshTickerState()
        }
        reportStatusAsync()
    }

    private fun startTestDemo(track: TimedLyricTrack) {
        isTestMode = true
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
        onTick()
        reportStatusAsync()
    }

    private fun stopTestDemo() {
        if (!isTestMode) return
        isTestMode = false
        testTrack = null
        testLineIndex = -1
        if (mediaTracker?.isCurrentlyPlaying() == true && activeTimedTrack != null) {
            statusBarHook?.setPlaybackActive(true)
            statusBarHook?.updateTrackLines(activeTimedTrack!!.lines, currentTimedLineIndex.coerceAtLeast(0))
            refreshTickerState()
        } else {
            statusBarHook?.setPlaybackActive(false)
            statusBarHook?.clearLyric()
            activeSourceLabel = "待机"
            stopTicker()
        }
        reportStatusAsync()
    }

    private fun isExternalActive(): Boolean =
        config.enableExternalProtocol &&
            externalMain.isNotBlank() &&
            (SystemClock.elapsedRealtime() - externalLastTimeMs) < 15_000L

    private fun applyExternalLyric(main: String, sub: String, durationMs: Long) {
        if (isTestMode) return
        externalMain = main.trim()
        externalSub = sub.trim()
        externalLastTimeMs = SystemClock.elapsedRealtime()
        mainHandler?.removeCallbacks(pauseHideRunnable)
        activeSourceLabel = "外部协议 (SuperLyric/广播)"
        showLine(externalMain, externalSub, durationMs, animate = true, lineIndex = 0, isTimed = false)
        statusBarHook?.updateLineProgress(1f, isTimed = false)
        statusBarHook?.setLyricVisible(true)
        reportStatusAsync()
    }

    private fun clearExternalLyric() {
        externalMain = ""
        externalSub = ""
        externalLastTimeMs = 0L
        if (!isTestMode && mediaTracker?.isCurrentlyPlaying() != true) {
            statusBarHook?.setLyricVisible(false)
        }
    }

    private fun handleSessionSwitched(newPackageName: String) {
        if (isTestMode) return
        cancelPendingRetry()
        lyricRequestEpoch.invalidate()
        mainHandler?.removeCallbacks(pauseHideRunnable)
        activeTimedTrack = null
        activeTrackKey = ""
        inFlightTrackKey = ""
        exhaustedTrackKey = ""
        currentTimedLineIndex = -1
        liveFallbackMain = ""
        liveFallbackSub = ""
        liveFallbackSource = ""
        liveFallbackPackage = ""
        displayedMain = ""
        displayedSub = ""
        stopTicker()
        if (!isExternalActive()) {
            statusBarHook?.clearLyric()
            activeSourceLabel = "切换播放器"
        }
        reportStatusAsync()
    }

    private fun handleTrackChanged(metadata: TrackMetadata) {
        if (isTestMode) return
        val prevKey = activeTrackKey
        val sameSongDurationResolved = prevKey.isNotEmpty() &&
            metadata.durationMs > 0L &&
            prevKey == metadata.copy(durationMs = 0L).stableKey

        cancelPendingRetry()
        lyricRequestEpoch.invalidate()
        inFlightTrackKey = ""
        mainHandler?.removeCallbacks(pauseHideRunnable)
        activeTrackKey = metadata.stableKey
        recheckTrackMetadata = true
        exhaustedTrackKey = ""
        if (!sameSongDurationResolved) {
            activeTimedTrack = null
            currentTimedLineIndex = -1
            liveFallbackMain = ""
            liveFallbackSub = ""
            liveFallbackPackage = ""
            displayedMain = ""
            displayedSub = ""
            statusBarHook?.updateTrackLines(emptyList(), 0)
            if (!isExternalActive()) {
                statusBarHook?.clearLyric()
            }
        }

        if (config.enableOnlineLookup && metadata.title.isNotBlank()) {
            requestBilingualLyricAsync(metadata)
        }
        reportStatusAsync()
    }

    private fun cancelPendingRetry() {
        pendingRetryRunnable?.let { mainHandler?.removeCallbacks(it) }
        pendingRetryRunnable = null
    }

    private fun startSessionWatchdog() {
        if (!watchdogRunning && screenInteractive) {
            watchdogRunning = true
            mainHandler?.postDelayed(sessionWatchdogRunnable, 2200L)
        }
    }

    private fun stopSessionWatchdog() {
        watchdogRunning = false
        mainHandler?.removeCallbacks(sessionWatchdogRunnable)
    }

    private fun requestBilingualLyricAsync(
        metadata: TrackMetadata,
        explicitRematch: Boolean = false,
        retryAttempt: Int = 0
    ) {
        val ctx = appContext ?: return
        val requestedKey = metadata.stableKey
        val requestEpoch = lyricRequestEpoch.begin()
        inFlightTrackKey = requestedKey
        lyricExecutor.execute {
            if (!lyricRequestEpoch.isCurrent(requestEpoch)) return@execute
            var delivered = false
            try {
                val extras = Bundle().apply {
                    putString(IpcContract.KEY_TITLE, metadata.title)
                    putString(IpcContract.KEY_ARTIST, metadata.artist)
                    putString(IpcContract.KEY_ALBUM, metadata.album)
                    putLong(IpcContract.KEY_DURATION_MS, metadata.durationMs)
                    putString(IpcContract.KEY_PACKAGE_NAME, metadata.packageName)
                }
                val res = ctx.contentResolver.call(
                    IpcContract.PROVIDER_URI,
                    IpcContract.METHOD_FETCH_LYRIC,
                    null,
                    extras
                )
                val lyricJson = res?.getString(IpcContract.KEY_LYRIC_JSON)
                val track = TimedLyricTrack.fromJson(lyricJson)
                if (track != null && track.trackKey == requestedKey && track.lines.isNotEmpty()) {
                    delivered = true
                    mainHandler?.post {
                        handleLyricLookupSuccess(
                            requestEpoch = requestEpoch,
                            requestedKey = requestedKey,
                            explicitRematch = explicitRematch,
                            track = track
                        )
                    }
                }
            } catch (t: Throwable) {
                HookBridge.log("Bilingual lyric fetch skipped/failed (attempt=$retryAttempt): ${t.message}")
            }

            if (!delivered) {
                mainHandler?.post {
                    handleLyricLookupFailure(
                        metadata = metadata,
                        requestEpoch = requestEpoch,
                        requestedKey = requestedKey,
                        explicitRematch = explicitRematch,
                        retryAttempt = retryAttempt
                    )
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
        // The trigger affects diagnostics only. Both paths use the same online timeline.
        cancelPendingRetry()
        exhaustedTrackKey = ""
        applyTimedTrack(if (explicitRematch) track.copy(userRematched = true) else track)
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
                if (activeTrackKey == requestedKey && config.enableOnlineLookup) {
                    requestBilingualLyricAsync(
                        metadata = metadata,
                        explicitRematch = explicitRematch,
                        retryAttempt = retryAttempt + 1
                    )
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
        activeSourceLabel = track.source
        currentTimedLineIndex = -1
        statusBarHook?.updateTrackLines(track.lines, 0)
        val playingNow = mediaTracker?.refreshPlaybackStateNow() == true || mediaTracker?.isCurrentlyPlaying() == true
        if (!isTestMode && playingNow) {
            mainHandler?.removeCallbacks(pauseHideRunnable)
            refreshTickerState()
            onTick()
        }
        reportStatusAsync()
    }

    private fun handlePlaybackStateChanged(isPlaying: Boolean) {
        if (isTestMode) return
        statusBarHook?.setPlaybackActive(isPlaying)
        if (isPlaying) {
            mainHandler?.removeCallbacks(pauseHideRunnable)
            if (activeTimedTrack != null || liveFallbackMain.isNotBlank() || isExternalActive()) {
                statusBarHook?.setLyricVisible(true)
            } else if (config.enableOnlineLookup) {
                val meta = mediaTracker?.getCurrentTrack()
                if (meta != null && pendingRetryRunnable == null &&
                    inFlightTrackKey != meta.stableKey && exhaustedTrackKey != meta.stableKey
                ) {
                    activeTrackKey = meta.stableKey
                    requestBilingualLyricAsync(meta)
                }
            }
            refreshTickerState()
            if (activeTimedTrack != null) onTick()
        } else {
            stopTicker()
            mainHandler?.removeCallbacks(pauseHideRunnable)
            mainHandler?.postDelayed(pauseHideRunnable, config.hideWhenPausedDelayMs.toLong())
        }
    }

    private fun handleSessionStopped() {
        if (isTestMode) return
        cancelPendingRetry()
        activeTimedTrack = null
        activeTrackKey = ""
        lyricRequestEpoch.invalidate()
        inFlightTrackKey = ""
        exhaustedTrackKey = ""
        currentTimedLineIndex = -1
        liveFallbackMain = ""
        liveFallbackSub = ""
        liveFallbackPackage = ""
        stopTicker()
        statusBarHook?.setPlaybackActive(false)
        statusBarHook?.updateMediaVisuals(null, 0xFFFFB240.toInt())
        if (!isExternalActive()) {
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

    private fun refreshTickerState() {
        val shouldTick = config.enabled && screenInteractive && (
            isTestMode || (mediaTracker?.isCurrentlyPlaying() == true && activeTimedTrack != null && !isExternalActive())
            )
        if (shouldTick && !tickerRunning) {
            tickerRunning = true
            mainHandler?.post(tickRunnable)
        } else if (!shouldTick && tickerRunning) {
            stopTicker()
        }
    }

    private fun stopTicker() {
        tickerRunning = false
        mainHandler?.removeCallbacks(tickRunnable)
    }

    private fun onTick() {
        if (isTestMode) {
            val track = testTrack ?: return
            val totalDur = track.lines.lastOrNull()?.endTimeMs?.coerceAtLeast(1000L) ?: 10_000L
            val pos = (SystemClock.elapsedRealtime() - testStartElapsedMs) % totalDur
            val idx = track.findLineIndexAt(pos).coerceAtLeast(0)
            val line = track.lines[idx]
            if (idx != testLineIndex) {
                val animate = testLineIndex >= 0
                testLineIndex = idx
                showLine(line.main, line.sub, line.durationMs, animate = animate, lineIndex = idx, isTimed = true)
            }
            val sample = track.computeLineProgress(idx, pos)
            statusBarHook?.updateLineProgress(sample.ratio, isTimed = true, charProgress = sample.charProgress)
            return
        }

        if (isExternalActive()) return
        val track = activeTimedTrack ?: return
        val tracker = mediaTracker ?: return
        if (!tracker.isCurrentlyPlaying()) return

        val rawPos = tracker.computeCurrentPositionMs(allowLivePoll = true)
        val effectivePos = (rawPos + config.lyricOffsetMs).coerceAtLeast(0L)
        val idx = track.findLineIndexAt(effectivePos)
        if (idx < 0) {
            // A replacement timeline may still be in its intro after an early fallback line.
            if (currentTimedLineIndex != -1 || displayedMain.isNotEmpty() || displayedSub.isNotEmpty()) {
                currentTimedLineIndex = -1
                displayedMain = ""
                displayedSub = ""
                statusBarHook?.clearLyric()
            }
            return
        }

        val line = track.lines[idx]
        if (idx != currentTimedLineIndex) {
            val animate = currentTimedLineIndex >= 0
            currentTimedLineIndex = idx
            activeSourceLabel = track.source
            showLine(line.main, line.sub, line.durationMs, animate = animate, lineIndex = idx, isTimed = true)
            statusBarHook?.setLyricVisible(true)
            reportStatusAsync()
        }
        val sample = track.computeLineProgress(idx, effectivePos)
        statusBarHook?.updateLineProgress(sample.ratio, isTimed = true, charProgress = sample.charProgress)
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
            pkg.isNotBlank() -> pkg.substringAfterLast('.')
            else -> "无播放器"
        }
        val posMs = mediaTracker?.computeCurrentPositionMs(allowLivePoll = false) ?: 0L
        val track = activeTimedTrack
        val curLine = track?.lines?.getOrNull(currentTimedLineIndex)
        val mode = when {
            track == null -> "无时间轴"
            track.lines.any { it.hasWordTimings } -> "逐字(${track.lines.size}行)"
            else -> "逐行(${track.lines.size}行)"
        }
        val lineTs = if (curLine != null) formatMs(curLine.timeMs) else "--:--"
        val selection = when {
            activeTrackKey.isNotEmpty() && inFlightTrackKey == activeTrackKey -> "在线匹配中"
            pendingRetryRunnable != null -> "等待重试"
            activeTrackKey.isNotEmpty() && exhaustedTrackKey == activeTrackKey -> "在线匹配失败"
            track?.userRematched == true -> "手动重匹"
            track?.source == EMBEDDED_LYRIC_SOURCE -> "播放器内嵌"
            else -> "自动"
        }
        return "$playerLabel · $selection · $mode · 播放 ${formatMs(posMs)} / 词行 $lineTs · 手动${config.lyricOffsetMs}ms"
    }

    private fun formatMs(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val sec = clamped / 1000L
        val m = sec / 60L
        val s = sec % 60L
        val tenth = (clamped % 1000L) / 100L
        return "%02d:%02d.%d".format(m, s, tenth)
    }

    private fun reportStatusAsync(restartRequest: String? = null) {
        val ctx = appContext ?: return
        val sb = statusBarHook
        val status = SystemUiStatus(
            connected = true,
            systemUiPid = Process.myPid(),
            timestampMs = System.currentTimeMillis(),
            statusBarBound = sb?.statusBarBound == true,
            clockHooked = sb?.clockHooked == true,
            darkHooked = sb?.darkHooked == true,
            islandHooked = sb?.islandHooked == true,
            notifHooked = notificationHook?.hooked == true,
            notifGridHooked = notifGridHook?.hooked == true && notifGridHook?.attached == true,
            mediaHooked = mediaTracker?.attached == true,
            activeSource = activeSourceLabel,
            currentTrackTitle = if (isTestMode) (testTrack?.title ?: "") else (mediaTracker?.getCurrentTrack()?.title ?: ""),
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
                val bundle = Bundle().apply {
                    putString(IpcContract.KEY_STATUS_JSON, status.toJson())
                    if (restartRequest != null) putString(IpcContract.KEY_RESTART_REQUEST, restartRequest)
                }
                val result = ctx.contentResolver.call(
                    IpcContract.PROVIDER_URI,
                    IpcContract.METHOD_REPORT_STATUS,
                    null,
                    bundle
                )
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
