package cn.jkp.qingji.ui.tasks

import cn.jkp.qingji.ui.components.keyboardTap
import cn.jkp.qingji.ui.components.QingjiBarTitle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import cn.jkp.qingji.data.settings.reminderDefaults
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.keepPoint
import cn.jkp.qingji.domain.task.mergeIntoPoint
import cn.jkp.qingji.domain.task.reminderPlanForEditor
import kotlinx.coroutines.flow.map
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.components.deletion.QingjiDeleteButton
import cn.jkp.qingji.data.task.TaskDetailsInput
import cn.jkp.qingji.data.task.TaskEntity
import cn.jkp.qingji.data.task.TaskStyle
import cn.jkp.qingji.data.task.calendarConflicts
import cn.jkp.qingji.domain.task.CalendarDraft
import cn.jkp.qingji.domain.task.RepeatRule
import cn.jkp.qingji.domain.task.TaskSchedule
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.rememberAppContainer
import cn.jkp.qingji.ui.components.QingjiBackButton
import cn.jkp.qingji.ui.components.QingjiTextField
import cn.jkp.qingji.ui.components.ReminderOptions
import cn.jkp.qingji.ui.components.InlineNotice
import cn.jkp.qingji.ui.components.TaskDateTimeRow
import cn.jkp.qingji.ui.theme.sectionTitle
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TaskEditor(
    task: TaskEntity?,
    saving: Boolean,
    onDismiss: () -> Unit,
    onSave: (TaskDetailsInput, (String) -> Unit) -> Unit,
    onDelete: (() -> Unit)?,
    modifier: Modifier = Modifier,
    fullPage: Boolean = false,
    showDetails: Boolean = false,
    draft: CalendarDraft? = null,
    focusTitleOnOpen: Boolean = true,
) {
    val initialIsRange = if (draft != null) {
        draft.start != null && draft.due != null && draft.start != draft.due
    } else {
        // 仅开始的记录（例如「三点后可取」）没有截止，打开再保存也应保留这个条件。
        task?.startDate != null
    }
    var isRange by rememberSaveable(task?.id) { mutableStateOf(initialIsRange) }
    var title by rememberSaveable(task?.id) { mutableStateOf(task?.title.orEmpty()) }
    var note by rememberSaveable(task?.id) { mutableStateOf(task?.note.orEmpty()) }
    var startDate by rememberSaveable(task?.id) {
        mutableStateOf(if (initialIsRange) (draft?.start?.toLocalDate()?.toString() ?: task?.startDate.orEmpty()) else "")
    }
    var startTime by rememberSaveable(task?.id) {
        mutableStateOf(if (initialIsRange) (draft?.start?.toLocalTime()?.toString() ?: task?.startTime.orEmpty()) else "")
    }
    var dueDate by rememberSaveable(task?.id) {
        mutableStateOf(
            if (initialIsRange) (draft?.due?.toLocalDate()?.toString() ?: task?.dueDate.orEmpty())
            else (draft?.due?.toLocalDate()?.toString() ?: draft?.start?.toLocalDate()?.toString()
                ?: task?.dueDate ?: task?.startDate.orEmpty())
        )
    }
    var dueTime by rememberSaveable(task?.id) {
        mutableStateOf(
            if (initialIsRange) (draft?.due?.toLocalTime()?.toString() ?: task?.dueTime.orEmpty())
            else (draft?.due?.toLocalTime()?.toString() ?: draft?.start?.toLocalTime()?.toString()
                ?: (if (task?.dueDate != null) task.dueTime else task?.startTime).orEmpty())
        )
    }
    var rule by rememberSaveable(task?.id) { mutableStateOf(task?.repeatRule) }
    val today = Instant.ofEpochMilli(SystemTimeProvider.nowMillis()).atZone(ZoneId.systemDefault()).toLocalDate()
    val context = LocalContext.current
    val defaults by remember(context) {
        context.reminderDefaults.map { it ?: ReminderPlan.legacy(true, true) }
    }.collectAsState(initial = null)
    val original = remember(task?.id) {
        task?.let {
            it.reminderPlan?.let(ReminderPlan::decode) ?: ReminderPlan.legacy(it.startReminder, it.dueReminder)
        }
    }
    var selected by rememberSaveable(task?.id) { mutableStateOf<String?>(null) }
    var priorRange by rememberSaveable(task?.id) { mutableStateOf<String?>(null) }
    val hasStart = isRange && startDate.isNotBlank()
    val hasDue = dueDate.isNotBlank() || rule != null
    val reminders = remember(original, hasStart, hasDue, defaults, selected) {
        reminderPlanForEditor(original, task?.startDate != null, task?.dueDate != null || task?.repeatRule != null,
            hasStart, hasDue, defaults ?: ReminderPlan.legacy(true, true), selected?.let(ReminderPlan::decode))
    }
    var error by rememberSaveable(task?.id) { mutableStateOf("") }
    val repository = rememberAppContainer()?.tasks
    var typeId by rememberSaveable(task?.id) { mutableStateOf(task?.typeId) }
    val titleFocus = remember { FocusRequester() }
    LaunchedEffect(task?.id, fullPage, focusTitleOnOpen) {
        if (focusTitleOnOpen && task != null && !fullPage && draft == null) {
            withFrameNanos { }
            titleFocus.requestFocus()
        }
    }

    fun expandToRange() {
        priorRange?.let { selected = it }
        priorRange = null
        isRange = true
        if (dueDate.isNotBlank()) {
            startDate = dueDate
            startTime = dueTime
            if (dueTime.isNotBlank()) {
                val endAt = LocalDateTime.parse("${dueDate}T$dueTime").plusHours(1)
                dueDate = endAt.toLocalDate().toString()
                dueTime = endAt.toLocalTime().toString()
            }
        }
    }

    fun collapseToSingle(keepDate: String, keepTime: String, keepStart: Boolean, merge: Boolean = false) {
        if (keepDate.isNotBlank() || rule != null) {
            priorRange = reminders.encode().takeIf { hasStart && hasDue }
            selected = (if (merge) reminders.mergeIntoPoint() else reminders.keepPoint(keepStart)).encode()
        }
        isRange = false
        startDate = ""
        startTime = ""
        dueDate = keepDate
        dueTime = keepTime
    }

    fun submit() {
        val effStart = if (isRange) startDate else ""
        val effStartTime = if (isRange) startTime else ""
        val input = TaskDetailsInput(
            title, note, effStart, effStartTime, dueDate, dueTime,
            reminders.startReminder, reminders.dueReminder,
            rule, TaskStyle(typeId, false), reminderPlan = reminders.encode(),
        )
        onSave(input) { error = it }
    }
    val baselineReminders = remember(task, original, defaults) { taskBaselineReminders(task, original, defaults) }
    val dirty = task != null && taskDetailsChanged(
        task, title, note, if (isRange) startDate else "", if (isRange) startTime else "", dueDate, dueTime,
        rule, typeId, reminders.encode(), baselineReminders?.encode(),
    )
    val canSave = !saving && defaults != null && (task == null || !fullPage || dirty)
    val save: @Composable () -> Unit = {
        Button(onClick = ::submit, modifier = Modifier.fillMaxWidth(), enabled = canSave) { Text("保存") }
    }
    val content: @Composable ColumnScope.() -> Unit = {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (fullPage) QingjiBackButton(onDismiss)
            QingjiBarTitle(when {
                task == null -> "新建待办"
                showDetails -> "待办详情"
                else -> "编辑待办"
            }, Modifier.weight(1f))
            if (onDelete != null) QingjiDeleteButton("删除待办", enabled = !saving, onClick = onDelete)
        }
        QingjiTextField(title, { title = it }, "标题", Modifier.fillMaxWidth().focusRequester(titleFocus))
        QingjiTextField(note, { note = it }, "备注（可选）", Modifier.fillMaxWidth())
        Text("时间", style = MaterialTheme.typography.sectionTitle, modifier = Modifier.padding(top = 8.dp))
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column {
                if (!isRange) {
                    TaskDateTimeRow("时间", dueDate, dueTime, onDateTimeChange = { nextDate, nextTime ->
                        dueDate = nextDate
                        dueTime = nextTime
                    })
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .clickable { expandToRange() }.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("+ 设为时间段（起止）", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary)
                    }
                } else {
                    TaskDateTimeRow("开始", startDate, startTime, onDateTimeChange = { nextDate, nextTime ->
                        if (nextDate.isBlank()) {
                            collapseToSingle(dueDate, dueTime, keepStart = false)
                        } else {
                            val aligned = TaskSchedule.parse(startDate, startTime, dueDate, dueTime)
                                .withStartChanged(LocalDate.parse(nextDate), nextTime.ifEmpty { null }?.let(LocalTime::parse))
                            startDate = aligned.startDate?.toString().orEmpty()
                            startTime = aligned.startTime?.toString().orEmpty()
                            dueDate = aligned.dueDate?.toString().orEmpty()
                            dueTime = aligned.dueTime?.toString().orEmpty()
                        }
                    })
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    TaskDateTimeRow("截止", dueDate, dueTime, onDateTimeChange = { nextDate, nextTime ->
                        if (nextDate.isBlank()) {
                            collapseToSingle(startDate, startTime, keepStart = true)
                        } else {
                            val aligned = TaskSchedule.parse(startDate, startTime, dueDate, dueTime)
                                .withDueChanged(LocalDate.parse(nextDate), nextTime.ifEmpty { null }?.let(LocalTime::parse))
                            startDate = aligned.startDate?.toString().orEmpty()
                            startTime = aligned.startTime?.toString().orEmpty()
                            dueDate = aligned.dueDate?.toString().orEmpty()
                            dueTime = aligned.dueTime?.toString().orEmpty()
                        }
                    })
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .clickable {
                                val keepStart = startDate.isNotBlank()
                                collapseToSingle(
                                    if (keepStart) startDate else dueDate,
                                    if (keepStart) startTime else dueTime,
                                    keepStart, merge = true,
                                )
                            }.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("改为单点时间", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        val schedule = remember(startDate, startTime, dueDate, dueTime) {
            TaskSchedule.parse(startDate, startTime, dueDate, dueTime)
        }
        // 冲突校验属于上方时间卡片，紧邻卡片显示，避免被「提醒」行隔开后失去归属。
        if (repository != null && isRange && startDate.isNotBlank() && dueDate.isNotBlank() &&
            startTime.isNotBlank() && dueTime.isNotBlank() && task?.completedTime == null) {
            val range = CalendarDraft(LocalDateTime.parse("${startDate}T$startTime"), LocalDateTime.parse("${dueDate}T$dueTime"))
            val conflicts by remember(repository, range, rule, today, task?.id) {
                repository.calendarConflicts(task?.id, range, rule?.let(RepeatRule::decode), today)
            }.collectAsState(emptyList())
            if (conflicts.isNotEmpty()) {
                val hint = if (rule == null) "" else "（从下一次起 31 天内）"
                ConflictNotice("时间冲突$hint · ${conflicts.joinToString("、")}，仍可保存")
            }
        }
        ReminderOptions(reminders, hasStart, hasDue, title, rule != null, singleMode = !isRange, schedule = schedule) {
            if (reminders != it) priorRange = null
            selected = it.encode()
        }
        if (task != null && reminders.items.any { it.anchor == "fixed" } &&
            (task.startDate.orEmpty() != startDate || task.startTime.orEmpty() != startTime ||
                task.dueDate.orEmpty() != dueDate || task.dueTime.orEmpty() != dueTime)) {
            InlineNotice("指定日期的提醒会保留原时间，可在提醒中调整。")
        }
        if (repository != null) {
            TaskStyleEditor(repository, typeId) { typeId = it }
        }
        if (task?.repeatRule != null) InlineNotice("修改将应用于整组重复待办")
        val repeatStart = (startDate.ifBlank { dueDate }).takeIf { it.isNotEmpty() }?.let(LocalDate::parse) ?: today
        RepeatEditor(rule, repeatStart, dueTime, today, dueDate.takeIf { it.isNotEmpty() }?.let(LocalDate::parse) ?: repeatStart) { next ->
            rule = next
        }
        if (task != null && rule != null && rule == task.repeatRule) RepeatHistory(task.id, RepeatRule.decode(checkNotNull(rule)), today)
        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
        if (!fullPage) save()
    }
    if (fullPage) {
        TaskEditorPage(modifier = modifier, onBack = onDismiss, footer = save, content = content)
    } else {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            containerColor = MaterialTheme.colorScheme.surface,
            sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
        ) {
            Column(
                Modifier.fillMaxWidth().keyboardTap().verticalScroll(rememberScrollState()).imePadding()
                    .padding(horizontal = 24.dp).padding(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = content,
            )
        }
    }
}
