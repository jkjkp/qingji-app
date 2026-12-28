package cn.jkp.qingji.ui.ledger

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.components.QingjiSurface
import java.time.DayOfWeek
import cn.jkp.qingji.ui.theme.SecondaryActionWeight

private val weekdayNames = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

internal fun weekdayLabel(day: DayOfWeek): String = weekdayNames[day.value - 1]


@Composable
internal fun LedgerEmpty() {
    QingjiSurface(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("还没有账目", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text(
                text = "点右下角的加号记下第一笔",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
internal fun LedgerMissingView(onClose: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.weight(1f))
        Text("账目不存在或已删除", style = MaterialTheme.typography.titleMedium)
        Text(
            "记录可能已被删除，返回后会重新搜索。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) { Text("返回搜索", fontWeight = SecondaryActionWeight) }
        Spacer(Modifier.weight(1f))
    }
}
