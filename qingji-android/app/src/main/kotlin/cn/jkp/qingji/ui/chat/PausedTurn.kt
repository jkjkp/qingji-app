package cn.jkp.qingji.ui.chat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import org.json.JSONObject
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.conversation.session.SessionTurn

@Composable
internal fun PausedTurn(turn: SessionTurn, resume: () -> Unit, end: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical=8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        val reason = turn.lastError
        if (reason!=null) {
            Text(cn.jkp.qingji.data.conversation.pauseReason(reason),
                style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val progress = remember(turn.noProgressSignature) {
            runCatching { JSONObject(turn.noProgressSignature.orEmpty().substringAfter(':')) }.getOrNull()
        }
        var show by remember(turn.id) { mutableStateOf(false) }
        if (show && progress!=null) AlertDialog(onDismissRequest={show=false},title={Text("本轮进度")},text={
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                val scope=progress.optString("scope")
                if (scope.isNotBlank()) Text("最近一次查询 · $scope")
                if (progress.has("matched")) Text("匹配 ${progress.optLong("matched")} 笔" +
                    if (progress.optBoolean("complete")) "" else "，仅取得部分明细或汇总")
                Text("累计读取 ${progress.optInt("read")} 条不同记录")
                Text("已保存 ${progress.optInt("saved")} 项")
            }
        },confirmButton={ TextButton({show=false}) { Text("关闭") } })
        FlowRow(Modifier.align(Alignment.End),horizontalArrangement=Arrangement.spacedBy(8.dp,Alignment.End)) {
            if (progress!=null) TextButton({show=true}) { Text("查看进度") }
            if (turn.captureId==null && reason!=null) TextButton(end) { Text("结束本轮") }
            FilledTonalButton(resume) { Text("继续本轮") }
        }
    }
}
