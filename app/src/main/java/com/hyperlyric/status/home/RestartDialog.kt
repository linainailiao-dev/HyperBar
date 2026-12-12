package com.hyperlyric.status.home

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hyperlyric.status.common.systemui.RestartState
import com.hyperlyric.status.common.systemui.SystemUiRestart

@Composable
internal fun RestartSystemUiDialog(restart: SystemUiRestart, state: RestartState, closePrompt: () -> Unit) {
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
