package com.hyperlyric.status.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hyperlyric.status.BuildConfig
import com.hyperlyric.status.data.ConfigRepository
import com.hyperlyric.status.lyric.LyricRepository
import com.hyperlyric.status.model.AppColorSeed
import com.hyperlyric.status.model.AppThemeConfig
import com.hyperlyric.status.model.AppThemeMode
import com.hyperlyric.status.model.LyricConfig

private data class LibraryCredit(
    val name: String,
    val artifact: String,
    val license: String,
    val desc: String,
    val url: String
)

private data class ThanksEntry(
    val name: String,
    val role: String,
    val url: String? = null
)

private val USED_LIBRARIES = listOf(
    LibraryCredit(
        name = "Jetpack Compose & Material 3",
        artifact = "androidx.compose.material3 (BOM 2024.09.00)",
        license = "Apache-2.0",
        desc = "声明式 UI 框架与 Material You 动态配色系统",
        url = "https://developer.android.com/jetpack/compose"
    ),
    LibraryCredit(
        name = "Modern Xposed API (libxposed)",
        artifact = "io.github.libxposed:api:101.0.1 (+ Legacy API 82 fallback)",
        license = "Apache-2.0",
        desc = "面向 JingMatrix/Vector 与现代 LSPosed 的新一代 Xposed API 101，并保留旧版框架兼容降级",
        url = "https://github.com/libxposed/api"
    ),
    LibraryCredit(
        name = "OkHttp",
        artifact = "com.squareup.okhttp3:okhttp:4.12.0",
        license = "Apache-2.0",
        desc = "多源在线双语与逐字歌词网络拉取客户端",
        url = "https://square.github.io/okhttp/"
    ),
    LibraryCredit(
        name = "Kotlin Coroutines",
        artifact = "org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3",
        license = "Apache-2.0",
        desc = "响应式配置状态流与实时预览协程调度",
        url = "https://github.com/Kotlin/kotlinx.coroutines"
    ),
    LibraryCredit(
        name = "AndroidX Core / Lifecycle / Activity",
        artifact = "core-ktx · lifecycle-runtime-compose · activity-compose",
        license = "Apache-2.0",
        desc = "Edge-to-Edge 沉浸栏、生命周期状态流与返回手势",
        url = "https://developer.android.com/jetpack/androidx"
    )
)

private val ACKNOWLEDGEMENTS = listOf(
    ThanksEntry(
        name = "JingMatrix / Vector & libxposed",
        role = "提供面向 Android 15–17 与 HyperOS 4 的现代 libxposed API 101+ 运行框架支持",
        url = "https://github.com/JingMatrix/Vector"
    ),
    ThanksEntry(
        name = "SuperLyric / Lyric_Server 开源生态",
        role = "开放状态栏歌词外部广播协议参考，便于第三方歌词源无缝联动"
    ),
    ThanksEntry(
        name = "LRCLIB 开放词库社区",
        role = "提供开放、高质量的同步歌词与增强型逐字 LRC 兜底数据",
        url = "https://lrclib.net"
    ),
    ThanksEntry(
        name = "OpenCC (开放中文转换)",
        role = "提供 Apache-2.0 繁简汉字、港澳台异体字与日文新字体字典，保障繁体歌名与歌词精准匹配",
        url = "https://github.com/BYVoid/OpenCC"
    ),
    ThanksEntry(
        name = "HyperOS 玩机社区与实机测试反馈者",
        role = "感谢每一位反馈开机兼容、超级岛避让、长句对轴与四宫格体验的朋友"
    )
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    themeConfig: AppThemeConfig,
    autoCheckUpdate: Boolean,
    isCheckingUpdate: Boolean,
    updateStatusMessage: String,
    onCheckUpdateClick: () -> Unit,
    configRepository: ConfigRepository,
    contentPadding: PaddingValues
) {
    val context = LocalContext.current
    val lyricRepo = remember(context) { LyricRepository.getInstance(context) }
    var cacheCount by remember { mutableIntStateOf(lyricRepo.getCachedCount()) }
    var showResetDialog by remember { mutableStateOf(false) }

    fun openUrl(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Throwable) {
        }
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            icon = { Icon(Icons.Rounded.Refresh, contentDescription = null) },
            title = { Text("重置所有模块配置？") },
            text = { Text("将恢复状态栏双语歌词与通知四宫格为出厂默认参数（不影响当前应用主题外观）。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        configRepository.saveConfig(LyricConfig())
                        showResetDialog = false
                    }
                ) {
                    Text("确认重置")
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text("取消")
                }
            }
        )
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
        // 1. Appearance & Material You Theme
        item {
            SectionCard(title = "外观与主题", badge = "Material You") {
                Text(
                    text = "深浅色模式",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    AppThemeMode.entries.forEachIndexed { idx, mode ->
                        SegmentedButton(
                            selected = themeConfig.themeMode == mode,
                            onClick = {
                                configRepository.updateThemeConfig { it.copy(themeMode = mode) }
                            },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = idx,
                                count = AppThemeMode.entries.size
                            ),
                            label = { Text(mode.label, fontSize = 12.5.sp) }
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                ConfigSwitchRow(
                    title = "莫奈动态配色（Material You）",
                    subtitle = "默认开启，自动提取系统壁纸主色调生成 MD3 界面配色",
                    checked = themeConfig.dynamicColor,
                    onCheckedChange = { enabled ->
                        configRepository.updateThemeConfig { it.copy(dynamicColor = enabled) }
                    }
                )

                AnimatedVisibility(visible = !themeConfig.dynamicColor) {
                    Column(modifier = Modifier.padding(top = 10.dp)) {
                        Text(
                            text = "自定义主题色调",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 10.dp)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            AppColorSeed.entries.forEach { seed ->
                                val selected = themeConfig.colorSeed == seed
                                val swatchColor = Color(seed.previewHex)
                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(16.dp))
                                        .clickable {
                                            configRepository.updateThemeConfig { it.copy(colorSeed = seed) }
                                        },
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                    border = if (selected) {
                                        BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                                    } else {
                                        null
                                    }
                                ) {
                                    Column(
                                        modifier = Modifier.padding(vertical = 10.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(26.dp)
                                                .clip(CircleShape)
                                                .background(swatchColor)
                                                .border(
                                                    1.dp,
                                                    Color.White.copy(alpha = 0.3f),
                                                    CircleShape
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (selected) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Check,
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            text = seed.label,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Maintenance & Cache
        item {
            SectionCard(title = "数据与维护", badge = "本地存储") {
                SettingsActionRow(
                    icon = Icons.Rounded.Refresh,
                    title = "重新连接 SystemUI 心跳",
                    subtitle = "立即向系统界面发送状态探测广播并刷新各项 Hook 诊断",
                    onClick = { configRepository.pingSystemUi() }
                )
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 6.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                )
                SettingsActionRow(
                    icon = Icons.Rounded.Delete,
                    title = "清空本地歌词缓存",
                    subtitle = "当前已缓存 $cacheCount 首双语/逐字歌词，清空后将在下次听歌时重新匹配",
                    onClick = {
                        lyricRepo.clearCache()
                        cacheCount = lyricRepo.getCachedCount()
                    }
                )
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 6.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                )
                SettingsActionRow(
                    icon = Icons.Rounded.Build,
                    title = "重置模块默认参数",
                    subtitle = "恢复状态栏双语歌词与通知四宫格的所有参数为推荐默认值",
                    onClick = { showResetDialog = true }
                )
            }
        }

        // 3. Open Source Libraries
        item {
            SectionCard(title = "使用的开源库", badge = "${USED_LIBRARIES.size} 项") {
                USED_LIBRARIES.forEachIndexed { idx, lib ->
                    if (idx > 0) {
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 8.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { openUrl(lib.url) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = lib.name,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Surface(
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = lib.license,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                    )
                                }
                            }
                            Text(
                                text = lib.desc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = lib.artifact,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // 4. Acknowledgements
        item {
            SectionCard(title = "致谢列表", badge = "Thanks") {
                ACKNOWLEDGEMENTS.forEachIndexed { idx, entry ->
                    if (idx > 0) {
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 8.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .then(
                                if (entry.url != null) Modifier.clickable { openUrl(entry.url) } else Modifier
                            )
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.tertiaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (idx % 2 == 0) Icons.Rounded.Star else Icons.Rounded.Favorite,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = entry.name,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = entry.role,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (entry.url != null) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }

        // 5. About HyperBar & GitHub Update Check
        item {
            SectionCard(title = "版本更新与关于", badge = "GPL-3.0") {
                ConfigSwitchRow(
                    title = "启动时自动检查 GitHub 更新",
                    subtitle = "开启后进入 HyperBar 自动检测 GitHub Releases 新版本并弹窗提醒",
                    checked = autoCheckUpdate,
                    onCheckedChange = { enabled -> configRepository.setAutoCheckUpdate(enabled) }
                )
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 6.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                )
                SettingsActionRow(
                    icon = Icons.Rounded.Refresh,
                    title = if (isCheckingUpdate) "正在检查 GitHub 更新..." else "检查 GitHub 新版本",
                    subtitle = updateStatusMessage,
                    onClick = onCheckUpdateClick
                )
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 6.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                )
                SettingsActionRow(
                    icon = Icons.Rounded.Info,
                    title = "HyperBar v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    subtitle = "适配 HyperOS 4 (Android 17) · SystemUI 17.03.260226.r\n点击访问 GitHub 开源仓库与 Releases 更新",
                    onClick = { openUrl("https://github.com/linainailiao-dev/HyperBar") }
                )
            }
        }
    }
}

@Composable
private fun SettingsActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(20.dp)
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
    }
}
