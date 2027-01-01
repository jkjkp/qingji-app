package cn.jkp.qingji.ui.tasks.week

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import cn.jkp.qingji.data.settings.WeekViewStore
import cn.jkp.qingji.domain.task.WeekEntry
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.jkp.qingji.data.task.TaskCompletion
import cn.jkp.qingji.data.task.TaskEntity
import cn.jkp.qingji.data.task.TaskRepository
import cn.jkp.qingji.data.task.TaskWeek
import cn.jkp.qingji.data.task.WeekSummary
import cn.jkp.qingji.ui.components.ChevronDirection
import cn.jkp.qingji.ui.components.QingjiChevron
import cn.jkp.qingji.ui.components.toPickerDate
import cn.jkp.qingji.ui.components.toPickerMillis
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.metadata
import cn.jkp.qingji.ui.theme.SecondaryActionWeight
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll

private val firstMonday = LocalDate.of(1900, 1, 1)
internal enum class Mode(val label: String, val unit: ChronoUnit) {
    DAY("日", ChronoUnit.DAYS), WEEK("周", ChronoUnit.WEEKS), MONTH("月", ChronoUnit.MONTHS);

    val pages get() = unit.between(firstMonday, LocalDate.of(2100, 12, 31)).toInt() + 1
    fun pageOf(day: LocalDate) = unit.between(firstMonday, day).toInt().coerceIn(0, pages - 1)
    fun first(page: Int) = firstMonday.plus(page.toLong(), unit)
    fun length(day: LocalDate) = when (this) {
        DAY -> 1
        WEEK -> 7
        MONTH -> day.lengthOfMonth()
    }
}

internal val axisWidth = 42.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WeekScreen(
    repository: TaskRepository,
    tasks: List<TaskEntity>,
    marks: Map<Long, List<TaskCompletion>>,
    today: LocalDate,
    zone: ZoneId,
    preferences: WeekViewStore,
    onDayTask: (Long) -> Unit,
    header: CalendarHeader,
    onEdit: OpenSchedule,
) {
    val types by remember(repository) { repository.types() }.collectAsState(emptyList())
    var mode by rememberSaveable { mutableStateOf(Mode.WEEK) }
    val selection = rememberSaveable { mutableStateOf(today) }
    var anchor by selection
    var menu by remember { mutableStateOf(false) }
    var showLunar by rememberSaveable { mutableStateOf(true) }
    val timeGrid by preferences.grid.collectAsState()
    var viewing by remember { mutableStateOf<WeekEntry?>(null) }
    val navigation = if (mode == Mode.WEEK) remember(timeGrid) { WeekNavigation(selection, timeGrid) } else null
    val pager = navigation?.dates ?: key(mode) { rememberPagerState(initialPage = mode.pageOf(anchor)) { mode.pages } }
    val page = if (navigation != null) mode.pageOf(anchor) else pager.currentPage
    val scope = rememberCoroutineScope()
    val first = mode.first(page)
    val last = first.plusDays(mode.length(first) - 1L)
    val focus = anchor.takeIf { it in first..last } ?: today.takeIf { it in first..last } ?: first
    var pickDate by rememberSaveable { mutableStateOf(false) }
    var jump by remember { mutableIntStateOf(0) }
    fun move(target: Int) {
        if (navigation != null) scope.launch { navigation.step(target) }
        else scope.launch { pager.animateScrollToPage(target) }
    }
    fun pick(date: LocalDate) {
        if (navigation != null) navigation.select(date)
        else {
            anchor = date
            move(mode.pageOf(date))
        }
    }
    val range = when {
        mode == Mode.DAY -> "${first.monthValue}月${first.dayOfMonth}日"
        first.year != last.year -> "${first.year}–${last.year}年"
        first.month != last.month -> "${first.year}年${first.monthValue}–${last.monthValue}月"
        else -> "${first.year}年${first.monthValue}月"
    }
    val window = LocalWindowInfo.current.containerSize
    val inlineSwitch = with(LocalDensity.current) {
        mode == Mode.WEEK && window.width > window.height && window.width.toDp() >= 600.dp
    }
    val changeGrid: (Boolean) -> Unit = { enabled -> scope.launch { preferences.setGrid(enabled) } }
    header {
        Box {
            TextButton({ menu = true }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                Text("${mode.label}视图", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                QingjiChevron(Modifier.size(16.dp), ChevronDirection.Down, "切换日历视图")
            }
            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(if (showLunar) "隐藏农历" else "显示农历") },
                    onClick = { showLunar = !showLunar; menu = false })
                Mode.entries.forEach { target ->
                    DropdownMenuItem(text = { Text("${target.label}视图") }, onClick = {
                        anchor = focus
                        mode = target
                        menu = false
                    })
                }
            }
        }
    }
    CalendarToolbar(range, onPick = { pickDate = true }) {
        if (inlineSwitch) WeekSwitch(timeGrid, changeGrid)
        TextButton({ pick(today); jump++ }) { Text("今天", fontSize = 14.sp) }
    }
    if (pickDate) {
        val initial = focus
        val picker = rememberDatePickerState(initialSelectedDateMillis = initial.toPickerMillis())
        DatePickerDialog(onDismissRequest = { pickDate = false }, confirmButton = {
            TextButton({
                picker.selectedDateMillis?.let { pick(it.toPickerDate()) }
                pickDate = false
            }, enabled = picker.selectedDateMillis != null) { Text("确定") }
        }, dismissButton = { TextButton({ pickDate = false }) { Text("取消", fontWeight = SecondaryActionWeight) } }) {
            Column(Modifier.weight(1f, false).verticalScroll(rememberScrollState())) {
                cn.jkp.qingji.ui.components.DualDatePicker(picker)
            }
        }
    }
    val onView: (WeekEntry) -> Unit = { viewing = it }
    CompositionLocalProvider(LocalLunarLabels provides showLunar) {
        if (navigation != null) {
            val weeks = mutableMapOf<Int, TaskWeek>()
            // 以周页为键复用相邻页，滑过周日时无需临时重新展开重复待办。
            for (index in maxOf(0, page - 1)..minOf(mode.pages - 1, page + 1)) key(index) {
                val week by produceState<TaskWeek?>(null, tasks, marks, types) {
                    value = repository.calendar(Mode.WEEK.first(index), 7, types, tasks, marks)
                }
                week?.let { weeks[index] = it }
            }
            CalendarPage(first, mode, today, zone, weeks[page], jump, navigation, weeks,
                if (inlineSwitch) null else changeGrid, {}, onDayTask, onView, onEdit)
        } else {
            HorizontalPager(pager, Modifier.fillMaxSize().testTag("calendarPager"), key = { "${mode.name}-$it" }) { index ->
                val start = mode.first(index)
                val week by produceState<TaskWeek?>(null, start, tasks, marks, types) {
                    value = repository.calendar(start, mode.length(start), types, tasks, marks)
                }
                week?.let {
                    CalendarPage(start, mode, today, zone, it, jump, null, emptyMap(), null,
                        { date -> anchor = date; mode = Mode.DAY }, onDayTask, onView, onEdit)
                }
            }
        }
    }
    viewing?.let { entry ->
        tasks.firstOrNull { it.id == entry.id }?.let { task ->
            CalendarDetails(entry, task, onClose = { viewing = null }) {
                viewing = null
                onEdit(entry.id, null)
            }
        }
    }
}

private data class DayList(val title: String, val entries: List<WeekEntry>)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CalendarPage(
    start: LocalDate, mode: Mode, today: LocalDate, zone: ZoneId, week: TaskWeek?, jump: Int,
    navigation: WeekNavigation?, weeks: Map<Int, TaskWeek>, onGrid: ((Boolean) -> Unit)?,
    onDay: (LocalDate) -> Unit, onDayTask: (Long) -> Unit, onView: (WeekEntry) -> Unit, onEdit: OpenSchedule,
) {
    val days = remember(start, mode) { List(mode.length(start)) { start.plusDays(it.toLong()) } }
    var openDay by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    var list by remember { mutableStateOf<DayList?>(null) }
    val summary: @Composable () -> Unit = {
        if (week == null) Spacer(Modifier.height(36.dp))
        else {
            val floating = week.days[null].orEmpty()
            val open = { list = DayList("未安排", floating) }
            if (mode == Mode.WEEK) WeekStats(week, today in days, open)
            else SummaryBar(week.summary, if (today in days) "本${mode.label}" else "该${mode.label}", floating.isNotEmpty(), open)
        }
    }
    val group: (List<WeekEntry>) -> Unit = { list = DayList("重叠时段 · ${it.size} 项", it) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxHeight < 320.dp
        Column(Modifier.fillMaxSize()) {
            if (navigation != null) {
                WeekPagers(navigation, weeks, today, zone, jump, compact, summary, onGrid,
                    { openDay = it }, onView, group, onEdit)
            } else if (mode == Mode.MONTH) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    summary()
                    MonthGrid(days, today, requireNotNull(week), onDay)
                }
            } else {
                if (!compact) summary()
                GridDates(days, today, requireNotNull(week)) { openDay = it }
                WeekTimeGrid(days, today, zone, week.days, jump, if (compact) summary else null,
                    onView, group, onEdit)
            }
        }
    }
    // 仅保存日期，详情改期或删除后始终从最新日历取该日的条目。
    openDay?.let { day ->
        DayAgendaSheet(day, week?.days?.get(day).orEmpty(), onDayTask, onClose = { openDay = null })
    }
    list?.let { current ->
        ModalBottomSheet(onDismissRequest = { list = null }, containerColor = MaterialTheme.colorScheme.surface,
            sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(current.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { list = null }) { Text("关闭", fontWeight = SecondaryActionWeight) }
            }
            AgendaList(current.entries) { entry -> list = null; onView(entry) }
        }
    }
}

internal fun durationText(minutes: Long) = when {
    minutes < 60 -> "${minutes}分"
    minutes % 60 == 0L -> "${minutes / 60}小时"
    else -> "${minutes / 60}时${minutes % 60}分"
}

@Composable
private fun SummaryBar(summary: WeekSummary, period: String, hasFloating: Boolean, onFloating: () -> Unit) {
    val duration = durationText(summary.minutes)
    Row(Modifier.fillMaxWidth().padding(horizontal = QingjiSpacing.PageHorizontal)
        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(14.dp)).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        listOf("${period}待办" to summary.total.toString(), "已完成" to summary.completed.toString(),
            "计划时长" to duration).forEach { (label, value) ->
            Column(Modifier.weight(if (label == "计划时长") 1.5f else 1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(label, style = MaterialTheme.typography.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(value, style = MaterialTheme.typography.titleMedium)
            }
        }
        if (hasFloating) TextButton(onFloating) { Text("未安排") }
    }
}
