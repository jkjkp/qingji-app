package cn.jkp.qingji.ui.chat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
internal fun HistoryStatus(pager: HistoryPager, atStart: Boolean, passive: Boolean=false) {
    val label = when (pager.direction) {
        Direction.Later -> "后续消息"
        Direction.Refresh,Direction.Latest -> "最新消息"
        Direction.Initial -> "对话"
        Direction.Earlier -> "更早消息"
    }
    val status = if (passive) PageStatus.Idle else pager.status
    Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.spacedBy(8.dp,Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) {
        when (status) {
            PageStatus.Idle -> if (atStart) Text("已到对话起点",style=MaterialTheme.typography.labelMedium,
                color=MaterialTheme.colorScheme.onSurfaceVariant)
            else TextButton({ pager.load(Direction.Earlier) },enabled=pager.canLoad) { Text("查看更早消息") }
            PageStatus.Reading, PageStatus.Slow -> {
                CircularProgressIndicator(Modifier.size(16.dp).semantics { contentDescription="正在加载$label" },
                    strokeWidth=2.dp)
                Text(if (status==PageStatus.Slow) "正在读取$label，耗时较长" else "正在读取$label",
                    style=MaterialTheme.typography.bodySmall)
            }
            PageStatus.More -> TextButton({ pager.retry() }) { Text("继续查找$label") }
            else -> {
                val reason = when (status) {
                    PageStatus.Timeout -> "读取超时"
                    PageStatus.Stalled -> "读取未前进"
                    else -> "读取失败"
                }
                Text("$label$reason",Modifier.weight(1f,false),style=MaterialTheme.typography.bodySmall)
                TextButton({ pager.retry() }) { Text("重新加载") }
            }
        }
    }
}
