package cn.jkp.qingji.ui.settings

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import cn.jkp.qingji.requireAppContainer
import cn.jkp.qingji.ui.components.SettingsRow
import cn.jkp.qingji.ui.components.formatByteSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import cn.jkp.qingji.ui.theme.SecondaryActionWeight
import cn.jkp.qingji.ui.theme.DialogTitleWeight

@Composable
internal fun HistorySetting() {
    val container = requireAppContainer()
    val repo = container.turns
    val lastChat = container.lastChatStore
    var bytes by remember { mutableLongStateOf(0L) }
    var failure by remember { mutableStateOf(false) }
    LaunchedEffect(repo) {
        try { bytes = repo.bytes() } catch (_: Exception) { failure = true }
    }
    val scope = rememberCoroutineScope()
    var confirming by remember { mutableStateOf(false) }
    var blocked by remember { mutableStateOf(false) }
    SettingsRow(
        title = "清空对话历史",
        trailingText = if (failure) "暂时无法读取" else formatByteSize(bytes),
        destructive = true,
        onClick = { confirming = true },
    )
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text("清空所有会话？", fontWeight = DialogTitleWeight) },
        text = { Text(if (blocked) "请先结束正在处理的回合。" else "已保存的待办、账目和想法会保留。此操作无法撤销。") },
        confirmButton = {
            TextButton({
                scope.launch {
                    try {
                        repo.clear()
                        lastChat.clear()
                        container.chatSnapshots.clear()
                        bytes = withContext(Dispatchers.IO) { repo.bytes() }
                        failure = false
                        confirming = false
                    } catch (_: IllegalStateException) {
                        blocked = true
                    } catch (_: Exception) {
                        failure = true
                        confirming = false
                    }
                }
            }) { Text("清空") }
        },
        dismissButton = { TextButton({ confirming = false }) { Text("取消", fontWeight = SecondaryActionWeight) } },
    )
}
