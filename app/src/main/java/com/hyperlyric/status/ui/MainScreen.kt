package com.hyperlyric.status.ui

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hyperlyric.status.BuildConfig
import com.hyperlyric.status.ModuleStatus
import com.hyperlyric.status.data.ConfigRepository
import com.hyperlyric.status.data.DemoTracks
import com.hyperlyric.status.data.ReleaseUpdateInfo
import com.hyperlyric.status.data.RestartState
import com.hyperlyric.status.data.SystemUiRestart
import com.hyperlyric.status.data.UpdateCheckResult
import com.hyperlyric.status.data.UpdateChecker
import com.hyperlyric.status.model.AnimationMode
import com.hyperlyric.status.model.IslandAvoidanceMode
import com.hyperlyric.status.model.LeftIslandClickAction
import com.hyperlyric.status.model.LeftIslandStyle
import com.hyperlyric.status.model.LyricConfig
import com.hyperlyric.status.model.SystemUiStatus
import com.hyperlyric.status.ui.view.BilingualLyricView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
private fun RestartSystemUiDialog(restart: SystemUiRestart, state: RestartState, closePrompt: () -> Unit) {
    val busy = state == RestartState.REQUESTING || state == RestartState.RECONNECTING ||
        state == RestartState.ROOT_RUNNING
    val confirm = state == RestartState.IDLE || state == RestartState.OFFER_ROOT
    val (title, message) = when (state) {
        RestartState.IDLE -> "重启系统界面？" to "状态栏和导航栏会短暂消失，不会重启手机。"
        RestartState.REQUESTING -> "正在连接系统界面" to "等待 HyperBar 模块响应…"
        RestartState.RECONNECTING -> "正在重启系统界面" to "等待新的系统界面进程连接…"
        RestartState.OFFER_ROOT -> "改用 Root 重启？" to
            "系统界面未响应，可能仍在运行旧版模块。可授权 HyperBar 使用 Root 重启系统界面，也可以取消后手动重启手机。"
        RestartState.ROOT_RUNNING -> "正在通过 Root 重启" to "请确认授权，等待状态栏恢复。"
        RestartState.SUCCESS -> "系统界面已重启" to "已检测到新的系统界面进程。"
        RestartState.UNCONFIRMED -> "未能确认重启结果" to "请先检查状态栏是否恢复，以及模块作用域是否勾选了系统界面。"
        RestartState.ROOT_FAILED -> "Root 重启失败" to "请检查 Root 授权，或手动重启手机。"
    }
    val close = { closePrompt(); restart.dismiss() }
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        icon = { Icon(Icons.Rounded.Refresh, contentDescription = null) },
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            if (busy) {
                androidx.compose.material3.CircularProgressIndicator(modifier = Modifier.size(24.dp))
            } else {
                TextButton(onClick = {
                    when (state) {
                        RestartState.IDLE -> { restart.start(); closePrompt() }
                        RestartState.OFFER_ROOT -> restart.confirmRoot()
                        else -> close()
                    }
                }) {
                    Text(when (state) {
                        RestartState.IDLE -> "重启"
                        RestartState.OFFER_ROOT -> "使用 Root 重启"
                        else -> "知道了"
                    })
                }
            }
        },
        dismissButton = {
            if (confirm) TextButton(onClick = close) { Text("取消") }
        }
    )
}

private enum class RootTab(val label: String) {
    HOME("主页"),
    SETTINGS("设置")
}

private enum class DetailPage {
    NONE,
    LYRICS,
    NOTIF_GRID
}

private enum class PreviewWallpaper(val label: String, val darkText: Boolean) {
    DARK("深色壁纸", false),
    LIGHT("浅色反色", true),
    CRIMSON("音乐深红", false)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(configRepository: ConfigRepository) {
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
    var detailPage by remember { mutableStateOf(DetailPage.NONE) }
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
            config = config,
            status = status,
            configRepository = configRepository,
            isTestingRealStatusBar = isTestingRealStatusBar,
            onTestingChanged = { isTestingRealStatusBar = it },
            onBack = { detailPage = DetailPage.NONE }
        )

        DetailPage.NOTIF_GRID -> NotifGridSettingsScreen(
            config = config,
            status = status,
            configRepository = configRepository,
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
                        onOpenNotifGrid = { detailPage = DetailPage.NOTIF_GRID }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HomeHubContent(
    config: LyricConfig,
    status: SystemUiStatus,
    configRepository: ConfigRepository,
    contentPadding: PaddingValues,
    onOpenLyrics: () -> Unit,
    onOpenNotifGrid: () -> Unit
) {
    val active = status.connected && status.statusBarBound
    val selfHooked = remember { ModuleStatus.isSelfHooked() }
    val statusContainer = if (active) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.errorContainer
    }
    val onStatusContainer = if (active) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onErrorContainer
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 20.dp
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. MD3 Tonal Hero Activation Status Card
        item {
            Card(
                shape = RoundedCornerShape(26.dp),
                colors = CardDefaults.cardColors(containerColor = statusContainer)
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(onStatusContainer.copy(alpha = 0.12f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (active) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                                contentDescription = null,
                                tint = onStatusContainer,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (active) "已激活 · SystemUI (PID ${status.systemUiPid})" else "未检测到 SystemUI 心跳",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = onStatusContainer
                            )
                            Text(
                                text = if (active) {
                                    val lyricState = if (config.enabled) "双语歌词开启" else "双语歌词关闭"
                                    val gridState = if (config.notifGrid.enabled) "通知四宫格开启" else "通知四宫格关闭"
                                    "$lyricState · $gridState"
                                } else if (selfHooked) {
                                    "请确认作用域勾选了「系统界面 (com.android.systemui)」并重启系统界面"
                                } else {
                                    "请在 JingMatrix/Vector 或 LSPosed 中启用 HyperBar，作用域仅勾选「系统界面」"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = onStatusContainer.copy(alpha = 0.85f)
                            )
                        }
                    }

                    if (active) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            HookBadge("状态栏挂载", status.statusBarBound)
                            HookBadge("MiuiClock", status.clockHooked)
                            HookBadge("明暗反色", status.darkHooked)
                            HookBadge("超级岛监听", status.islandHooked)
                            HookBadge("通知四宫格", status.notifGridHooked)
                            HookBadge("通知歌词", status.notifHooked)
                            HookBadge("MediaSession", status.mediaHooked)
                        }
                        if (status.frameworkInfo.isNotBlank()) {
                            Text(
                                text = "运行框架：${status.frameworkInfo}",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = onStatusContainer.copy(alpha = 0.92f)
                            )
                        }
                        if (status.islandDebugInfo.isNotBlank()) {
                            Text(
                                text = "超级岛实时状态：${status.islandDebugInfo}",
                                style = MaterialTheme.typography.bodySmall,
                                color = onStatusContainer.copy(alpha = 0.88f)
                            )
                        }
                        if (status.widthDebugInfo.isNotBlank()) {
                            Text(
                                text = "歌词宽度诊断：${status.widthDebugInfo}",
                                style = MaterialTheme.typography.bodySmall,
                                color = onStatusContainer.copy(alpha = 0.88f)
                            )
                        }
                    }

                    if (status.lastError.isNotBlank()) {
                        Text(
                            text = "最近诊断日志：${status.lastError}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }

        // 2. MD3 Feature Grid List Box (功能宫格列表框)
        item {
            SectionCard(title = "功能宫格", badge = "独立模块 · 点击配置") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    FeatureGridTile(
                        modifier = Modifier.weight(1f),
                        title = "状态栏双语歌词",
                        subtitle = "时钟位双语 · 12种动效\n逐字卡拉OK与对轴",
                        enabledContainer = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                        accentColor = MaterialTheme.colorScheme.primary,
                        enabled = config.enabled,
                        liveHint = if (config.enabled) {
                            status.currentTrackTitle.ifBlank {
                                if (config.leftIsland.enabled) "左置超级岛模式" else status.activeSource.ifBlank { "待机中" }
                            }
                        } else {
                            "已关闭"
                        },
                        iconContent = { LyricFeatureIcon(MaterialTheme.colorScheme.primary) },
                        onToggle = { enabled ->
                            configRepository.updateConfig { it.copy(enabled = enabled) }
                        },
                        onClick = onOpenLyrics
                    )

                    FeatureGridTile(
                        modifier = Modifier.weight(1f),
                        title = "通知四宫格",
                        subtitle = "四个一组 2×2 折叠\n大幅省空间 · 超级岛适配",
                        enabledContainer = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.72f),
                        accentColor = MaterialTheme.colorScheme.tertiary,
                        enabled = config.notifGrid.enabled,
                        liveHint = if (config.notifGrid.enabled) {
                            config.notifGrid.mode.label
                        } else {
                            "已关闭"
                        },
                        iconContent = { NotifGridFeatureIcon() },
                        onToggle = { enabled ->
                            configRepository.updateConfig {
                                it.copy(notifGrid = it.notifGrid.copy(enabled = enabled))
                            }
                        },
                        onClick = onOpenNotifGrid
                    )
                }

                if (active && (status.currentMainLine.isNotBlank() || status.notifGridDebugInfo.isNotBlank())) {
                    Spacer(Modifier.height(12.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (config.enabled && status.currentMainLine.isNotBlank()) {
                                Text(
                                    text = "歌词：${status.currentMainLine}",
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (status.notifGridDebugInfo.isNotBlank()) {
                                Text(
                                    text = "通知四宫格：${status.notifGridDebugInfo}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. Coexistence Quick Setting Card
        item {
            SectionCard(title = "模块联动", badge = "可选") {
                ConfigSwitchRow(
                    title = "歌词与通知四宫格同屏共存",
                    subtitle = "关闭「放歌词时隐藏左侧通知图标」，把通知折成 2×2 宫格紧贴歌词右侧并排显示",
                    checked = !config.hideNotificationIcons,
                    onCheckedChange = { coexist ->
                        configRepository.updateConfig { it.copy(hideNotificationIcons = !coexist) }
                    }
                )
            }
        }
    }
}

@Composable
private fun FeatureGridTile(
    modifier: Modifier = Modifier,
    title: String,
    subtitle: String,
    enabledContainer: Color,
    accentColor: Color,
    enabled: Boolean,
    liveHint: String,
    iconContent: @Composable () -> Unit,
    onToggle: (Boolean) -> Unit,
    onClick: () -> Unit
) {
    val borderColor = if (enabled) {
        accentColor.copy(alpha = 0.42f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
    }
    val bgColor = if (enabled) enabledContainer else MaterialTheme.colorScheme.surfaceContainer

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(22.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(22.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.85f)),
                    contentAlignment = Alignment.Center
                ) {
                    iconContent()
                }
                Md3Switch(checked = enabled, onCheckedChange = onToggle)
            }

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    maxLines = 2
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = if (enabled) {
                        MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.78f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    },
                    shape = RoundedCornerShape(99.dp),
                    modifier = Modifier.weight(1f, fill = false)
                ) {
                    Text(
                        text = liveHint,
                        color = if (enabled) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = "进入设置",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun LyricFeatureIcon(primaryColor: Color) {
    Canvas(modifier = Modifier.size(22.dp)) {
        val w = size.width
        val h = size.height
        drawRoundRect(
            color = primaryColor,
            topLeft = Offset(0f, h * 0.20f),
            size = Size(w * 0.62f, h * 0.22f),
            cornerRadius = CornerRadius(h * 0.11f, h * 0.11f)
        )
        drawRoundRect(
            color = primaryColor.copy(alpha = 0.35f),
            topLeft = Offset(w * 0.68f, h * 0.20f),
            size = Size(w * 0.32f, h * 0.22f),
            cornerRadius = CornerRadius(h * 0.11f, h * 0.11f)
        )
        drawRoundRect(
            color = primaryColor.copy(alpha = 0.72f),
            topLeft = Offset(0f, h * 0.58f),
            size = Size(w * 0.78f, h * 0.18f),
            cornerRadius = CornerRadius(h * 0.09f, h * 0.09f)
        )
    }
}

@Composable
private fun NotifGridFeatureIcon() {
    Canvas(modifier = Modifier.size(22.dp)) {
        val gap = size.width * 0.14f
        val cell = (size.width - gap) / 2f
        val r = CornerRadius(cell * 0.30f, cell * 0.30f)
        drawRoundRect(Color(0xFF07C160), Offset(0f, 0f), Size(cell, cell), r)
        drawRoundRect(Color(0xFF12B7F5), Offset(cell + gap, 0f), Size(cell, cell), r)
        drawRoundRect(Color(0xFFFF6B35), Offset(0f, cell + gap), Size(cell, cell), r)
        drawRoundRect(Color(0xFFFB7299), Offset(cell + gap, cell + gap), Size(cell, cell), r)
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun LyricSettingsScreen(
    config: LyricConfig,
    status: SystemUiStatus,
    configRepository: ConfigRepository,
    isTestingRealStatusBar: Boolean,
    onTestingChanged: (Boolean) -> Unit,
    onBack: () -> Unit
) {
    // Interactive in-app preview state
    var previewSongIndex by remember { mutableIntStateOf(0) }
    var previewLineIndex by remember { mutableIntStateOf(0) }
    var previewPlaying by remember { mutableStateOf(true) }
    var previewWallpaper by remember { mutableStateOf(PreviewWallpaper.DARK) }
    var previewIsland by remember { mutableStateOf(false) }
    var previewKaraokeProgress by remember { mutableFloatStateOf(0f) }
    var previewCharProgress by remember { mutableFloatStateOf(-1f) }

    val activeTrack = DemoTracks.tracks[previewSongIndex]
    val activeLine = activeTrack.lines[previewLineIndex % activeTrack.lines.size]

    // Drive smooth in-app preview ticker matching real word-level singing progress
    LaunchedEffect(previewSongIndex, previewLineIndex, previewPlaying) {
        if (!previewPlaying) return@LaunchedEffect
        val lineDur = activeLine.durationMs.coerceAtLeast(1800L)
        val startMs = System.currentTimeMillis()
        while (previewPlaying) {
            val elapsed = System.currentTimeMillis() - startMs
            val simPos = activeLine.timeMs + elapsed
            val sample = activeTrack.computeLineProgress(previewLineIndex % activeTrack.lines.size, simPos)
            previewKaraokeProgress = sample.ratio
            previewCharProgress = sample.charProgress
            if (elapsed >= lineDur) {
                previewLineIndex = (previewLineIndex + 1) % activeTrack.lines.size
                break
            }
            delay(40L)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回主页"
                        )
                    }
                },
                title = {
                    Column {
                        Text(
                            text = "状态栏双语歌词",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                        )
                        Text(
                            text = "时钟位双语对照 · 多源融合",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = {
                        configRepository.updateConfig { old -> LyricConfig(notifGrid = old.notifGrid) }
                    }) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "恢复默认歌词配置",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Md3Switch(
                        checked = config.enabled,
                        onCheckedChange = { enabled ->
                            configRepository.updateConfig { it.copy(enabled = enabled) }
                        },
                        modifier = Modifier.padding(end = 12.dp)
                    )
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Live SystemUI Hook Diagnostics & Real Status Bar Test
            item {
                ActivationStatusCard(
                    status = status,
                    isTestingRealStatusBar = isTestingRealStatusBar,
                    onRefresh = { configRepository.pingSystemUi() },
                    onRematchLyric = { configRepository.rematchCurrentTrackLyric() },
                    onToggleRealTest = {
                        if (isTestingRealStatusBar) {
                            configRepository.stopTestLyricOnStatusBar()
                            onTestingChanged(false)
                        } else {
                            configRepository.sendTestLyricToStatusBar(previewSongIndex, activeTrack)
                            onTestingChanged(true)
                        }
                    }
                )
            }

            // 2. Native BilingualLyricView Interactive Status Bar Preview
            item {
                InteractiveStatusBarPreviewCard(
                    config = config,
                    songIndex = previewSongIndex,
                    lineIndex = previewLineIndex,
                    playing = previewPlaying,
                    karaokeProgress = previewKaraokeProgress,
                    charProgress = previewCharProgress,
                    wallpaper = previewWallpaper,
                    islandShowing = previewIsland,
                    onSelectSong = { idx ->
                        previewSongIndex = idx
                        previewLineIndex = 0
                        if (isTestingRealStatusBar) {
                            configRepository.sendTestLyricToStatusBar(idx, DemoTracks.tracks[idx])
                        }
                    },
                    onSelectWallpaper = { previewWallpaper = it },
                    onToggleIsland = { previewIsland = !previewIsland },
                    onPrevLine = {
                        val size = activeTrack.lines.size
                        previewLineIndex = (previewLineIndex - 1 + size) % size
                    },
                    onTogglePlay = { previewPlaying = !previewPlaying },
                    onNextLine = {
                        previewLineIndex = (previewLineIndex + 1) % activeTrack.lines.size
                    }
                )
            }

            // 2.5 Left Super Island Lyric Capsule Mode (超级岛联动)
            item {
                val li = config.leftIsland
                SectionCard(title = "左置超级岛歌词模式", badge = "超级岛联动") {
                    ConfigSwitchRow(
                        title = "开启左置超级岛歌词胶囊",
                        subtitle = "在左侧时钟位呈现 HyperOS 4 超级岛黑底胶囊，内部跑双语逐字歌词，默认点击打开音乐 App",
                        checked = li.enabled,
                        onCheckedChange = { enabled ->
                            configRepository.updateConfig { it.copy(leftIsland = it.leftIsland.copy(enabled = enabled)) }
                        }
                    )
                    AnimatedVisibility(visible = li.enabled) {
                        Column(modifier = Modifier.padding(top = 8.dp)) {
                            HorizontalDivider(
                                modifier = Modifier.padding(bottom = 10.dp),
                                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                            )
                            Text(
                                text = "胶囊外观风格",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(6.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                LeftIslandStyle.entries.forEach { st ->
                                    FilterChip(
                                        selected = li.style == st,
                                        onClick = {
                                            configRepository.updateConfig {
                                                it.copy(leftIsland = it.leftIsland.copy(style = st))
                                            }
                                        },
                                        label = { Text(st.label, fontSize = 12.sp) }
                                    )
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = "点击胶囊交互",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(6.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                LeftIslandClickAction.entries.forEach { act ->
                                    FilterChip(
                                        selected = li.clickAction == act,
                                        onClick = {
                                            configRepository.updateConfig {
                                                it.copy(leftIsland = it.leftIsland.copy(clickAction = act))
                                            }
                                        },
                                        label = { Text(act.label, fontSize = 12.sp) }
                                    )
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            ConfigSwitchRow(
                                title = "接管并隐藏居中原生音乐超级岛",
                                subtitle = "精准隐藏居中重复的音乐岛，外卖 / 计时器 / 打车等其他 App 超级岛照常弹出并自动避让",
                                checked = li.takeoverNativeMusicIsland,
                                onCheckedChange = { c ->
                                    configRepository.updateConfig {
                                        it.copy(leftIsland = it.leftIsland.copy(takeoverNativeMusicIsland = c))
                                    }
                                }
                            )
                            ConfigSwitchRow(
                                title = "胶囊左侧显示实时专辑封面",
                                subtitle = "自动提取播放器封面缩略图与主题取色（无封面时自动回退应用图标）",
                                checked = li.showAlbumCover,
                                onCheckedChange = { c ->
                                    configRepository.updateConfig {
                                        it.copy(leftIsland = it.leftIsland.copy(showAlbumCover = c))
                                    }
                                }
                            )
                            if (li.showAlbumCover) {
                                ConfigSwitchRow(
                                    title = "封面使用圆角方形（默认旋转黑胶）",
                                    subtitle = "开启贴近 HyperOS 4 原生音乐岛封面比例，关闭则播放时慢速旋转",
                                    checked = li.squareAlbumCover,
                                    onCheckedChange = { c ->
                                        configRepository.updateConfig {
                                            it.copy(leftIsland = it.leftIsland.copy(squareAlbumCover = c))
                                        }
                                    }
                                )
                            }
                            ConfigSwitchRow(
                                title = "胶囊右侧显示音乐声波律动",
                                subtitle = "4 柱声波随播放律动，暂停定格；其他超级岛弹出挤占空间时优先自动收起保歌词",
                                checked = li.showAudioWave,
                                onCheckedChange = { c ->
                                    configRepository.updateConfig {
                                        it.copy(leftIsland = it.leftIsland.copy(showAudioWave = c))
                                    }
                                }
                            )
                            Spacer(Modifier.height(4.dp))
                            ConfigSliderRow(
                                label = "超级岛胶囊高度",
                                valueText = "${li.heightDp.roundToInt()} dp",
                                value = li.heightDp,
                                valueRange = 24f..34f,
                                onValueChange = { v ->
                                    val snapped = v.roundToInt().toFloat()
                                    configRepository.updateConfig {
                                        it.copy(leftIsland = it.leftIsland.copy(heightDp = snapped))
                                    }
                                }
                            )
                        }
                    }
                }
            }

            // 3. 12 Animations & Infinite Scroll Controls
            item {
                SectionCard(title = "切换歌词动画与无限滚动", badge = "12 种原生动效") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AnimationMode.entries.forEach { mode ->
                            val selected = config.animationMode == mode
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    configRepository.updateConfig { it.copy(animationMode = mode) }
                                    previewLineIndex = (previewLineIndex + 1) % activeTrack.lines.size
                                },
                                label = { Text(mode.label, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = config.animationMode.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    ConfigSliderRow(
                        label = "切句动画时长",
                        valueText = "${config.swapDurationMs} ms",
                        value = config.swapDurationMs.toFloat(),
                        valueRange = 180f..600f,
                        onValueChange = { v ->
                            val snapped = (v / 20f).roundToInt() * 20
                            configRepository.updateConfig { it.copy(swapDurationMs = snapped) }
                        }
                    )
                    ConfigSliderRow(
                        label = "无限滚动速度",
                        valueText = "${config.scrollSpeedDpPerSec.roundToInt()} dp/s",
                        value = config.scrollSpeedDpPerSec,
                        valueRange = 20f..90f,
                        onValueChange = { v ->
                            val snapped = (v / 2f).roundToInt() * 2f
                            configRepository.updateConfig { it.copy(scrollSpeedDpPerSec = snapped) }
                        }
                    )
                }
            }

            // 4. Typography & Visual Appearance
            item {
                SectionCard(title = "双语排版与外观细节", badge = "实时热生效") {
                    ConfigSliderRow(
                        label = "主歌词字号",
                        valueText = "${"%.1f".format(config.mainTextSizeSp)} sp",
                        value = config.mainTextSizeSp,
                        valueRange = 9.5f..13.5f,
                        onValueChange = { v ->
                            val snapped = (v * 2f).roundToInt() / 2f
                            configRepository.updateConfig { it.copy(mainTextSizeSp = snapped) }
                        }
                    )
                    ConfigSliderRow(
                        label = "翻译字号",
                        valueText = "${"%.1f".format(config.subTextSizeSp)} sp",
                        value = config.subTextSizeSp,
                        valueRange = 7.5f..11.0f,
                        onValueChange = { v ->
                            val snapped = (v * 2f).roundToInt() / 2f
                            configRepository.updateConfig { it.copy(subTextSizeSp = snapped) }
                        }
                    )
                    ConfigSliderRow(
                        label = "双行间距",
                        valueText = "${"%.1f".format(config.lineGapDp)} dp",
                        value = config.lineGapDp,
                        valueRange = 0f..4.0f,
                        onValueChange = { v ->
                            val snapped = (v * 2f).roundToInt() / 2f
                            configRepository.updateConfig { it.copy(lineGapDp = snapped) }
                        }
                    )
                    ConfigSliderRow(
                        label = "歌词区最大宽度",
                        valueText = "${config.maxWidthDp} dp",
                        value = config.maxWidthDp.toFloat(),
                        valueRange = 96f..200f,
                        onValueChange = { v ->
                            val snapped = (v / 4f).roundToInt() * 4
                            configRepository.updateConfig { it.copy(maxWidthDp = snapped) }
                        }
                    )
                    ConfigSliderRow(
                        label = "翻译透明度",
                        valueText = "${(config.subOpacity * 100).roundToInt()}%",
                        value = config.subOpacity,
                        valueRange = 0.50f..1.0f,
                        onValueChange = { v ->
                            val snapped = (v * 50f).roundToInt() / 50f
                            configRepository.updateConfig { it.copy(subOpacity = snapped) }
                        }
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                    )
                    ConfigSwitchRow(
                        title = "主歌词逐字卡拉OK进度高亮",
                        subtitle = "配合 YRC 逐字时间轴或句内平滑渐变高亮",
                        checked = config.karaokeEnabled,
                        onCheckedChange = { c -> configRepository.updateConfig { it.copy(karaokeEnabled = c) } }
                    )
                    ConfigSwitchRow(
                        title = "柔光玻璃微底胶囊",
                        subtitle = "随壁纸深浅自动适配半透边框底色",
                        checked = config.glassPillEnabled,
                        onCheckedChange = { c -> configRepository.updateConfig { it.copy(glassPillEnabled = c) } }
                    )
                    ConfigSwitchRow(
                        title = "长句滚动跟随歌词进度",
                        subtitle = "唱到显示区中部后才平滑跟随滚动，不提前滚走（横向无限跑马灯模式除外）",
                        checked = config.syncScrollToLyric,
                        onCheckedChange = { c -> configRepository.updateConfig { it.copy(syncScrollToLyric = c) } }
                    )
                    ConfigSwitchRow(
                        title = "无时间轴长句无缝无限滚动",
                        subtitle = "车载/通知单行歌词或关闭进度跟随时，超长句首尾无缝跑马灯",
                        checked = config.infiniteMarquee,
                        onCheckedChange = { c -> configRepository.updateConfig { it.copy(infiniteMarquee = c) } }
                    )
                    ConfigSwitchRow(
                        title = "显示双语翻译行",
                        subtitle = "关闭后仅居中单行显示主歌词",
                        checked = config.showTranslation,
                        onCheckedChange = { c -> configRepository.updateConfig { it.copy(showTranslation = c) } }
                    )
                }
            }

            // 5. HyperOS 4 Clock Replacement & Island Avoidance
            item {
                SectionCard(title = "HyperOS 4 状态栏交互与避让", badge = "SystemUI") {
                    ConfigSwitchRow(
                        title = "显示歌词时隐藏时钟",
                        subtitle = "强制将 MiuiClock 设为 GONE 释放左侧完整空间",
                        checked = config.hideClock,
                        onCheckedChange = { c -> configRepository.updateConfig { it.copy(hideClock = c) } }
                    )
                    ConfigSwitchRow(
                        title = "隐藏/恢复时钟平滑过渡",
                        subtitle = "关闭则瞬切显示或恢复时钟",
                        checked = config.animateClockSwitch,
                        onCheckedChange = { c -> configRepository.updateConfig { it.copy(animateClockSwitch = c) } }
                    )
                    ConfigSwitchRow(
                        title = "显示歌词时隐藏左侧通知图标",
                        subtitle = "腾出挖孔左侧全部空间，歌词结束后自动恢复",
                        checked = config.hideNotificationIcons,
                        onCheckedChange = { c -> configRepository.updateConfig { it.copy(hideNotificationIcons = c) } }
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "超级岛 (HyperIsland) 避让策略",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IslandAvoidanceMode.entries.forEach { mode ->
                            FilterChip(
                                selected = config.islandAvoidanceMode == mode,
                                onClick = { configRepository.updateConfig { it.copy(islandAvoidanceMode = mode) } },
                                label = { Text(mode.label, fontSize = 12.sp) }
                            )
                        }
                    }
                    Text(
                        text = config.islandAvoidanceMode.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 6. Multi-Source Hybrid Lyric Engine
            item {
                SectionCard(title = "多源混合歌词引擎", badge = "免 Hook 音乐 App") {
                    ConfigSwitchRow(
                        title = "在线双语词库",
                        subtitle = "切歌时在线匹配逐字歌词与翻译，优先使用当前播放器的词源",
                        checked = config.enableOnlineLookup,
                        onCheckedChange = { c -> configRepository.updateConfig { it.copy(enableOnlineLookup = c) } }
                    )
                    ConfigSwitchRow(
                        title = "系统通知栏歌词通道",
                        subtitle = "拦截状态栏歌词通知，用于实时歌词兜底展示",
                        checked = config.enableNotificationLyric,
                        onCheckedChange = { c -> configRepository.updateConfig { it.copy(enableNotificationLyric = c) } }
                    )
                    ConfigSwitchRow(
                        title = "车载蓝牙歌词通道",
                        subtitle = "识别 MediaMetadata.TITLE 动态刷新，车载/蓝牙自动兜底",
                        checked = config.enableCarLyric,
                        onCheckedChange = { c -> configRepository.updateConfig { it.copy(enableCarLyric = c) } }
                    )
                    ConfigSwitchRow(
                        title = "兼容外部歌词协议",
                        subtitle = "接收 SuperLyric / Lyric_Server / 自定义广播推送（最高优先级）",
                        checked = config.enableExternalProtocol,
                        onCheckedChange = { c -> configRepository.updateConfig { it.copy(enableExternalProtocol = c) } }
                    )
                    Text(
                        text = "通知和车载歌词用于实时兜底，不按到达时间自动改写时间轴。需要微调时请使用下方手动偏移。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))
                    ConfigSliderRow(
                        label = "手动时间轴偏移",
                        valueText = "${if (config.lyricOffsetMs >= 0) "+" else ""}${config.lyricOffsetMs} ms",
                        value = config.lyricOffsetMs.toFloat(),
                        valueRange = -3000f..3000f,
                        onValueChange = { v ->
                            val snapped = (v / 100f).roundToInt() * 100
                            configRepository.updateConfig { it.copy(lyricOffsetMs = snapped) }
                        }
                    )
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActivationStatusCard(
    status: SystemUiStatus,
    isTestingRealStatusBar: Boolean,
    onRefresh: () -> Unit,
    onRematchLyric: () -> Unit,
    onToggleRealTest: () -> Unit
) {
    val active = status.connected && status.statusBarBound
    val selfHooked = remember { ModuleStatus.isSelfHooked() }
    val statusColor = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.35f))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(
                        imageVector = if (active) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(26.dp)
                    )
                    Column {
                        Text(
                            text = if (active) "已激活并注入 SystemUI (PID: ${status.systemUiPid})" else "未检测到 SystemUI Hook 心跳",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (active) {
                                "当前源：${status.activeSource}" +
                                    (if (status.currentTrackTitle.isNotBlank()) " · ${status.currentTrackTitle}" else "") +
                                    (if (status.calibrationOffsetMs != 0L) " · 自动校准 ${status.calibrationOffsetMs}ms" else "")
                            } else if (selfHooked) {
                                "模块已激活，请确认作用域勾选了「系统界面 (com.android.systemui)」并重启设备"
                            } else {
                                "请在 JingMatrix/Vector 或 LSPosed 中启用模块，作用域仅勾选「系统界面」后重启"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "刷新状态")
                }
            }

            if (active) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HookBadge("状态栏挂载", status.statusBarBound)
                    HookBadge("MiuiClock", status.clockHooked)
                    HookBadge("明暗反色", status.darkHooked)
                    HookBadge("超级岛监听", status.islandHooked)
                    HookBadge("通知歌词", status.notifHooked)
                    HookBadge("MediaSession", status.mediaHooked)
                }
                if (status.frameworkInfo.isNotBlank()) {
                    Text(
                        text = "运行框架：${status.frameworkInfo}",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                if (status.islandDebugInfo.isNotBlank()) {
                    Text(
                        text = "超级岛实时状态：${status.islandDebugInfo}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
                if (status.widthDebugInfo.isNotBlank()) {
                    Text(
                        text = "歌词宽度诊断：${status.widthDebugInfo}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
                if (status.syncDebugInfo.isNotBlank()) {
                    Text(
                        text = "对轴诊断：${status.syncDebugInfo}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (status.currentMainLine.isNotBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            Text(
                                text = status.currentMainLine,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (status.currentSubLine.isNotBlank()) {
                                Text(
                                    text = status.currentSubLine,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            if (status.lastError.isNotBlank()) {
                Text(
                    text = "最近诊断日志：${status.lastError}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onToggleRealTest,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isTestingRealStatusBar) Color(0xFFD94A5A) else MaterialTheme.colorScheme.primary
                    )
                ) {
                    Icon(
                        imageVector = if (isTestingRealStatusBar) Icons.Rounded.Close else Icons.AutoMirrored.Rounded.Send,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (isTestingRealStatusBar) "停止测试" else "状态栏测试",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp
                    )
                }
                OutlinedButton(
                    onClick = onRematchLyric,
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("重匹歌词", fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
internal fun HookBadge(name: String, ok: Boolean) {
    val bg = if (ok) {
        MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.80f)
    } else {
        MaterialTheme.colorScheme.errorContainer
    }
    val fg = if (ok) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onErrorContainer
    }
    Surface(color = bg, shape = RoundedCornerShape(10.dp)) {
        Text(
            text = "${if (ok) "✓" else "!"} $name",
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun InteractiveStatusBarPreviewCard(
    config: LyricConfig,
    songIndex: Int,
    lineIndex: Int,
    playing: Boolean,
    karaokeProgress: Float,
    charProgress: Float,
    wallpaper: PreviewWallpaper,
    islandShowing: Boolean,
    onSelectSong: (Int) -> Unit,
    onSelectWallpaper: (PreviewWallpaper) -> Unit,
    onToggleIsland: () -> Unit,
    onPrevLine: () -> Unit,
    onTogglePlay: () -> Unit,
    onNextLine: () -> Unit
) {
    val track = DemoTracks.tracks[songIndex]
    val line = track.lines[lineIndex % track.lines.size]
    val hiddenByIsland = islandShowing && config.islandAvoidanceMode == IslandAvoidanceMode.HIDE
    val showLyric = config.enabled && playing && !hiddenByIsland

    val bgBrush = when (wallpaper) {
        PreviewWallpaper.DARK -> Brush.horizontalGradient(listOf(Color(0xFF121A30), Color(0xFF1E2948), Color(0xFF101524)))
        PreviewWallpaper.LIGHT -> Brush.horizontalGradient(listOf(Color(0xFFE7EFFA), Color(0xFFF4ECDF), Color(0xFFE3ECFA)))
        PreviewWallpaper.CRIMSON -> Brush.horizontalGradient(listOf(Color(0xFF28161E), Color(0xFF3A1D29), Color(0xFF1A1116)))
    }
    val fgColor = if (wallpaper.darkText) Color(0xFF14171F) else Color.White
    val fgColorInt = if (wallpaper.darkText) AndroidColor.rgb(20, 23, 31) else AndroidColor.WHITE

    SectionCard(title = "原生视图实时预览", badge = "同款渲染器") {
        // Simulated HyperOS 4 Status Bar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(bgBrush)
                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp)
        ) {
            // Left container (Clock / Native BilingualLyricView)
            Row(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxWidth(if (islandShowing) 0.37f else 0.46f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!showLyric || !config.hideClock) {
                    Text(
                        text = "01:08",
                        color = fgColor,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(end = 6.dp)
                    )
                }

                AndroidView(
                    factory = { ctx ->
                        BilingualLyricView(ctx).apply {
                            layoutParams = FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.WRAP_CONTENT,
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                Gravity.CENTER_VERTICAL
                            )
                        }
                    },
                    update = { view ->
                        val previewAccent = when (songIndex % 3) {
                            0 -> 0xFFFACC15.toInt()
                            1 -> 0xFF38BDF8.toInt()
                            else -> 0xFFFF7B54.toInt()
                        }
                        view.visibility = if (showLyric) View.VISIBLE else View.GONE
                        view.setTintColor(fgColorInt)
                        view.setMediaVisuals(null, previewAccent)
                        view.setPlaybackActive(playing && showLyric)
                        view.setIslandConstraint(active = islandShowing && config.islandAvoidanceMode == IslandAvoidanceMode.SHRINK)
                        view.applyConfig(config)
                        view.setTrackLinesForVerticalMode(track.lines, lineIndex)
                        if (showLyric) {
                            view.updateLyricLine(
                                main = line.main,
                                sub = line.sub,
                                durationMs = line.durationMs,
                                animate = true,
                                lineIndex = lineIndex,
                                isTimed = true
                            )
                            view.updateLineProgress(karaokeProgress, isTimed = true, charProgress = charProgress)
                        }
                    },
                    modifier = Modifier.height(40.dp)
                )
            }

            // Center punch hole / HyperIsland pill
            Box(modifier = Modifier.align(Alignment.Center)) {
                if (islandShowing) {
                    Row(
                        modifier = Modifier
                            .height(22.dp)
                            .clip(RoundedCornerShape(99.dp))
                            .background(Color(0xEB0C0E13))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(99.dp))
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF4D8DFF))
                        )
                        Text("02:14", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(13.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF07080B))
                            .border(1.dp, Color.White.copy(alpha = 0.15f), CircleShape)
                    )
                }
            }

            // Right system status indicators
            Row(
                modifier = Modifier.align(Alignment.CenterEnd),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text("5G", color = fgColor, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Box(
                    modifier = Modifier
                        .border(1.dp, fgColor, RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                ) {
                    Text("86", color = fgColor, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // Song + Wallpaper + Island quick switches
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("日+中", "英+中", "韩+中").forEachIndexed { idx, label ->
                FilterChip(
                    selected = songIndex == idx,
                    onClick = { onSelectSong(idx) },
                    label = { Text(label, fontSize = 11.sp) }
                )
            }
            Spacer(Modifier.weight(1f))
            FilterChip(
                selected = islandShowing,
                onClick = onToggleIsland,
                label = { Text("模拟超级岛", fontSize = 11.sp) }
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PreviewWallpaper.entries.forEach { wp ->
                FilterChip(
                    selected = wallpaper == wp,
                    onClick = { onSelectWallpaper(wp) },
                    label = { Text(wp.label, fontSize = 11.sp) }
                )
            }
        }

        // Playback controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(onClick = onPrevLine, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, contentDescription = null, modifier = Modifier.size(16.dp))
                Text("上一句", fontSize = 12.sp)
            }
            Button(onClick = onTogglePlay, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)) {
                Icon(
                    imageVector = if (playing) Icons.Rounded.Close else Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(if (playing) "暂停(恢复时钟)" else "播放(隐藏时钟)", fontSize = 12.sp)
            }
            OutlinedButton(onClick = onNextLine, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                Text("下一句", fontSize = 12.sp)
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
internal fun Md3Switch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        thumbContent = if (checked) {
            {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    modifier = Modifier.size(SwitchDefaults.IconSize)
                )
            }
        } else {
            null
        }
    )
}

@Composable
internal fun SectionCard(
    title: String,
    badge: String,
    content: @Composable () -> Unit
) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = 12.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(99.dp)
                ) {
                    Text(
                        text = badge,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
            content()
        }
    }
}

@Composable
internal fun ConfigSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(valueText, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.onSurface)
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary
            )
        )
    }
}

@Composable
internal fun ConfigSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Md3Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun UpdateAvailableDialog(
    info: ReleaseUpdateInfo,
    onDownloadApk: () -> Unit,
    onOpenReleasePage: () -> Unit,
    onIgnoreVersion: () -> Unit,
    onDismiss: () -> Unit
) {
    val sizeText = info.formattedSize()
    val metaLine = buildString {
        append("当前 v${BuildConfig.VERSION_NAME}  →  最新 v${info.versionName}")
        if (sizeText.isNotEmpty()) append(" · $sizeText")
        if (info.publishedDate.isNotEmpty()) append(" · ${info.publishedDate}")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        },
        title = {
            Text(
                text = "发现新版本 ${info.tagName}",
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = metaLine,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp, max = 240.dp)
                ) {
                    Text(
                        text = info.changelog,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp)
                    )
                }

                Text(
                    text = "在 GitHub Releases 页面查看详情 ›",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onOpenReleasePage)
                        .padding(vertical = 4.dp)
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onDownloadApk,
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("立即下载")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onIgnoreVersion) {
                    Text("忽略此版")
                }
                TextButton(onClick = onDismiss) {
                    Text("稍后")
                }
            }
        }
    )
}
