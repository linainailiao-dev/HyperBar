package com.hyperlyric.status.home

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hyperlyric.status.BuildConfig
import com.hyperlyric.status.common.config.ConfigRepository
import com.hyperlyric.status.common.systemui.RestartState
import com.hyperlyric.status.home.update.ReleaseUpdateInfo
import com.hyperlyric.status.home.update.UpdateCheckResult
import com.hyperlyric.status.home.update.UpdateChecker
import com.hyperlyric.status.combinedstatus.ui.CombinedStatusScreen
import com.hyperlyric.status.customclock.ui.CustomClockScreen
import com.hyperlyric.status.lyric.ui.LyricSettingsScreen
import com.hyperlyric.status.notifgrid.ui.NotifGridSettingsScreen
import com.hyperlyric.status.statusbarorder.ui.StatusBarOrderScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class RootTab(val label: String) {
    HOME("主页"),
    SETTINGS("设置")
}

private enum class DetailPage {
    NONE,
    LYRICS,
    NOTIF_GRID,
    COMBINED_STATUS,
    STATUS_BAR_ORDER,
    CUSTOM_CLOCK
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(configRepository: ConfigRepository, onDarkCanvasChanged: (Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val config by configRepository.configFlow.collectAsStateWithLifecycle()
    val status by configRepository.statusFlow.collectAsStateWithLifecycle()
    val themeConfig by configRepository.themeFlow.collectAsStateWithLifecycle()
    val autoCheckUpdate by configRepository.autoCheckUpdateFlow.collectAsStateWithLifecycle()

    val restart = configRepository.systemUiRestart
    val restartState by restart.state.collectAsStateWithLifecycle()
    var confirmRestart by remember { mutableStateOf(false) }
    if (confirmRestart || restartState != RestartState.IDLE) {
        RestartSystemUiDialog(restart, restartState) { confirmRestart = false }
    }

    var selectedTab by remember { mutableStateOf(RootTab.HOME) }
    var detailPage by rememberSaveable { mutableStateOf(DetailPage.NONE) }
    var isTestingRealStatusBar by remember { mutableStateOf(false) }

    // GitHub update check state
    var pendingUpdateDialog by remember { mutableStateOf<ReleaseUpdateInfo?>(null) }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    var updateStatusMessage by remember { mutableStateOf("当前版本 v${BuildConfig.VERSION_NAME} · 点击检测 GitHub 最新版") }

    fun triggerUpdateCheck(manual: Boolean) {
        if (isCheckingUpdate) return
        scope.launch {
            isCheckingUpdate = true
            if (manual) updateStatusMessage = "正在连接 GitHub 检测新版本..."
            when (val res = UpdateChecker.checkLatestRelease(BuildConfig.VERSION_NAME)) {
                is UpdateCheckResult.UpdateAvailable -> {
                    val info = res.info
                    updateStatusMessage = "发现新版本 v${info.versionName}（当前 v${BuildConfig.VERSION_NAME}）"
                    val ignored = configRepository.getIgnoredUpdateVersion()
                    if (manual || ignored != info.versionName) {
                        pendingUpdateDialog = info
                    }
                }
                is UpdateCheckResult.UpToDate -> {
                    updateStatusMessage = "已是最新版本（v${res.currentVersion}）"
                }
                is UpdateCheckResult.Error -> {
                    if (manual) {
                        updateStatusMessage = "检测失败：${res.message}"
                    }
                }
            }
            isCheckingUpdate = false
        }
    }

    // Silent background GitHub release check once on app startup
    LaunchedEffect(Unit) {
        if (autoCheckUpdate) {
            delay(500L)
            triggerUpdateCheck(manual = false)
        }
    }

    pendingUpdateDialog?.let { info ->
        UpdateAvailableDialog(
            info = info,
            onDownloadApk = {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.apkDownloadUrl)))
                } catch (_: Throwable) {
                }
                pendingUpdateDialog = null
            },
            onOpenReleasePage = {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.releasePageUrl)))
                } catch (_: Throwable) {
                }
                pendingUpdateDialog = null
            },
            onIgnoreVersion = {
                configRepository.setIgnoredUpdateVersion(info.versionName)
                pendingUpdateDialog = null
            },
            onDismiss = { pendingUpdateDialog = null }
        )
    }

    BackHandler(enabled = detailPage != DetailPage.NONE || selectedTab != RootTab.HOME) {
        if (detailPage != DetailPage.NONE) {
            detailPage = DetailPage.NONE
        } else {
            selectedTab = RootTab.HOME
        }
    }

    when (detailPage) {
        DetailPage.LYRICS -> LyricSettingsScreen(
            config = config.lyric,
            status = status,
            onUpdate = configRepository::updateLyric,
            onRefresh = configRepository::pingSystemUi,
            onRematch = configRepository::rematchCurrentTrackLyric,
            onStartTest = configRepository::sendTestLyricToStatusBar,
            onStopTest = configRepository::stopTestLyricOnStatusBar,
            isTestingRealStatusBar = isTestingRealStatusBar,
            onTestingChanged = { isTestingRealStatusBar = it },
            onBack = { detailPage = DetailPage.NONE }
        )

        DetailPage.NOTIF_GRID -> NotifGridSettingsScreen(
            grid = config.notifGrid,
            statusGrid = config.statusIconGrid,
            coexistWithLyrics = !config.lyric.hideNotificationIcons,
            status = status,
            onUpdate = configRepository::updateNotifGrid,
            onUpdateStatusGrid = configRepository::updateStatusIconGrid,
            onRefresh = configRepository::pingSystemUi,
            onCoexistChange = { coexist ->
                configRepository.updateLyric { it.copy(hideNotificationIcons = !coexist) }
            },
            onBack = { detailPage = DetailPage.NONE }
        )

        DetailPage.COMBINED_STATUS -> CombinedStatusScreen(
            config = config.combinedStatus,
            summary = status.combinedStatusInfo.takeIf { status.connected }.orEmpty(),
            networkLabelMapping = config.statusBarOrder.activeNetworkLabelMapping,
            onUpdate = configRepository::updateCombinedStatus,
            onBack = { detailPage = DetailPage.NONE }
        )

        DetailPage.STATUS_BAR_ORDER -> StatusBarOrderScreen(
            config = config.statusBarOrder,
            showClockSeconds = config.showClockSeconds,
            customClockEnabled = config.customClock.enabled,
            combinedEnabled = config.combinedStatus.enabled,
            combinedStyle = config.combinedStatus.style,
            connected = status.connected,
            onPreview = configRepository::previewStatusBarOrder,
            onUpdate = configRepository::updateStatusBarOrder,
            onSaveClockSettings = configRepository::updateStatusBarOrderAndClockSeconds,
            onBack = { detailPage = DetailPage.NONE }
        )

        DetailPage.CUSTOM_CLOCK -> CustomClockScreen(
            config = config.customClock,
            repository = configRepository,
            onFullscreenChanged = onDarkCanvasChanged,
            onBack = { detailPage = DetailPage.NONE }
        )

        DetailPage.NONE -> {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                topBar = {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.background,
                            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer
                        ),
                        title = {
                            Column {
                                Text(
                                    text = if (selectedTab == RootTab.HOME) "HyperBar" else "设置",
                                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                                Text(
                                    text = if (selectedTab == RootTab.HOME) {
                                        "HyperOS 4 状态栏增强 · 仅勾系统界面"
                                    } else {
                                        "外观配色 · 开源库 · 致谢与关于"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        actions = {
                            if (selectedTab == RootTab.HOME) {
                                FilledTonalIconButton(
                                    onClick = { confirmRestart = true },
                                    enabled = restartState == RestartState.IDLE,
                                    modifier = Modifier.padding(end = 8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = "重启系统界面"
                                    )
                                }
                            }
                        }
                    )
                },
                bottomBar = {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer
                    ) {
                        NavigationBarItem(
                            selected = selectedTab == RootTab.HOME,
                            onClick = { selectedTab = RootTab.HOME },
                            icon = {
                                Icon(
                                    imageVector = if (selectedTab == RootTab.HOME) Icons.Rounded.Home else Icons.Outlined.Home,
                                    contentDescription = RootTab.HOME.label
                                )
                            },
                            label = { Text(RootTab.HOME.label) }
                        )
                        NavigationBarItem(
                            selected = selectedTab == RootTab.SETTINGS,
                            onClick = { selectedTab = RootTab.SETTINGS },
                            icon = {
                                Icon(
                                    imageVector = if (selectedTab == RootTab.SETTINGS) Icons.Rounded.Settings else Icons.Outlined.Settings,
                                    contentDescription = RootTab.SETTINGS.label
                                )
                            },
                            label = { Text(RootTab.SETTINGS.label) }
                        )
                    }
                }
            ) { innerPadding ->
                when (selectedTab) {
                    RootTab.HOME -> HomeHubContent(
                        config = config,
                        status = status,
                        configRepository = configRepository,
                        contentPadding = innerPadding,
                        onOpenLyrics = { detailPage = DetailPage.LYRICS },
                        onOpenNotifGrid = { detailPage = DetailPage.NOTIF_GRID },
                        onOpenCombinedStatus = { detailPage = DetailPage.COMBINED_STATUS },
                        onOpenStatusBarOrder = { detailPage = DetailPage.STATUS_BAR_ORDER },
                        onOpenCustomClock = { detailPage = DetailPage.CUSTOM_CLOCK }
                    )

                    RootTab.SETTINGS -> SettingsScreen(
                        themeConfig = themeConfig,
                        autoCheckUpdate = autoCheckUpdate,
                        isCheckingUpdate = isCheckingUpdate,
                        updateStatusMessage = updateStatusMessage,
                        onCheckUpdateClick = { triggerUpdateCheck(manual = true) },
                        configRepository = configRepository,
                        contentPadding = innerPadding
                    )
                }
            }
        }
    }
}
