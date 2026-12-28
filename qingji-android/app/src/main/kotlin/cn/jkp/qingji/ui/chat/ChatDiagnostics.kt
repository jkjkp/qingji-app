package cn.jkp.qingji.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.agent.ConversationDiagnostics

@Composable
internal fun ChatDiagnostics(cid: String, local: ConversationDiagnostics, close: () -> Unit) {
    val enabled = local.enabled(cid)
    AlertDialog(onDismissRequest=close, title={ Text("本机对话诊断") },
        text={
            Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState())) {
                Text(when {
                    cid.isBlank() -> "请在已有对话中输入 /诊断。"
                    enabled -> "仅在内存中保留本会话最近 12 个事件。关闭或退出进程即清除。"
                    else -> "开启后仅诊断这段对话，清除其他对话的诊断。只显示处理路径、工具名、消息和卡片编号、字段来源与结果，不含正文和密钥。再次输入 /诊断 查看或关闭。"
                })
                for (event in local.snapshot(cid)) Text("\n"+event)
            }
        },
        confirmButton={
            if (cid.isNotBlank()) TextButton(onClick={ local.select(if (enabled) null else cid); close() }) {
                Text(if (enabled) "关闭并清除" else "开启诊断")
            }
        },
        dismissButton={ TextButton(onClick=close) { Text("返回") } },
    )
}
