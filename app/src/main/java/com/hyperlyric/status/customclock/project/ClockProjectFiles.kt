package com.hyperlyric.status.customclock.project

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class ClockProjectShareProvider : FileProvider()

internal class ClockProjectFiles(
    private val pick: () -> Unit,
    private val clipboard: () -> Unit,
    private val copy: (ClockProject) -> Unit,
    private val send: (List<ClockProject>, Boolean) -> Unit
) {
    fun open() = pick()
    fun paste() = clipboard()
    fun copyJson(project: ClockProject) = copy(project)
    fun export(projects: List<ClockProject>) = send(projects, false)
    fun share(projects: List<ClockProject>) = send(projects, true)
}

private const val MIME_JSON = "application/json"
private const val SHARE_DIR = "clock-share"
private const val EXPORT_DIR = "clock-export" // Not exposed through FileProvider.

@Composable
internal fun rememberClockProjectFiles(onImported: (List<ClockProject>) -> Unit): ClockProjectFiles {
    val context = LocalContext.current
    val app = context.applicationContext
    val scope = rememberCoroutineScope()
    val imported by rememberUpdatedState(onImported)
    var busy by remember { mutableStateOf(false) }
    // Save only the random cache filename across picker recreation, never a large JSON Bundle.
    var pendingExport by rememberSaveable { mutableStateOf<String?>(null) }
    var picking by rememberSaveable { mutableStateOf(false) }

    fun notice(message: String) = Toast.makeText(app, message, Toast.LENGTH_LONG).show()

    fun task(failure: String, action: suspend () -> Unit) {
        if (busy || pendingExport != null || picking) {
            notice("请先完成当前文件操作")
            return
        }
        busy = true
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ClockProjectTransfer.TooLarge) {
                notice(checkNotNull(e.message))
            } catch (_: Exception) {
                notice(failure)
            } finally {
                busy = false
            }
        }
    }

    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        picking = false
        if (uri != null) task("无法读取文件，请选择有效的时钟项目 JSON") {
            val projects = withContext(Dispatchers.IO) {
                require(uri.scheme == ContentResolver.SCHEME_CONTENT)
                val bytes = checkNotNull(app.contentResolver.openInputStream(uri)).use { it.readProjectBytes() }
                ClockProjectTransfer.decode(bytes.decodeToString(throwOnInvalidSequence = true))
            }
            imported(projects)
        }
    }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(MIME_JSON)) { uri ->
        val snapshot = pendingExport
        pendingExport = null
        if (snapshot != null) {
            task("导出失败，文件不可写或临时副本已失效，请重新导出") {
                withContext(Dispatchers.IO) {
                    val file = File(File(app.cacheDir, EXPORT_DIR), snapshot)
                    try {
                        if (uri != null) app.writeSnapshot(uri, file)
                    } finally {
                        file.delete()
                    }
                }
                if (uri != null) notice("时钟项目已导出")
            }
        } else if (uri != null) {
            notice("临时副本已失效，请重新导出")
        }
    }

    return remember(context, scope, open, create) {
        ClockProjectFiles(
            pick = {
                task("无法打开系统文件选择器") {
                    open.launch(arrayOf(MIME_JSON, "text/plain", "application/octet-stream"))
                    picking = true
                }
            },
            clipboard = {
                task("剪贴板中没有有效的时钟项目 JSON") {
                    val projects = withContext(Dispatchers.IO) {
                        // Only plain text, only after a tap. Never resolve a clipboard URI or intent.
                        val clip = checkNotNull(app.getSystemService(ClipboardManager::class.java)?.primaryClip)
                        require(clip.itemCount == 1)
                        val text = checkNotNull(clip.getItemAt(0).text)
                        if (text.length > ClockProjectTransfer.MAX_BYTES) throw ClockProjectTransfer.TooLarge()
                        ClockProjectTransfer.decode(text.toString())
                    }
                    imported(projects)
                }
            },
            copy = { project ->
                task("无法复制，请检查项目格式或改用文件导出") {
                    val text = withContext(Dispatchers.IO) {
                        ClockProjectTransfer.encode(listOf(project.copy(draft = null)))
                    }
                    // Keep Binder clipboard traffic small even for a large imported graph.
                    if (text.length > 200_000) return@task notice("项目过大，请使用文件导出")
                    val clipboard = checkNotNull(app.getSystemService(ClipboardManager::class.java))
                    clipboard.setPrimaryClip(ClipData.newPlainText("HyperBar 时钟项目", text))
                    notice("已复制已保存版本，可从剪贴板导入")
                }
            },
            send = { projects, share ->
                task(if (share) "分享失败，请检查项目和可用应用" else "无法导出，请检查项目和可用空间") {
                    val title = if (projects.size == 1) "HyperBar-时钟项目.json" else "HyperBar-时钟项目备份.json"
                    val file = withContext(Dispatchers.IO) {
                        val items = if (share) projects.map { it.copy(draft = null) } else projects
                        app.stage(ClockProjectTransfer.encode(items), share)
                    }
                    if (share) {
                        val uri = withContext(Dispatchers.IO) {
                            FileProvider.getUriForFile(app, "${app.packageName}.clock.share", file, title)
                        }
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = MIME_JSON
                            putExtra(Intent.EXTRA_STREAM, uri)
                            clipData = ClipData.newRawUri(title, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(send, "分享时钟项目"))
                    } else {
                        pendingExport = file.name
                        try {
                            create.launch(title)
                        } catch (e: Exception) {
                            pendingExport = null
                            withContext(Dispatchers.IO) { file.delete() }
                            throw e
                        }
                    }
                }
            }
        )
    }
}

private fun Context.stage(text: String, share: Boolean): File {
    val dir = File(cacheDir, if (share) SHARE_DIR else EXPORT_DIR)
    check(dir.isDirectory || dir.mkdirs())
    // Keep each share distinct until the recipient has had time to open it.
    val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
    dir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
    return File.createTempFile("HyperBar-", ".json", dir).apply { writeText(text) }
}

private fun Context.writeSnapshot(uri: Uri, file: File) {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT)
    // Never open the destination for truncation until the exact pending snapshot is available.
    val data = file.inputStream().use { it.readProjectBytes() }
    require(data.isNotEmpty())
    checkNotNull(contentResolver.openOutputStream(uri, "wt")).use { it.write(data) }
}

internal fun InputStream.readProjectBytes(): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val count = read(buffer)
        if (count < 0) return output.toByteArray()
        require(count > 0)
        if (output.size() + count > ClockProjectTransfer.MAX_BYTES) throw ClockProjectTransfer.TooLarge()
        output.write(buffer, 0, count)
    }
}
