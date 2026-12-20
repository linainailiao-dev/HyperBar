package com.hyperlyric.status.common.config

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.hyperlyric.status.common.ipc.CompanionSession
import com.hyperlyric.status.common.ipc.IpcDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.hyperlyric.status.common.ipc.IpcContract
import com.hyperlyric.status.common.ipc.SystemUiStatus
import com.hyperlyric.status.common.systemui.SystemUiRestart
import com.hyperlyric.status.home.theme.AppThemeConfig
import com.hyperlyric.status.combinedstatus.model.CombinedStatusConfig
import com.hyperlyric.status.customclock.model.CustomClockConfig
import com.hyperlyric.status.customclock.project.ClockLivePreview
import com.hyperlyric.status.customclock.project.ClockProjectStore
import com.hyperlyric.status.lyric.model.LyricConfig
import com.hyperlyric.status.lyric.model.TimedLyricTrack
import com.hyperlyric.status.notifgrid.model.NotifGridConfig
import com.hyperlyric.status.statusbarorder.model.StatusBarOrderConfig
import com.hyperlyric.status.statusgrid.model.StatusIconGridConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class ConfigRepository private constructor(private val appContext: Context) {

    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _configFlow = MutableStateFlow(readConfigFromDisk())
    val configFlow: StateFlow<AppConfig> = _configFlow.asStateFlow()

    private val main = Handler(Looper.getMainLooper())
    private val delivery = ConfigDelivery(appContext, main)
    private val session = CompanionSession()
    private val projectWrites = Mutex()
    private var publishingProject = false
    private val edits = ConfigEditWindow()
    private val flush = Runnable { flushPendingConfig() }
    @Volatile internal var clockProjectRevision: String? = prefs.getString(KEY_CLOCK_REVISION, null)
        private set
    @Volatile internal var clockProjectsMigrated: Boolean = prefs.getBoolean(KEY_CLOCK_MIGRATED, false)
        private set
    internal val clockProjects by lazy { ClockProjectStore(appContext, this) }

    /** Serialize the two stores without making UI edits wait on disk I/O. */
    internal suspend fun commitProjectClock(
        clock: CustomClockConfig, revision: String, retireLegacy: Boolean
    ): Boolean = projectWrites.withLock {
        withContext(NonCancellable + Dispatchers.Main.immediate) {
            flushPendingConfig()
            publishingProject = true
            val previous = getConfig()
            val next = previous.copy(customClock = clock.copy(
                savedStyles = if (retireLegacy) emptyList() else previous.customClock.savedStyles
            ))
            val migrated = clockProjectsMigrated || retireLegacy
            try {
                val payload = withContext(Dispatchers.IO) {
                    val json = next.toJson()
                    val broadcast = if (next.customClock.savedStyles.isEmpty()) json else next.toSystemUiJson()
                    val before = prefs.getString(KEY_CONFIG, null)
                    try {
                        check(writeClockSnapshot(json, revision, migrated)) { "无法写入时钟配置" }
                    } catch (t: Throwable) {
                        // SharedPreferences updates its in-memory map even when commit returns false.
                        writeClockSnapshot(before, clockProjectRevision, clockProjectsMigrated)
                        throw t
                    }
                    broadcast
                }
                clockProjectRevision = revision
                clockProjectsMigrated = migrated
                val latest = getConfig()
                val merged = if (latest.customClock.enabled != previous.customClock.enabled) {
                    next.customClock.copy(enabled = latest.customClock.enabled &&
                        latest.customClock.presetId == next.customClock.presetId)
                } else next.customClock
                _configFlow.value = latest.copy(customClock = merged)
                if (edits.pending) {
                    publishingProject = false
                    flushPendingConfig()
                } else publishConfig(payload)
            } finally {
                publishingProject = false
                if (edits.pending) flushPendingConfig()
            }
        }
    }

    private fun writeClockSnapshot(json: String?, revision: String?, migrated: Boolean) = prefs.edit()
        .putString(KEY_CONFIG, json).putString(KEY_CLOCK_REVISION, revision)
        .putBoolean(KEY_CLOCK_MIGRATED, migrated).putLong(KEY_CLOCK_WRITE, SystemClock.elapsedRealtimeNanos())
        .commit()

    init {
        if (prefs.contains(KEY_STATUS)) prefs.edit().remove(KEY_STATUS).apply()
    }

    private val _statusFlow = MutableStateFlow(SystemUiStatus())
    val statusFlow: StateFlow<SystemUiStatus> = _statusFlow.asStateFlow()
    // MainScreen collects this flow only while its lifecycle is at least STARTED.
    internal val hasStatusObservers: Boolean get() = _statusFlow.subscriptionCount.value > 0

    private val _themeFlow = MutableStateFlow(readThemeFromDisk())
    val themeFlow: StateFlow<AppThemeConfig> = _themeFlow.asStateFlow()

    private val _autoCheckUpdateFlow = MutableStateFlow(prefs.getBoolean(KEY_AUTO_CHECK_UPDATE, true))
    val autoCheckUpdateFlow: StateFlow<Boolean> = _autoCheckUpdateFlow.asStateFlow()

    fun getThemeConfig(): AppThemeConfig = _themeFlow.value

    fun updateThemeConfig(transform: (AppThemeConfig) -> AppThemeConfig) {
        val updated = transform(_themeFlow.value)
        _themeFlow.value = updated
        prefs.edit().putString(KEY_THEME, updated.toJson()).apply()
    }

    fun setAutoCheckUpdate(enabled: Boolean) {
        _autoCheckUpdateFlow.value = enabled
        prefs.edit().putBoolean(KEY_AUTO_CHECK_UPDATE, enabled).apply()
    }

    fun getIgnoredUpdateVersion(): String = prefs.getString(KEY_IGNORED_UPDATE_VERSION, "").orEmpty()

    fun setIgnoredUpdateVersion(version: String) {
        prefs.edit().putString(KEY_IGNORED_UPDATE_VERSION, version).apply()
    }

    fun getConfig(): AppConfig = _configFlow.value

    fun updateLyric(transform: (LyricConfig) -> LyricConfig) {
        val current = getConfig()
        updateConfig(current.copy(lyric = transform(current.lyric)))
    }

    fun updateNotifGrid(transform: (NotifGridConfig) -> NotifGridConfig) {
        val current = getConfig()
        updateConfig(current.copy(notifGrid = transform(current.notifGrid)))
    }

    fun updateStatusIconGrid(transform: (StatusIconGridConfig) -> StatusIconGridConfig) {
        val current = getConfig()
        updateConfig(current.copy(statusIconGrid = transform(current.statusIconGrid)))
    }

    fun updateCombinedStatus(transform: (CombinedStatusConfig) -> CombinedStatusConfig) {
        val current = getConfig()
        updateConfig(current.copy(combinedStatus = transform(current.combinedStatus)))
    }

    fun updateStatusBarOrder(transform: (StatusBarOrderConfig) -> StatusBarOrderConfig) {
        val current = getConfig()
        updateConfig(current.copy(statusBarOrder = transform(current.statusBarOrder).normalized()))
    }

    fun updateCustomClock(transform: (CustomClockConfig) -> CustomClockConfig) {
        val current = getConfig()
        val updated = transform(current.customClock)
        if (updated === current.customClock) return
        updateConfig(current.copy(customClock = updated.normalized()))
    }

    /** Use the existing foreground, replace-pending queue without committing drag frames. */
    internal fun clockPreview(id: String) = ClockLivePreview(id, { getConfig().customClock }) { clock ->
        val current = getConfig()
        if (current.customClock.enabled && current.customClock.presetId == id) {
            flushPendingConfig()
            val status = getStatus()
            delivery.preview(current, clock, status.isSystemUiConnected && status.supportsClockPosition)
        }
    }

    fun updateStatusBarOrderAndClockSeconds(
        orderTransform: (StatusBarOrderConfig) -> StatusBarOrderConfig,
        showClockSeconds: Boolean
    ) {
        val current = getConfig()
        updateConfig(
            current.copy(
                statusBarOrder = orderTransform(current.statusBarOrder).normalized(),
                showClockSeconds = showClockSeconds
            )
        )
    }

    fun setShowClockSeconds(enabled: Boolean) {
        val current = getConfig()
        if (current.showClockSeconds == enabled) return
        updateConfig(current.copy(showClockSeconds = enabled))
    }

    /**
     * Pushes a transient status bar order straight to SystemUI without writing SharedPreferences,
     * so dragging moves icons live on the real status bar and can cleanly revert on cancellation.
     */
    fun previewStatusBarOrder(
        order: StatusBarOrderConfig,
        showClockSeconds: Boolean = getConfig().showClockSeconds
    ) {
        val current = getConfig()
        flushPendingConfig()
        delivery.publish(
            current.copy(
                statusBarOrder = order.normalized(),
                showClockSeconds = showClockSeconds
            ).toSystemUiJson()
        )
    }

    /** Ordinary settings updates share one write per sampling interval. Explicit saves always send. */
    private fun updateConfig(config: AppConfig) {
        val delay = edits.changed(getConfig(), config, SystemClock.uptimeMillis()) {
            _configFlow.value = config
            delivery.cancelPreview()
        } ?: return
        if (delay <= 0) flushPendingConfig() else main.postDelayed(flush, delay)
    }

    fun saveConfig(config: AppConfig) {
        _configFlow.value = config
        edits.force()
        flushPendingConfig()
    }

    internal fun flushPendingConfig(): Boolean {
        if (publishingProject || !edits.take(SystemClock.uptimeMillis())) return false
        main.removeCallbacks(flush)
        val config = getConfig()
        val json = config.toJson()
        prefs.edit().putString(KEY_CONFIG, json).apply()
        return publishConfig(if (config.customClock.savedStyles.isEmpty()) json else config.toSystemUiJson())
    }

    private fun publishConfig(json: String): Boolean {
        val id = delivery.nextId()
        val sent = delivery.publish(json, id)
        session.sent(id, sent, IpcDiagnostics.latest)
        _statusFlow.value = session.status
        return sent
    }

    private inline fun onMain(crossinline action: () -> Unit) {
        if (Looper.myLooper() === main.looper) action() else main.post { action() }
    }

    fun getStatus(): SystemUiStatus = _statusFlow.value

    fun saveStatus(status: SystemUiStatus) = onMain {
        session.report(status)
        _statusFlow.value = session.status
    }

    internal val systemUiRestart = SystemUiRestart(sendRequest = { requestId ->
        appContext.sendBroadcast(Intent(IpcContract.ACTION_PING_SYSTEMUI).apply {
            setPackage(IpcContract.SYSTEMUI_PACKAGE)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            putExtra(IpcContract.KEY_RESTART_REQUEST, requestId)
        })
    })

    init { clockProjects.reconcileOnStartup() }

    fun pingSystemUi() = onMain {
        val id = delivery.nextId()
        session.begin(id, System.currentTimeMillis())
        _statusFlow.value = session.status
        val intent = Intent(IpcContract.ACTION_PING_SYSTEMUI).apply {
            setPackage(IpcContract.SYSTEMUI_PACKAGE)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            putExtra(IpcContract.KEY_PROBE_ID, id)
        }
        try {
            appContext.sendBroadcast(intent)
            main.postDelayed({
                session.timeout(id)
                _statusFlow.value = session.status
            }, 4_000L)
        } catch (t: Throwable) {
            session.timeout(id, IpcDiagnostics.record("SystemUI 探测失败", t))
            _statusFlow.value = session.status
        }
    }

    fun rematchCurrentTrackLyric(): Boolean =
        sendLyricCommand(IpcContract.ACTION_REMATCH_LYRIC, "重匹请求未发出")

    fun sendTestLyricToStatusBar(songIndex: Int, track: TimedLyricTrack): Boolean =
        sendLyricCommand(IpcContract.ACTION_TEST_LYRIC, "歌词测试未发出") {
            putExtra(IpcContract.EXTRA_SONG_INDEX, songIndex)
            putExtra(IpcContract.EXTRA_TRACK_JSON, track.toJson())
        }

    fun stopTestLyricOnStatusBar(): Boolean =
        sendLyricCommand(IpcContract.ACTION_STOP_TEST, "停止测试请求未发出")

    private inline fun sendLyricCommand(
        action: String, stage: String, extras: Intent.() -> Unit = {}
    ): Boolean = try {
        // Send a just-enabled lyric setting before its first test or rematch request.
        flushPendingConfig()
        appContext.sendBroadcast(Intent(action).setPackage(IpcContract.SYSTEMUI_PACKAGE).apply(extras))
        true
    } catch (t: Throwable) {
        IpcDiagnostics.record(stage, t)
        false
    }

    private fun readConfigFromDisk(): AppConfig =
        AppConfig.fromJson(prefs.getString(KEY_CONFIG, null))

    private fun readThemeFromDisk(): AppThemeConfig =
        AppThemeConfig.fromJson(prefs.getString(KEY_THEME, null))

    companion object {
        private const val PREFS_NAME = "hyper_status_lyric_prefs"
        private const val KEY_CONFIG = "lyric_config_json"
        private const val KEY_CLOCK_MIGRATED = "clock_projects_migrated"
        private const val KEY_CLOCK_REVISION = "clock_project_revision"
        private const val KEY_CLOCK_WRITE = "clock_write_attempt"
        private const val KEY_STATUS = "systemui_status_json"
        private const val KEY_THEME = "app_theme_config_json"
        private const val KEY_AUTO_CHECK_UPDATE = "auto_check_github_update"
        private const val KEY_IGNORED_UPDATE_VERSION = "ignored_update_version"

        @Volatile
        private var instance: ConfigRepository? = null

        fun getInstance(context: Context): ConfigRepository =
            instance ?: synchronized(this) {
                instance ?: ConfigRepository(context.applicationContext).also { instance = it }
            }
    }
}
