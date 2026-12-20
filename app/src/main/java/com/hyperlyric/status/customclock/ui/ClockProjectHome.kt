package com.hyperlyric.status.customclock.ui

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
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import com.hyperlyric.status.common.config.ConfigRepository
import com.hyperlyric.status.customclock.model.CustomClockCompiler
import com.hyperlyric.status.customclock.model.CustomClockConfig
import com.hyperlyric.status.customclock.project.ClockDelivery
import com.hyperlyric.status.customclock.project.ClockProject
import com.hyperlyric.status.customclock.project.ClockProjectChange
import com.hyperlyric.status.customclock.project.ClockProjectResult
import com.hyperlyric.status.customclock.project.addCopies
import com.hyperlyric.status.customclock.project.afterDeleting
import com.hyperlyric.status.customclock.project.configAfterSave
import com.hyperlyric.status.customclock.project.isLiveProject
import com.hyperlyric.status.customclock.project.rememberClockProjectFiles
import com.hyperlyric.status.customclock.project.restoreTemplates
import com.hyperlyric.status.customclock.project.uniqueName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
    val scope = rememberCoroutineScope()
    var library by remember { mutableStateOf<List<ClockProject>?>(null, referentialEqualityPolicy()) }
    var pending by remember { mutableStateOf<Deferred<ClockProjectResult>?>(null) }
    var saving by remember { mutableStateOf<Deferred<ClockProjectResult>?>(null) }
    var closing by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var prompt by remember { mutableStateOf<ProjectPrompt?>(null) }
    val files = rememberClockProjectFiles { prompt = ProjectPrompt.Imported(it) }
    val pages = rememberSaveableStateHolder()

    fun notice(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    LaunchedEffect(store, attempt) {
        try {
            val result = store.open()
            library = result.projects
            if (result.delivery == ClockDelivery.SEND_FAILED) notice("时钟配置已存，未能发送至状态栏")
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

    // The store owns the write. Await only its outcome here, including when Save or Keep draft
    // was immediately followed by the editor exit callback. On failure retain the working copy.
    fun observe(
        work: Deferred<ClockProjectResult>, draft: Boolean = false,
        done: (ClockProjectResult) -> Unit = {}
    ) {
        if (pending === work) return
        pending = work
        if (!draft) saving = work
        scope.launch {
            try {
                val result = work.await()
                if (draft && pending !== work) return@launch
                library = result.projects
                if (!draft) prompt = null
                when (result.delivery) {
                    ClockDelivery.CONFIG_PENDING -> notice("项目库已保存，时钟配置写入失败，重新打开时会重试")
                    ClockDelivery.SEND_FAILED -> notice("已在本地保存，未能发送至状态栏")
                    else -> done(result)
                }
                if (closing && pending === work) editing = null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (!draft || pending === work) {
                    notice(if (draft) "草稿未能保存，请检查可用空间后重试" else "写入失败，请检查可用空间后重试")
                }
            } finally {
                if (saving === work) saving = null
                if (pending === work) {
                    pending = null
                    closing = false
                }
            }
        }
    }
    fun commit(
        change: (List<ClockProject>, CustomClockConfig) -> ClockProjectChange,
        done: (ClockProjectResult) -> Unit = {}
    ) {
        if (!closing && (saving == null || editing != null)) observe(store.write(change), done = done)
    }
    fun publish(project: ClockProject) {
        commit({ list, _ -> ClockProjectChange(list, list.single { it.id == project.id }.applied()) }) {
            if (it.delivery == ClockDelivery.SENT) notice("已保存并发送「${project.name}」至状态栏")
            else notice("没有可显示的内容，请检查图层连接和文字")
        }
    }
    val editor = projects.find { it.id == editing }
    if (editor != null) {
        key(editor.id) {
            ClockProjectEditor(
                project = editor,
                live = config.isLiveProject(editor.id),
                repository = repository,
                onDraft = { value ->
                    if (!closing) observe(store.draft(editor.id, value), draft = true)
                },
                onSave = { graph, apply ->
                    commit({ list, current ->
                        val saved = list.single { it.id == editor.id }.saved(graph)
                        val next = saved.configAfterSave(current, apply)
                        ClockProjectChange(list.map { if (it.id == editor.id) saved else it },
                            next.takeUnless { it === current })
                    }) { result ->
                        notice(when {
                            result.delivery == ClockDelivery.SENT && (apply || config.isLiveProject(editor.id)) ->
                                "已保存并发送「${editor.name}」至状态栏"
                            apply || config.isLiveProject(editor.id) ->
                                "已保存项目，没有可显示的内容，状态栏保留原样"
                            else -> "已保存，未切换状态栏时钟"
                        })
                    }
                },
                onFullscreenChanged = onFullscreenChanged,
                onBack = { if (pending == null) editing = null else closing = true }
            )
        }
        if (saving != null || closing) ClockWriteProgress()
        return
    }

    pages.SaveableStateProvider("projects") {
        ClockProjectGallery(
            projects = projects, config = config,
            onToggle = { enable ->
                when {
                    enable && projects.isEmpty() -> { prompt = ProjectPrompt.Create; notice("请先新建一个项目") }
                    enable && projects.none { it.id == config.presetId } -> notice("请点击一张项目卡片，选择应用")
                    else -> commit({ list, current ->
                        val valid = !enable || (list.any { it.id == current.presetId } &&
                            CustomClockCompiler.compile(current.graph).hasDisplayContent)
                        ClockProjectChange(list, if (valid) current.copy(enabled = enable) else null)
                    }) { if (it.delivery == ClockDelivery.LOCAL) notice("请先应用有可显示内容的项目") }
                }
            },
            onEdit = { if (saving == null) editing = it.id }, onApply = ::publish, onCreate = { prompt = ProjectPrompt.Create },
            onCopy = { prompt = ProjectPrompt.Copy(it) }, onRename = { prompt = ProjectPrompt.Rename(it) },
            onPin = { p -> commit({ list, _ ->
                ClockProjectChange(list.map { if (it.id == p.id) it.copy(pinned = !it.pinned) else it })
            }) },
            onDelete = { items ->
                if (config.enabled && items.any { it.id == config.presetId }) {
                    notice("请先切换使用中的时钟，或关闭自定义时钟")
                } else prompt = ProjectPrompt.Delete(items)
            },
            onReset = { prompt = ProjectPrompt.Reset(it) }, onResetAll = { prompt = ProjectPrompt.Reset(null) },
            onImport = { prompt = ProjectPrompt.Import }, onExport = files::export,
            onShare = files::share, onCopyJson = files::copyJson,
            onBack = { if (saving == null) onBack() }
        )
    }
    val dismiss: () -> Unit = { if (saving == null) prompt = null }
    when (val action = prompt) {
        null -> Unit
        ProjectPrompt.Create -> NewClockProjectSheet(
            initialName = projects.uniqueName("我的时钟"), onDismiss = dismiss,
            onImport = { prompt = ProjectPrompt.Import },
            onCreate = { name, graph ->
                commit({ list, _ -> ClockProjectChange(list + ClockProject.create(list.uniqueName(name), graph)) }) {
                    editing = it.projects.last().id
                }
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
            commit({ list, _ -> ClockProjectChange(list.addCopies(action.items, importing = true)) }) {
                notice("已导入 ${action.items.size} 个项目")
            }
        }
        is ProjectPrompt.Rename -> ClockNameDialog(action.item, action.item.name, false, dismiss) { name, _ ->
            commit({ list, _ ->
                val unique = list.filterNot { it.id == action.item.id }.uniqueName(name)
                ClockProjectChange(list.map {
                    if (it.id == action.item.id) it.copy(name = unique, updatedAtMs = System.currentTimeMillis()) else it
                })
            })
        }
        is ProjectPrompt.Copy -> {
            val source = action.items.singleOrNull()
            if (source != null) {
                ClockNameDialog(source, projects.uniqueName(source.name.take(35) + " · 副本"), true, dismiss) { name, edit ->
                    commit({ list, _ -> ClockProjectChange(list.addCopies(action.items, name = name)) }) {
                        val copy = it.projects.last()
                        if (edit) editing = copy.id else notice("已复制为「${copy.name}」")
                    }
                }
            } else ProjectConfirmation("复制 ${action.items.size} 个项目？", "将为每个项目创建独立副本，保留草稿。", "复制", dismiss) {
                commit({ list, _ -> ClockProjectChange(list.addCopies(action.items)) })
            }
        }
        is ProjectPrompt.Delete -> {
            val target = action.items.singleOrNull()?.let { "「${it.name}」" } ?: "${action.items.size} 个项目"
            ProjectConfirmation("删除$target？", "已保存的内容和草稿都会被删除，无法撤销。", "删除", dismiss, true) {
                commit({ list, current ->
                    val result = list.afterDeleting(action.items.map { it.id }.toSet(), current)
                    if (result == null) ClockProjectChange(list)
                    else ClockProjectChange(result.first, result.second.takeUnless { it === current })
                }) { if (it.projects.size == projects.size) notice("不能删除使用中的项目") }
            }
        }
        is ProjectPrompt.Reset -> {
            val target = action.item?.let { "「${it.name}」" } ?: "全部内置项目"
            ProjectConfirmation("恢复$target？", "重置对应模板的名称、蓝图和草稿。保留个人项目和副本，不切换状态栏。",
                "恢复", dismiss, true) {
                commit({ list, _ -> ClockProjectChange(list.restoreTemplates(action.item?.templateId)) })
            }
        }
    }
    if (saving != null) ClockWriteProgress()
}

@Composable
private fun ClockWriteProgress() {
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(200); show = true }
    if (show) Dialog(onDismissRequest = {}) { CircularProgressIndicator() }
}
