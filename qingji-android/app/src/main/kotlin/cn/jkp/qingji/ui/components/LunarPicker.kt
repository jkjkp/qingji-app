package cn.jkp.qingji.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.calendar.CalendarLookup
import cn.jkp.qingji.domain.calendar.LunarCalendar
import cn.jkp.qingji.domain.calendar.LunarMonth
import cn.jkp.qingji.domain.calendar.dayName
import java.time.LocalDate

/** 公历、农历共用同一个选中日。仅主动从公历切入农历时查询该日，不上传滑动过程。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DualDatePicker(state: DatePickerState) {
    val date = state.selectedDateMillis?.toPickerDate()
    val value = date?.let(LunarCalendar::from)
    var lunar by rememberSaveable { mutableStateOf(false) }
    var requested by remember { mutableStateOf<LocalDate?>(null) }
    var status by remember(date) { mutableStateOf("") }
    val context = LocalContext.current
    LaunchedEffect(requested, date) {
        if (date != null && requested == date) {
            status = try {
                CalendarLookup(context).lookup(date).source
            } catch (e: IllegalArgumentException) { e.message.orEmpty() }
            requested = null
        }
    }
    Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton({ lunar = false; requested = null }) { Text(if (lunar) "公历" else "✓ 公历") }
        TextButton({ if (!lunar) requested = date; lunar = true }, enabled = value != null) {
            Text(if (lunar) "✓ 农历" else "农历")
        }
        Text(when {
            value == null -> if (date == null) "请先选择日期" else LunarCalendar.RANGE_ERROR
            lunar -> "公历 $date"
            else -> "农历 ${value.label}"
        }, style = MaterialTheme.typography.bodySmall)
    }
    if (lunar && value != null) {
        LunarPicker(requireNotNull(date)) {
            requested = null
            state.selectedDateMillis = it.toPickerMillis()
            state.displayedMonthMillis = it.withDayOfMonth(1).toPickerMillis()
        }
        Text(if (requested != null) "正在核对农历日期…" else status.ifEmpty { "本地历表" }, Modifier.padding(start = 20.dp, bottom = 8.dp),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        DatePicker(state, title = null, headline = null, showModeToggle = false,
            colors = DatePickerDefaults.colors(containerColor = MaterialTheme.colorScheme.surface))
    }
}

@Composable
private fun LunarPicker(date: LocalDate, select: (LocalDate) -> Unit) {
    val value = requireNotNull(LunarCalendar.from(date))
    val row = value.month
    fun available(year: Int) = LunarCalendar.year(year).filter {
        it.start <= LunarCalendar.last && it.date(it.length) >= LunarCalendar.first
    }
    fun move(to: LunarMonth) {
        select(to.date(minOf(value.day, to.length)).coerceIn(LunarCalendar.first, LunarCalendar.last))
    }
    Column(Modifier.padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            PickerMenu("${row.year}年", (1900..2100).toList(), { "${it}年" }) { year ->
                val months = available(year)
                move(months.find { it.month == row.month && it.leap == row.leap }
                    ?: months.minBy { kotlin.math.abs(it.month - row.month) })
            }
            PickerMenu(row.name, available(row.year), { it.name }, ::move)
        }
        for (week in (1..row.length).chunked(6)) {
            Row(Modifier.fillMaxWidth()) {
                week.forEach { day ->
                    val target = row.date(day)
                    val selected = day == value.day
                    TextButton({ select(target) }, Modifier.weight(1f),
                        enabled = target in LunarCalendar.first..LunarCalendar.last,
                        colors = ButtonDefaults.textButtonColors(
                            containerColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                            contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                        ), contentPadding = PaddingValues(0.dp)) {
                        Text(dayName(day), style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (week.size < 6) Spacer(Modifier.weight((6 - week.size).toFloat()))
            }
        }
    }
}

@Composable
private fun <T> PickerMenu(title: String, options: List<T>, name: (T) -> String, choose: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ open = true }) { Text("$title ▾") }
        if (open) {
            val list = androidx.compose.foundation.lazy.rememberLazyListState(
                initialFirstVisibleItemIndex = (options.indexOfFirst { name(it) == title } - 2).coerceAtLeast(0))
            androidx.compose.ui.window.Dialog({ open = false }) {
                Surface(shape = MaterialTheme.shapes.large) {
                    androidx.compose.foundation.lazy.LazyColumn(Modifier.width(216.dp).heightIn(max = 360.dp), state = list) {
                        items(options.size) { i ->
                            val item = options[i]
                            DropdownMenuItem(text = { Text(name(item)) }, onClick = { open = false; choose(item) })
                        }
                    }
                }
            }
        }
    }
}
