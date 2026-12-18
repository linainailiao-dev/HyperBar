package com.hyperlyric.status.common.config

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import com.hyperlyric.status.common.ipc.IpcContract
import com.hyperlyric.status.common.ipc.SystemUiStatus
import com.hyperlyric.status.common.systemui.SystemUiRestart
import com.hyperlyric.status.home.theme.AppThemeConfig
import com.hyperlyric.status.combinedstatus.model.CombinedStatusConfig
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
        saveConfig(current.copy(lyric = transform(current.lyric)))
    }

    fun updateNotifGrid(transform: (NotifGridConfig) -> NotifGridConfig) {
        val current = getConfig()
        saveConfig(current.copy(notifGrid = transform(current.notifGrid)))
    }

    fun updateStatusIconGrid(transform: (StatusIconGridConfig) -> StatusIconGridConfig) {
        val current = getConfig()
        saveConfig(current.copy(statusIconGrid = transform(current.statusIconGrid)))
    }

    fun updateCombinedStatus(transform: (CombinedStatusConfig) -> CombinedStatusConfig) {
        val current = getConfig()
        saveConfig(current.copy(combinedStatus = transform(current.combinedStatus)))
    }

    fun updateStatusBarOrder(transform: (StatusBarOrderConfig) -> StatusBarOrderConfig) {
        val current = getConfig()
        saveConfig(current.copy(statusBarOrder = transform(current.statusBarOrder).normalized()))
    }

    fun updateStatusBarOrderAndClockSeconds(
        orderTransform: (StatusBarOrderConfig) -> StatusBarOrderConfig,
        showClockSeconds: Boolean
    ) {
        val current = getConfig()
        saveConfig(
            current.copy(
                statusBarOrder = orderTransform(current.statusBarOrder).normalized(),
                showClockSeconds = showClockSeconds
            )
        )
    }

    fun setShowClockSeconds(enabled: Boolean) {
        val current = getConfig()
        if (current.showClockSeconds == enabled) return
        saveConfig(current.copy(showClockSeconds = enabled))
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
        broadcastConfigToSystemUi(
            current.copy(
                statusBarOrder = order.normalized(),
                showClockSeconds = showClockSeconds
            ).toJson()
        )
    }

    fun saveConfig(config: AppConfig) {
        _configFlow.value = config
        val json = config.toJson()
        prefs.edit().putString(KEY_CONFIG, json).apply()
        broadcastConfigToSystemUi(json)
    }

    fun getStatus(): SystemUiStatus = _statusFlow.value

    fun saveStatus(status: SystemUiStatus) {
        _statusFlow.value = status
    }

    internal val systemUiRestart = SystemUiRestart(sendRequest = { requestId ->
        appContext.sendBroadcast(Intent(IpcContract.ACTION_PING_SYSTEMUI).apply {
            setPackage(IpcContract.SYSTEMUI_PACKAGE)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            putExtra(IpcContract.KEY_RESTART_REQUEST, requestId)
        })
    })

    fun pingSystemUi() {
        val intent = Intent(IpcContract.ACTION_PING_SYSTEMUI).apply {
            setPackage(IpcContract.SYSTEMUI_PACKAGE)
        }
        try {
            appContext.sendBroadcast(intent)
        } catch (_: Throwable) {
        }
    }

    fun rematchCurrentTrackLyric() {
        val intent = Intent(IpcContract.ACTION_REMATCH_LYRIC).apply {
            setPackage(IpcContract.SYSTEMUI_PACKAGE)
        }
        try {
            appContext.sendBroadcast(intent)
        } catch (_: Throwable) {
        }
    }

    fun sendTestLyricToStatusBar(songIndex: Int, track: TimedLyricTrack? = null) {
        val intent = Intent(IpcContract.ACTION_TEST_LYRIC).apply {
            setPackage(IpcContract.SYSTEMUI_PACKAGE)
            putExtra(IpcContract.EXTRA_SONG_INDEX, songIndex)
            if (track != null) {
                putExtra(IpcContract.EXTRA_TRACK_JSON, track.toJson())
            }
        }
        try {
            appContext.sendBroadcast(intent)
        } catch (_: Throwable) {
        }
    }

    fun stopTestLyricOnStatusBar() {
        val intent = Intent(IpcContract.ACTION_STOP_TEST).apply {
            setPackage(IpcContract.SYSTEMUI_PACKAGE)
        }
        try {
            appContext.sendBroadcast(intent)
        } catch (_: Throwable) {
        }
    }

    private fun broadcastConfigToSystemUi(configJson: String) {
        val intent = Intent(IpcContract.ACTION_CONFIG_CHANGED).apply {
            setPackage(IpcContract.SYSTEMUI_PACKAGE)
            // Keep preview and committed config broadcasts on the same low-latency foreground queue
            // and coalesce rapid drag swaps so SystemUI never replays a stale backlog.
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND or Intent.FLAG_RECEIVER_REPLACE_PENDING)
            putExtra(IpcContract.KEY_CONFIG_JSON, configJson)
        }
        try {
            appContext.sendBroadcast(intent)
        } catch (_: Throwable) {
        }
    }

    private fun readConfigFromDisk(): AppConfig =
        AppConfig.fromJson(prefs.getString(KEY_CONFIG, null))

    private fun readThemeFromDisk(): AppThemeConfig =
        AppThemeConfig.fromJson(prefs.getString(KEY_THEME, null))

    companion object {
        private const val PREFS_NAME = "hyper_status_lyric_prefs"
        private const val KEY_CONFIG = "lyric_config_json"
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
