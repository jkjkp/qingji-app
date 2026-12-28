package cn.jkp.qingji.ui.tasks.week

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.DeleteKind
import cn.jkp.qingji.domain.task.WeekEntry
import cn.jkp.qingji.ui.components.deletion.DeleteNotices
import cn.jkp.qingji.ui.theme.SecondaryActionWeight
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DayAgendaSheet(
    day: LocalDate,
    entries: List<WeekEntry>,
    onDayTask: (Long) -> Unit,
    onClose: () -> Unit,
) {
    // 列表状态由日历页持有，不随面板窗口的销毁而丢失。
    val scroll = rememberLazyListState()
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0) },
    ) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.5f).testTag("dayAgendaSheet").navigationBarsPadding()) {
            BottomSheetDefaults.DragHandle(Modifier.align(Alignment.CenterHorizontally))
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${day.monthValue}月${day.dayOfMonth}日 周${day.weekday()} · ${entries.size} 项",
                    Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = onClose) { Text("关闭", fontWeight = SecondaryActionWeight) }
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                AgendaList(entries, state = scroll, daySheet = true) { onDayTask(it.id) }
                // 半屏窗口会挡住根页面的撤销操作。
                DeleteNotices(onlyKinds = setOf(DeleteKind.Task))
            }
        }
    }
}
