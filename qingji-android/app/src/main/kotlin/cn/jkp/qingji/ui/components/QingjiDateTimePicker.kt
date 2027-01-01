package cn.jkp.qingji.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import cn.jkp.qingji.domain.time.SystemTimeProvider
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import cn.jkp.qingji.ui.theme.SecondaryActionWeight
import cn.jkp.qingji.ui.theme.DialogTitleWeight

internal fun LocalDate.toPickerMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
internal fun Long.toPickerDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()
private fun today(): LocalDate = Instant.ofEpochMilli(SystemTimeProvider.nowMillis()).atZone(ZoneId.systemDefault()).toLocalDate()

@Composable
internal fun TaskDateTimeRow(
    label: String,
    date: String,
    time: String,
    onDateChange: (String) -> Unit = {},
    onTimeChange: (String) -> Unit = {},
    occurrence: Boolean = false,
    onDateTimeChange: ((String, String) -> Unit)? = null,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val addPrompt = if (label.endsWith("时间")) "添加$label" else "添加${label}时间"
    val summary = if (date.isEmpty()) addPrompt else {
        val value = LocalDate.parse(date)
        val pattern = if (value.year == today().year) "M月d日" else "yyyy年M月d日"
        "${value.format(DateTimeFormatter.ofPattern(pattern, Locale.CHINA))} · ${time.ifEmpty { "全天" }}"
    }
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { open = true }
            .semantics { contentDescription = "$label，$summary" }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.width(16.dp))
        Text(summary, Modifier.weight(1f), textAlign = TextAlign.End,
            color = if (date.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyMedium)
        QingjiChevron(Modifier.padding(start = 8.dp).size(20.dp))
    }
    if (open) TaskDateTimeDialog(label, date, time, allowClear = !occurrence, requireTime = occurrence,
        pastShortcuts = occurrence, onDismiss = { open = false }, onConfirm = { newDate, newTime ->
        if (onDateTimeChange != null) onDateTimeChange(newDate, newTime)
        else { onDateChange(newDate); onTimeChange(newTime) }
        open = false
    })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TaskDateTimeDialog(
    label: String,
    date: String,
    time: String,
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit,
    allowClear: Boolean = true,
    requireTime: Boolean = false,
    pastShortcuts: Boolean = false,
) {
    val currentDay = remember { today() }
    val initialDate = remember(date) { date.takeIf(String::isNotEmpty)?.let(LocalDate::parse) ?: currentDay }
    val dateState = rememberDatePickerState(initialSelectedDateMillis = initialDate.toPickerMillis(), initialDisplayedMonthMillis = initialDate.toPickerMillis())
    var draftTime by rememberSaveable { mutableStateOf(time) }
    var showTime by rememberSaveable { mutableStateOf(false) }

    val titleText = if (label.endsWith("时间")) label else "${label}时间"
    val momentLabel = if (label.endsWith("时间")) "时刻" else "${label}时刻"

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp).widthIn(max = 440.dp).heightIn(max = 680.dp),
            shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(titleText, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = DialogTitleWeight)
                    TextButton(onClick = onDismiss) { Text("关闭", fontWeight = SecondaryActionWeight) }
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val shortcuts = if (pastShortcuts) listOf("今天", "昨天", "前天") else listOf("今天", "明天", "后天")
                        shortcuts.forEachIndexed { index, text ->
                            val day = currentDay.plusDays(if (pastShortcuts) -index.toLong() else index.toLong())
                            FilterChip(selected = dateState.selectedDateMillis?.toPickerDate() == day, onClick = {
                                dateState.selectedDateMillis = day.toPickerMillis()
                                dateState.displayedMonthMillis = day.toPickerMillis()
                            }, label = { Text(text) })
                        }
                    }
                    DualDatePicker(dateState)
                    HorizontalDivider(Modifier.padding(horizontal = 24.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 24.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("具体时间", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        if (!requireTime && draftTime.isNotEmpty()) TextButton(onClick = { draftTime = "" }) { Text("清除时刻", fontWeight = SecondaryActionWeight) }
                        TextButton(onClick = { showTime = true }, enabled = dateState.selectedDateMillis != null) { Text(draftTime.ifEmpty { "添加" }) }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (allowClear) TextButton(onClick = { dateState.selectedDateMillis = null; draftTime = "" }) { Text("清除$titleText", fontWeight = SecondaryActionWeight) }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("取消", fontWeight = SecondaryActionWeight) }
                    TextButton(
                        onClick = {
                            onConfirm(dateState.selectedDateMillis?.toPickerDate()?.toString().orEmpty(), draftTime)
                        },
                        enabled = (allowClear || dateState.selectedDateMillis != null) && (!requireTime || draftTime.isNotEmpty()),
                    ) { Text("确定") }
                }
            }
        }
    }
    if (showTime) {
        val initialTime = remember { draftTime.takeIf(String::isNotEmpty)?.let(LocalTime::parse) ?: LocalTime.MIDNIGHT }
        val timeState = rememberTimePickerState(initialHour = initialTime.hour, initialMinute = initialTime.minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = { showTime = false },
            title = { Text("选择$momentLabel", fontWeight = DialogTitleWeight) },
            text = { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TimePicker(state = timeState) } },
            confirmButton = { TextButton(onClick = {
                draftTime = String.format(Locale.ROOT, "%02d:%02d", timeState.hour, timeState.minute)
                showTime = false
            }) { Text("确定") } },
            dismissButton = { TextButton(onClick = { showTime = false }) { Text("取消", fontWeight = SecondaryActionWeight) } },
            containerColor = MaterialTheme.colorScheme.surface,
        )
    }
}
