package com.xhyyxl.paperbutterfly.updates

import com.xhyyxl.paperbutterfly.localization.appText
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun UpdateDialog(
    prompt: UpdatePrompt,
    onDefer: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onInstall: () -> Unit
) {
    when (prompt) {
        is UpdatePrompt.Available -> AlertDialog(
            onDismissRequest = onDefer,
            title = { Text("纸蝴蝶 ${prompt.release.versionName} 可更新") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        prompt.release.notes.ifBlank { appText("这个版本没有附带更新说明。") },
                        modifier = Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())
                    )
                    prompt.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = { TextButton(onClick = onDownload) { Text(if (prompt.error == null) appText("下载更新") else appText("重新下载")) } },
            dismissButton = { TextButton(onClick = onDefer) { Text("稍后") } }
        )
        is UpdatePrompt.Downloading -> AlertDialog(
            onDismissRequest = {},
            title = { Text("正在下载 ${prompt.release.versionName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val progress = prompt.progress
                    if (progress == null) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                        Text("${(progress * 100).toInt()}%")
                    }
                }
            },
            confirmButton = { TextButton(onClick = onCancel) { Text(appText("取消下载")) } }
        )
        is UpdatePrompt.Ready -> AlertDialog(
            onDismissRequest = onDefer,
            title = { Text(appText("更新已下载")) },
            text = { Text(prompt.hint ?: "纸蝴蝶 ${prompt.release.versionName} 已通过校验，可以安装。") },
            confirmButton = { TextButton(onClick = onInstall) { Text(appText("安装更新")) } },
            dismissButton = { TextButton(onClick = onDefer) { Text("稍后") } }
        )
    }
}
