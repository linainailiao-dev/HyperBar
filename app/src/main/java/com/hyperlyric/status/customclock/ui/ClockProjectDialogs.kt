package com.hyperlyric.status.customclock.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hyperlyric.status.customclock.model.CustomClockGraph
import com.hyperlyric.status.customclock.model.CustomClockPresets
import com.hyperlyric.status.customclock.project.ClockProject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NewClockProjectSheet(
    initialName: String, onDismiss: () -> Unit, onImport: () -> Unit,
    onCreate: (String, CustomClockGraph) -> Unit
) {
    var name by rememberSaveable { mutableStateOf(initialName) }
    var mode by rememberSaveable { mutableStateOf("basic") }
    var template by rememberSaveable { mutableStateOf(CustomClockPresets.DEFAULT_ID) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 20.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("新建项目", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ProjectNameField(name) { name = it }
                CreationChoice("基础时钟", "时间跟随系统颜色，已连好输出", mode == "basic") { mode = "basic" }
                CreationChoice("空白项目", "仅保留状态栏输出节点", mode == "blank") { mode = "blank" }
                CreationChoice("从模板创建", "使用原始模板，不改动已有项目", mode == "preset") { mode = "preset" }
                if (mode == "preset") {
                    CustomClockPresets.all.forEach { preset ->
                        val sample = remember(preset) { ClockProject.template(preset, 0L) }
                        Row(Modifier.fillMaxWidth().clickable { template = preset.id }.padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            RadioButton(selected = template == preset.id, onClick = null)
                            ClockProjectThumbnail(sample, Modifier.width(84.dp).height(54.dp))
                            Text(preset.name, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                TextButton(onImport, Modifier.fillMaxWidth()) { Text("从文件或剪贴板导入项目") }
            }
            Button({
                val graph = if (mode == "preset") CustomClockPresets.byId(template).graph
                    else ClockProject.starter(blank = mode == "blank")
                onCreate(name.trim(), graph)
            }, Modifier.fillMaxWidth(), enabled = name.isNotBlank()) { Text("创建并编辑") }
        }
    }
}

@Composable
private fun CreationChoice(title: String, detail: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = RoundedCornerShape(16.dp),
        color = if (selected) colors.secondaryContainer else colors.surfaceContainerHigh) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(detail, style = MaterialTheme.typography.bodySmall)
            }
            RadioButton(selected, onClick = null)
        }
    }
}

@Composable
private fun ProjectNameField(name: String, onChange: (String) -> Unit) {
    OutlinedTextField(name, { onChange(it.replace("\n", " ").take(40)) }, Modifier.fillMaxWidth(),
        label = { Text("项目名称") }, singleLine = true, isError = name.isBlank())
}

@Composable
internal fun ClockNameDialog(
    project: ClockProject, initialName: String, copy: Boolean, onDismiss: () -> Unit, onAccept: (String, Boolean) -> Unit
) {
    var name by rememberSaveable { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(if (copy) "复制项目" else "重命名") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (copy) ClockProjectThumbnail(project, Modifier.fillMaxWidth().height(84.dp))
                ProjectNameField(name) { name = it }
                if (copy) Text("节点、连线、布局和草稿都会独立复制，不影响原项目。")
            }
        },
        confirmButton = {
            TextButton({ onAccept(name.trim(), copy) }, enabled = name.isNotBlank()) {
                Text(if (copy) "复制并编辑" else "确定")
            }
        },
        dismissButton = {
            TextButton(onDismiss) { Text("取消") }
            if (copy) TextButton({ onAccept(name.trim(), false) }, enabled = name.isNotBlank()) { Text("复制") }
        }
    )
}

@Composable
internal fun ClockImportDialog(onDismiss: () -> Unit, fromFile: () -> Unit, fromClipboard: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("导入项目或恢复备份") },
        text = {
            Column {
                Text("选择 HyperBar 项目文件，或粘贴项目 JSON。导入前可以确认名称与数量。")
                Button(fromFile, Modifier.fillMaxWidth().padding(top = 16.dp)) { Text("选择本地文件") }
                TextButton(fromClipboard, Modifier.fillMaxWidth()) { Text("从剪贴板读取") }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("取消") } }
    )
}

@Composable
internal fun ProjectConfirmation(
    title: String, message: String, label: String, onDismiss: () -> Unit, destructive: Boolean = false, onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) },
        text = { Text(message, Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onConfirm) {
            Text(label, color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        } },
        dismissButton = { TextButton(onDismiss) { Text("取消") } }
    )
}
