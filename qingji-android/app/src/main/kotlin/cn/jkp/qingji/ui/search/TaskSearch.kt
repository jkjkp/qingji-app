package cn.jkp.qingji.ui.search

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import cn.jkp.qingji.domain.search.*
import cn.jkp.qingji.requireAppContainer
import cn.jkp.qingji.ui.components.QingjiChipColors
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.metadata
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

@Composable
internal fun TaskSearch(
    field: TextFieldState,
    filters: SearchFilters,
    onFilters: (SearchFilters) -> Unit,
    page: SearchResultsState,
    list: LazyListState,
    onOpen: (SearchItem) -> Unit,
    onRetry: () -> Unit,
    onMore: () -> Unit,
    widen: (() -> Unit)?,
) {
    val clock = requireAppContainer().timeProvider
    Column(Modifier.fillMaxSize()) {
        TaskFilters(filters, onFilters)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (page.phase) {
                SearchPhase.Idle -> TaskShortcuts(onFilters)
                SearchPhase.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                SearchPhase.Error -> SearchErrorView(page.error, onRetry)
                else -> {
                    val millis = taskTime(filters, clock::nowMillis, onRetry)
                    val zone = ZoneId.systemDefault()
                    val now = Instant.ofEpochMilli(millis).atZone(zone).toLocalDateTime()
                    ScopedResults("待办", "taskResults", page, list, onOpen, onMore, flat = widen != null, empty = {
                        SearchEmpty("待办", filters.isEmpty, { field.clearText() }, filters.taskConflict(millis, zone)) {
                            if (widen != null) TextButton(onClick = widen) { Text("搜索全部类型") }
                            if (filters.todoStatus != null) TextButton(
                                onClick = { onFilters(filters.copy(todoStatus = null)) },
                            ) { Text("移除状态条件") }
                            if (filters.noDeadline || filters.time != null) TextButton(
                                onClick = { onFilters(filters.copy(noDeadline = false, time = null)) },
                            ) { Text("移除截止日期条件") }
                        }
                    }) { item -> if (widen != null) SearchResultRow(item, false, millis) else TaskResult(item, now) }
                }
            }
        }
    }
}

/** 分钟变化通常只更新状态文字。仅在筛选命中范围可能变化时重新查询。 */
@Composable
private fun taskTime(filters: SearchFilters, now: () -> Long, refresh: () -> Unit): Long {
    val context = LocalContext.current
    var millis by remember { mutableLongStateOf(now()) }
    var started by remember { mutableStateOf(false) }
    val update by rememberUpdatedState { minuteOnly: Boolean ->
        millis = now()
        val byMinute = filters.todoStatus == TodoStatus.IN_PROGRESS || filters.todoStatus == TodoStatus.OVERDUE
        if (byMinute && !filters.noDeadline || !minuteOnly && filters.time != null) refresh()
    }
    LifecycleStartEffect(context) {
        if (started) update(false)
        started = true
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) = update(intent?.action == Intent.ACTION_TIME_TICK)
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onStopOrDispose { context.unregisterReceiver(receiver) }
    }
    return millis
}

@Composable
internal fun taskStatusColors(status: TodoStatus): QingjiChipColors {
    val palette = QingjiDesign.colors.taskStatus
    val tone = when (status) {
        TodoStatus.OVERDUE -> palette.overdue
        TodoStatus.DONE -> palette.done
        else -> palette.inProgress
    }
    return QingjiChipColors(tone.container, tone.content)
}

@Composable
private fun TaskResult(item: SearchItem, now: LocalDateTime) {
    val meta = item.taskMeta(now)
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val status = taskStatusColors(meta.status)
    val title = remember(item) { SearchText(item.title, item.titleHighlights).taskPreview() }
    val note = remember(item) { item.snippet?.taskPreview() }
    OutlinedCard(Modifier.fillMaxWidth(), colors = CardDefaults.outlinedCardColors(containerColor = colors.surface)) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = QingjiSpacing.CardPadding, vertical = QingjiSpacing.CompactRowVertical),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                highlighted(title.text, title.highlights, colors.tertiary),
                style = typography.bodyLarge,
                color = if (item.completed) colors.onSurfaceVariant else colors.onSurface,
                textDecoration = if (item.completed) TextDecoration.LineThrough else null,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (note != null) Text(
                highlighted(note.text, note.highlights, colors.tertiary),
                style = typography.bodyMedium, color = colors.onSurfaceVariant,
                maxLines = if (note.highlights.isEmpty()) 1 else 2, overflow = TextOverflow.Ellipsis,
            )
            Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(meta.deadline, Modifier.weight(1f), style = typography.metadata,
                    color = if (meta.status == TodoStatus.OVERDUE) colors.error else colors.onSurfaceVariant)
                Text(meta.status.label, Modifier.background(status.container, RoundedCornerShape(50))
                    .padding(horizontal = 9.dp, vertical = 3.dp), style = typography.metadata, color = status.content)
            }
        }
    }
}
