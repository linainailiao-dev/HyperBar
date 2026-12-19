package com.hyperlyric.status.customclock.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.hyperlyric.status.common.config.ConfigRepository
import com.hyperlyric.status.customclock.model.CustomClockConfig
import com.hyperlyric.status.customclock.project.ClockProject
import com.hyperlyric.status.customclock.project.ClockProjectTransfer
import com.hyperlyric.status.customclock.project.addCopies
import com.hyperlyric.status.customclock.project.afterDeleting
import com.hyperlyric.status.customclock.project.configAfterSave
import com.hyperlyric.status.customclock.project.isLiveProject
import com.hyperlyric.status.customclock.project.rememberClockProjectFiles
import com.hyperlyric.status.customclock.project.restoreTemplates
import com.hyperlyric.status.customclock.project.uniqueName
import kotlinx.coroutines.CancellationException

private sealed interface ProjectPrompt {
    data object Create : ProjectPrompt
    data object Import : ProjectPrompt
    data class Imported(val items: List<ClockProject>) : ProjectPrompt
    data class Copy(val items: List<ClockProject>) : ProjectPrompt
    data class Rename(val item: ClockProject) : ProjectPrompt
    data class Delete(val items: List<ClockProject>) : ProjectPrompt
    data class Reset(val item: ClockProject?) : ProjectPrompt
}

@Composable
internal fun CustomClockScreen(
    config: CustomClockConfig,
    repository: ConfigRepository,
    onFullscreenChanged: (Boolean) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val store = repository.clockProjects
    var library by remember { mutableStateOf<List<ClockProject>?>(null) }
    var loadFailed by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var prompt by remember { mutableStateOf<ProjectPrompt?>(null) }
    val files = rememberClockProjectFiles { prompt = ProjectPrompt.Imported(it) }
    val pages = rememberSaveableStateHolder()

    LaunchedEffect(store, attempt) {
        try {
            val result = store.open(repository.getConfig().customClock)
            repository.finishClockMigration(result.selectedId)
            library = result.projects
        } catch (ex: CancellationException) {
            throw ex
        } catch (_: Exception) {
            loadFailed = true
        }
    }
    val projects = library
    if (projects == null) {
        if (loadFailed) AlertDialog(
            onDismissRequest = onBack, title = { Text("无法打开时钟项目") },
            text = { Text("没有用默认模板覆盖原有数据。请确认存储空间充足后重试。") },
            confirmButton = { TextButton({ loadFailed = false; attempt++ }) { Text("重试") } },
            dismissButton = { TextButton(onBack) { Text("返回") } }
        ) else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }

    fun notice(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    fun commit(next: List<ClockProject>) {
        store.write(checkNotNull(library), next)
        library = next
        prompt = null
    }
    fun change(id: String, transform: (ClockProject) -> ClockProject) {
        commit(checkNotNull(library).map { if (it.id == id) transform(it) else it })
    }
    fun copyProjectJson(project: ClockProject) {
        try {
            val text = ClockProjectTransfer.encode(listOf(project.copy(draft = null)))
            // Keep Binder clipboard traffic small even for a large imported graph.
            if (text.length > 200_000) return notice("项目过大，请使用文件导出")
            val clipboard = checkNotNull(context.getSystemService(ClipboardManager::class.java))
            clipboard.setPrimaryClip(ClipData.newPlainText("HyperBar 时钟项目", text))
            notice("已复制已保存版本，可从剪贴板导入")
        } catch (_: Exception) {
            notice("无法复制，请检查项目格式或改用文件导出")
        }
    }
    fun publish(project: ClockProject) {
        val snapshot = project.applied()
        if (snapshot == null) {
            notice("还没有可显示的图层，请在蓝图中连接状态栏输出")
            return
        }
        repository.updateCustomClock { snapshot }
        notice("已应用「${project.name}」")
    }
    val editor = projects.find { it.id == editing }
    if (editor != null) {
        key(editor.id) {
            ClockProjectEditor(
                project = editor,
                live = config.isLiveProject(editor.id),
                repository = repository,
                onDraft = { value -> change(editor.id) { it.withDraft(value) } },
                onSave = { graph, apply ->
                    val saved = editor.saved(graph)
                    change(editor.id) { saved }
                    val current = repository.getConfig().customClock
                    val next = saved.configAfterSave(current, apply)
                    if (next !== current) repository.updateCustomClock { next }
                    notice(when {
                        (apply || current.isLiveProject(editor.id)) && next === current ->
                            "已保存项目，未连接显示图层，状态栏保留原样"
                        apply -> "已保存并应用「${editor.name}」"
                        current.isLiveProject(editor.id) -> "已保存并同步至状态栏"
                        else -> "已保存，未切换状态栏时钟"
                    })
                },
                onFullscreenChanged = onFullscreenChanged, onBack = { editing = null }
            )
        }
        return
    }

    pages.SaveableStateProvider("projects") {
        ClockProjectGallery(
            projects = projects, config = config,
            onToggle = { enable ->
                when {
                    !enable -> repository.updateCustomClock { it.copy(enabled = false) }
                    projects.any { it.id == config.presetId } -> repository.updateCustomClock { it.copy(enabled = true) }
                    projects.isEmpty() -> { prompt = ProjectPrompt.Create; notice("请先新建一个项目") }
                    else -> notice("请点击一张项目卡片，选择应用")
                }
            },
            onEdit = { editing = it.id }, onApply = ::publish, onCreate = { prompt = ProjectPrompt.Create },
            onCopy = { prompt = ProjectPrompt.Copy(it) }, onRename = { prompt = ProjectPrompt.Rename(it) },
            onPin = { p -> change(p.id) { it.copy(pinned = !it.pinned) } },
            onDelete = { items ->
                if (config.enabled && items.any { it.id == config.presetId }) {
                    notice("请先切换使用中的时钟，或关闭自定义时钟")
                } else prompt = ProjectPrompt.Delete(items)
            },
            onReset = { prompt = ProjectPrompt.Reset(it) }, onResetAll = { prompt = ProjectPrompt.Reset(null) },
            onImport = { prompt = ProjectPrompt.Import }, onExport = files::export,
            onShare = { items -> files.share(items.map { it.copy(draft = null) }) }, onCopyJson = ::copyProjectJson,
            onBack = onBack
        )
    }
    val dismiss = { prompt = null }
    when (val action = prompt) {
        null -> Unit
        ProjectPrompt.Create -> NewClockProjectSheet(
            initialName = projects.uniqueName("我的时钟"), onDismiss = dismiss,
            onImport = { prompt = ProjectPrompt.Import },
            onCreate = { name, graph ->
                val created = ClockProject.create(projects.uniqueName(name), graph)
                commit(projects + created)
                editing = created.id
            }
        )
        ProjectPrompt.Import -> ClockImportDialog(
            onDismiss = dismiss, fromFile = { dismiss(); files.open() }, fromClipboard = { dismiss(); files.paste() }
        )
        is ProjectPrompt.Imported -> ProjectConfirmation(
            "导入 ${action.items.size} 个项目？",
            action.items.take(4).joinToString("、") { it.name } + (if (action.items.size > 4) "…" else "") +
                "\n\n将作为独立项目添加，重名时自动编号，不覆盖本地作品或切换当前时钟。",
            "导入", dismiss
        ) {
            commit(projects.addCopies(action.items, importing = true))
            notice("已导入 ${action.items.size} 个项目")
        }
        is ProjectPrompt.Rename -> ClockNameDialog(action.item, action.item.name, false, dismiss) { name, _ ->
            val unique = projects.filterNot { it.id == action.item.id }.uniqueName(name)
            change(action.item.id) { it.copy(name = unique, updatedAtMs = System.currentTimeMillis()) }
        }
        is ProjectPrompt.Copy -> {
            val source = action.items.singleOrNull()
            if (source != null) {
                ClockNameDialog(source, projects.uniqueName(source.name.take(35) + " · 副本"), true, dismiss) { name, edit ->
                    val next = projects.addCopies(action.items, name = name)
                    commit(next)
                    if (edit) editing = next.last().id else notice("已复制为「${next.last().name}」")
                }
            } else ProjectConfirmation("复制 ${action.items.size} 个项目？", "将为每个项目创建独立副本，保留草稿。", "复制", dismiss) {
                commit(projects.addCopies(action.items))
            }
        }
        is ProjectPrompt.Delete -> {
            val target = action.items.singleOrNull()?.let { "「${it.name}」" } ?: "${action.items.size} 个项目"
            ProjectConfirmation("删除$target？", "已保存的内容和草稿都会被删除，无法撤销。", "删除", dismiss, true) {
                val live = repository.getConfig().customClock
                val result = projects.afterDeleting(action.items.map { it.id }.toSet(), live)
                if (result == null) { dismiss(); notice("不能删除使用中的项目") } else {
                    commit(result.first)
                    if (result.second != live) repository.updateCustomClock { result.second }
                }
            }
        }
        is ProjectPrompt.Reset -> {
            val target = action.item?.let { "「${it.name}」" } ?: "全部内置项目"
            ProjectConfirmation("恢复$target？", "重置对应模板的名称、蓝图和草稿。保留个人项目和副本，不切换状态栏。",
                "恢复", dismiss, true) { commit(projects.restoreTemplates(action.item?.templateId)) }
        }
    }
}
