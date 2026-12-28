package cn.jkp.qingji.ui.tasks.week

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.jkp.qingji.ui.components.ChevronDirection
import cn.jkp.qingji.ui.components.QingjiChevron

internal typealias CalendarHeader = @Composable (@Composable () -> Unit) -> Unit

@Composable
internal fun CalendarToolbar(range: String, onPick: () -> Unit, controls: @Composable RowScope.() -> Unit) {
    // 按实际宽度换行，默认字号的窄屏也要给跨月范围留足空间。
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.heightIn(min = 48.dp).clickable(onClick = onPick).padding(start = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(range, style = MaterialTheme.typography.titleMedium, fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false))
            QingjiChevron(Modifier.size(16.dp), ChevronDirection.Down, "选择日期", LocalContentColor.current)
        }
        Row(verticalAlignment = Alignment.CenterVertically, content = controls)
    }
}
