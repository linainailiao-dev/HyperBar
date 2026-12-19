package com.hyperlyric.status.customclock.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.hyperlyric.status.common.ui.Md3Switch
import com.hyperlyric.status.customclock.model.ClockNodeType
import com.hyperlyric.status.customclock.model.CustomClockConfig
import com.hyperlyric.status.customclock.model.CustomClockFormatter
import com.hyperlyric.status.customclock.project.ClockProject
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.text.Collator
import java.util.Locale

private enum class ProjectOrder(val label: String) {
    UPDATED("最近修改"), CREATED("最近创建"), NAME("项目名称");

    fun sort(projects: List<ClockProject>): List<ClockProject> {
        val order: Comparator<ClockProject> = when (this) {
            UPDATED -> compareByDescending { it.updatedAtMs }
            CREATED -> compareByDescending { it.createdAtMs }
            NAME -> compareBy(Collator.getInstance(Locale.CHINA)) { it.name }
        }
        return projects.sortedWith(compareByDescending<ClockProject> { it.pinned }.then(order))
    }
}

internal enum class ProjectUsage(val label: String) { ACTIVE("使用中"), UPDATED("有更新") }

private fun ClockProject.usage(config: CustomClockConfig): ProjectUsage? = when {
    config.presetId != id -> null
    config.graph != graph -> ProjectUsage.UPDATED
    config.enabled -> ProjectUsage.ACTIVE
    else -> null
}

// The grid and detail sheet share one lifecycle-bound ticker, never a monitor per card.
@Composable
private fun rememberGalleryTime(projects: List<ClockProject>): State<Long> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val period = remember(projects) {
        if (projects.isEmpty()) return@remember 0L
        val seconds = projects.any { project ->
            project.graph.nodes.any { it.type == ClockNodeType.TIME && CustomClockFormatter.hasSecondsToken(it.format) }
        }
        if (seconds) 1_000L else 60_000L
    }
    return produceState(System.currentTimeMillis(), lifecycle, period) {
        if (period == 0L) return@produceState
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                val now = System.currentTimeMillis()
                value = now
                delay(period - now % period)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ClockProjectGallery(
    projects: List<ClockProject>,
    config: CustomClockConfig,
    onToggle: (Boolean) -> Unit,
    onEdit: (ClockProject) -> Unit,
    onApply: (ClockProject) -> Unit,
    onCreate: () -> Unit,
    onCopy: (List<ClockProject>) -> Unit,
    onRename: (ClockProject) -> Unit,
    onPin: (ClockProject) -> Unit,
    onDelete: (List<ClockProject>) -> Unit,
    onReset: (ClockProject) -> Unit,
    onResetAll: () -> Unit,
    onImport: () -> Unit,
    onExport: (List<ClockProject>) -> Unit,
    onShare: (List<ClockProject>) -> Unit,
    onCopyJson: (ClockProject) -> Unit,
    onBack: () -> Unit
) {
    var order by rememberSaveable { mutableStateOf(ProjectOrder.UPDATED) }
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    var help by rememberSaveable { mutableStateOf(false) }
    var selection by rememberSaveable { mutableStateOf<Set<String>?>(null) }
    val ordered = remember(projects, order) { order.sort(projects) }
    val managing = selection != null
    val selected = selection?.let { ids -> ordered.filter { it.id in ids } }.orEmpty()
    val clock = rememberGalleryTime(projects)
    val colors = MaterialTheme.colorScheme

    fun back() { if (managing) selection = null else onBack() }
    fun toggle(id: String) {
        val ids = selection.orEmpty()
        selection = if (id in ids) ids - id else ids + id
    }
    fun batch(action: (List<ClockProject>) -> Unit) {
        selection = null
        action(selected)
    }
    BackHandler { back() }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background),
                navigationIcon = {
                    IconButton(onClick = { back() }) {
                        if (managing) Icon(Icons.Rounded.Close, "退出批量管理")
                        else Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回")
                    }
                },
                title = {
                    Text(if (managing) "已选 ${selected.size} 项" else "自定义时钟",
                        fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                actions = {
                    if (managing) {
                        val all = selected.size == projects.size
                        TextButton(onClick = { selection = if (all) emptySet() else projects.map { it.id }.toSet() }) {
                            Text(if (all) "取消全选" else "全选")
                        }
                    } else ProjectMenu {
                        option("导入项目", action = onImport)
                        option("备份全部", projects.isNotEmpty()) { onExport(projects) }
                        option("恢复备份", action = onImport)
                        HorizontalDivider()
                        option("恢复内置项目", action = onResetAll)
                        option("批量管理", projects.isNotEmpty()) { selection = emptySet() }
                        option("使用帮助") { help = true }
                    }
                }
            )
        },
        bottomBar = {
            if (managing) Surface(color = colors.surfaceContainer) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(vertical = 6.dp)) {
                    val enabled = selected.isNotEmpty()
                    TextButton({ batch(onCopy) }, Modifier.weight(1f), enabled) { Text("复制") }
                    TextButton({ batch(onExport) }, Modifier.weight(1f), enabled) { Text("导出") }
                    TextButton({ batch(onShare) }, Modifier.weight(1f), enabled) { Text("分享") }
                    TextButton({ batch(onDelete) }, Modifier.weight(1f), enabled,
                        colors = ButtonDefaults.textButtonColors(contentColor = colors.error)) { Text("删除") }
                }
            }
        },
        floatingActionButton = {
            if (!managing) FloatingActionButton(onClick = onCreate) { Icon(Icons.Rounded.Add, "新建时钟项目") }
        }
    ) { insets ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.fillMaxSize().padding(insets),
            contentPadding = PaddingValues(12.dp, 6.dp, 12.dp, if (managing) 20.dp else 100.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    val current = projects.firstOrNull { it.id == config.presetId }
                    val status = when {
                        current == null -> "未选择项目"
                        !config.enabled -> "已关闭 · ${current.name}"
                        current.usage(config) == ProjectUsage.UPDATED -> "使用旧版 · ${current.name}"
                        else -> "使用中 · ${current.name}"
                    }
                    Surface(shape = RoundedCornerShape(24.dp),
                        color = if (config.enabled) colors.secondaryContainer else colors.surfaceContainerHigh) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                                Text("启用自定义时钟", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(status, style = MaterialTheme.typography.bodySmall,
                                    color = LocalContentColor.current.copy(alpha = .8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Md3Switch(config.enabled, onToggle)
                        }
                    }
                    Row(Modifier.padding(start = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("项目 · ${projects.size}", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                        ProjectMenu(order.label) {
                            ProjectOrder.entries.forEach { option(it.label) { order = it } }
                        }
                    }
                }
            }
            if (ordered.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.fillMaxWidth().padding(vertical = 36.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("还没有时钟项目", style = MaterialTheme.typography.titleMedium)
                    Text("点右下角 ＋ 新建，或从备份导入。", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = onResetAll) { Text("恢复内置项目") }
                }
            }
            items(ordered, key = { it.id }) { project ->
                val usage = project.usage(config)
                val preview = rememberProjectPreview(project, clock)
                val single = listOf(project)
                ProjectCard(project, usage, preview, selected = selection?.contains(project.id),
                    onClick = { if (managing) toggle(project.id) else detailId = project.id },
                    onLongClick = { toggle(project.id) },
                    onEdit = { onEdit(project) }, onCopy = { onCopy(single) }) {
                    option(if (project.pinned) "取消置顶" else "置顶") { onPin(project) }
                    option("重命名") { onRename(project) }
                    option("应用已保存版本", usage != ProjectUsage.ACTIVE && preview.drawable.config.layers.isNotEmpty()) {
                        onApply(project)
                    }
                    if (project.templateId != null) option("恢复内置样式") { onReset(project) }
                    HorizontalDivider()
                    option("分享已保存版本") { onShare(single) }
                    option("复制项目 JSON") { onCopyJson(project) }
                    option("导出") { onExport(single) }
                    option("删除", destructive = true) { onDelete(single) }
                }
            }
        }
    }

    projects.firstOrNull { it.id == detailId }?.let { project ->
        ClockProjectDetail(project, project.usage(config), clock,
            onEdit = { detailId = null; onEdit(project) },
            onApply = { detailId = null; onApply(project) },
            onDismiss = { detailId = null })
    }
    if (help) AlertDialog(
        onDismissRequest = { help = false },
        title = { Text("时钟项目") },
        text = {
            Text("点卡片预览，点编辑修改蓝图。预览中的温度和占用率为示例值。\n\n" +
                "编辑使用中的项目时，状态栏会实时预览。保存可保留更改，保留草稿或放弃则恢复上次应用的版本。其他项目只在应用时切换。\n\n" +
                "在组件画布中直接拖动时间、日期等文字。下方卡片只调整蓝图排布。小地图可定位或拖动视口。\n\n" +
                "长按卡片可批量管理。分享和复制项目 JSON 仅含已保存版本，导出和备份包含草稿。", Modifier.verticalScroll(rememberScrollState()))
        },
        confirmButton = { TextButton(onClick = { help = false }) { Text("知道了") } }
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProjectCard(
    project: ClockProject, usage: ProjectUsage?, preview: ProjectPreview, selected: Boolean?,
    onClick: () -> Unit, onLongClick: () -> Unit, onEdit: () -> Unit, onCopy: () -> Unit,
    menu: @Composable ProjectMenuItems.() -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(20.dp)
    val accent = selected ?: (usage == ProjectUsage.ACTIVE)
    Surface(
        modifier = Modifier.clip(shape).combinedClickable(onClick = onClick, onLongClick = onLongClick,
            onClickLabel = if (selected == null) "查看详情" else "切换选择", onLongClickLabel = "批量管理"),
        color = if (selected == true) colors.secondaryContainer else colors.surfaceContainerLow,
        shape = shape, border = if (accent) BorderStroke(2.dp, colors.primary)
            else BorderStroke(1.dp, colors.outlineVariant.copy(alpha = .55f))
    ) {
        Column(Modifier.padding(6.dp, 6.dp, 6.dp, 2.dp)) {
            Box {
                val badges = usage != null || project.draft != null
                ProjectArtwork(preview, Modifier.fillMaxWidth().height(98.dp), badges)
                if (badges) Row(Modifier.fillMaxWidth().padding(5.dp)) {
                    if (usage != null) ProjectBadge(usage.label, primary = usage == ProjectUsage.ACTIVE)
                    Spacer(Modifier.weight(1f))
                    if (project.draft != null) ProjectBadge("草稿", primary = false)
                }
            }
            Row(Modifier.padding(start = 6.dp, top = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (project.pinned) Icon(Icons.Rounded.Star, "已置顶", Modifier.size(18.dp).padding(end = 2.dp), tint = colors.primary)
                Text(project.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text("${project.graph.nodes.size} 节点 · ${preview.drawable.config.layers.size} 图层",
                Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelMedium,
                color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                if (selected == null) {
                    TextButton(onEdit, Modifier.weight(1f), contentPadding = PaddingValues(0.dp)) {
                        Text("编辑", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                    TextButton(onCopy, Modifier.weight(1f), contentPadding = PaddingValues(0.dp)) {
                        Text("复制", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                    ProjectMenu(entries = menu)
                } else {
                    Checkbox(selected, onCheckedChange = null, modifier = Modifier.padding(horizontal = 6.dp))
                    Text(if (selected) "已选择" else "选择", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun ProjectBadge(label: String, primary: Boolean) {
    Surface(color = if (primary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiaryContainer,
        shape = RoundedCornerShape(8.dp)) {
        Text(label, Modifier.padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

internal class ProjectMenuItems(private val close: () -> Unit) {
    @Composable
    fun option(label: String, enabled: Boolean = true, destructive: Boolean = false, action: () -> Unit) {
        DropdownMenuItem(
            text = { Text(label, color = if (destructive) MaterialTheme.colorScheme.error else LocalContentColor.current) },
            onClick = { close(); action() }, enabled = enabled
        )
    }
}

@Composable
internal fun ProjectMenu(label: String? = null, entries: @Composable ProjectMenuItems.() -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        if (label == null) IconButton(onClick = { expanded = true }) { Icon(Icons.Rounded.MoreVert, "更多操作") }
        else TextButton(onClick = { expanded = true }) {
            Text(label, maxLines = 1)
            Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(18.dp))
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            ProjectMenuItems { expanded = false }.entries()
        }
    }
}
