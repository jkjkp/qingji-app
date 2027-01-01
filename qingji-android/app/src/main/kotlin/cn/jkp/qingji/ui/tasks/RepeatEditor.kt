package cn.jkp.qingji.ui.tasks

import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.ChevronDirection
import cn.jkp.qingji.ui.components.OptionItem
import cn.jkp.qingji.ui.components.OptionSheet
import cn.jkp.qingji.ui.components.QingjiChevron
import cn.jkp.qingji.ui.components.QingjiIcon
import cn.jkp.qingji.ui.components.QingjiIconButton
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.task.*
import java.time.*
import kotlinx.coroutines.launch
import cn.jkp.qingji.requireAppContainer

@Composable
internal fun RepeatEditor(raw: String?, start: LocalDate, dueTime: String, today: LocalDate = start, lunarDate: LocalDate = start, change: (String?) -> Unit) {
    val ctx = LocalContext.current
    val rule = raw?.let(RepeatRule::decode)
    var sheet by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable {
            focus.clearFocus()
            sheet = true
        }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("重复", style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.width(16.dp))
        Text(
            rule?.label ?: "不重复", Modifier.weight(1f), textAlign = TextAlign.End,
            color = if (rule == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyMedium,
        )
        QingjiChevron(Modifier.padding(start = 8.dp).size(20.dp))
    }
    if (sheet) {
        OptionSheet(
            title = "重复",
            onDismiss = { sheet = false },
            groups = listOf(
                listOf(OptionItem("不重复", rule == null, onClick = { change(null); sheet = false })),
                PeriodKind.entries.map { period ->
                    OptionItem(
                        label = period.label,
                        selected = rule?.period == period && rule.lunar == null,
                        description = when (period) {
                            PeriodKind.DAILY -> "可添加时刻，未添加按全天重复"
                            PeriodKind.WEEKLY -> "可选星期与时刻"
                            PeriodKind.MONTHLY -> "可选每月日期与时刻"
                            PeriodKind.YEARLY -> "按首次日期每年重复"
                        },
                        onClick = {
                            change(RepeatRule(period, start, times = if (dueTime.isEmpty()) emptySet() else setOf(LocalTime.parse(dueTime))).encode())
                            sheet = false
                        },
                    )
                } + lunarOptions(lunarDate, dueTime, rule) { change(it.encode()); sheet = false },
            ),
        )
    }
    if (rule == null) return
    fun pick(initial: LocalDate, apply: (LocalDate) -> Unit) {
        DatePickerDialog(ctx,{ _,y,m,d -> apply(LocalDate.of(y,m+1,d)) },initial.year,initial.monthValue-1,initial.dayOfMonth).apply {
            if (rule.lunar != null) {
                val zone = ZoneId.systemDefault()
                datePicker.minDate = cn.jkp.qingji.domain.calendar.LunarCalendar.first.atStartOfDay(zone).toInstant().toEpochMilli()
                datePicker.maxDate = cn.jkp.qingji.domain.calendar.LunarCalendar.last.atStartOfDay(zone).toInstant().toEpochMilli()
            }
        }.show()
    }
    Row {
        TextButton(onClick = { pick(rule.anchor) { day -> change(rule.copy(anchor=day,end=rule.end?.takeIf { it >= day }).encode()) } }) {
            Text(if (rule.lunar == null) "首次 ${rule.anchor}" else "从 ${rule.anchor} 起")
        }
        TextButton(onClick = {
            if (rule.end != null) change(rule.copy(end=null).encode())
            else pick(rule.anchor) { day -> if (day >= rule.anchor) change(rule.copy(end=day).encode()) }
        }) {
            if (rule.end == null) Text("添加结束日") else {
                Text("至 ${rule.end}")
                QingjiIcon(ActionIcon.Close, "移除结束日", size = 18.dp)
            }
        }
    }
    if (rule.lunar != null) LunarRepeatOptions(rule, today) { change(it.encode()) }
    else if (rule.period != PeriodKind.DAILY) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("按次数完成",Modifier.weight(1f))
            Switch(rule.quota != null,{ change(rule.copy(quota=if(it) 1 else null,days=emptySet(),times=emptySet()).encode()) })
        }
        if (rule.quota != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                QingjiIconButton(ActionIcon.Minus, "减少次数", enabled = rule.quota > 1) {
                    change(rule.copy(quota = rule.quota - 1).encode())
                }
                Text("${rule.period.label} ${rule.quota} 次")
                QingjiIconButton(ActionIcon.Add, "增加次数") {
                    change(rule.copy(quota = rule.quota + 1).encode())
                }
            }
            return
        }
    }
    val weekly = rule.period == PeriodKind.WEEKLY
    if (rule.lunar == null && (weekly || rule.period == PeriodKind.MONTHLY)) {
        Text(if (weekly) "重复星期（默认周一）" else "每月日期（默认 1 日）",style=MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (day in 1..(if (weekly) 7 else 31)) {
                val active = day in rule.days
                FilterChip(active, { change(rule.copy(days=if (active) rule.days-day else rule.days+day).encode()) },
                    label = { Text(if (weekly) "一二三四五六日"[day-1].toString() else "$day") })
            }
        }
    }
    FlowRow {
        rule.times.sorted().forEach { time ->
            TextButton(onClick = { change(rule.copy(times=rule.times-time).encode()) }) {
                Text("$time")
                QingjiIcon(ActionIcon.Close, "移除时刻 $time", size = 18.dp)
            }
        }
        TextButton(onClick = { TimePickerDialog(ctx,{ _,h,m ->
            change(rule.copy(times=rule.times+LocalTime.of(h,m)).encode())
        },9,0,true).show() }) {
            QingjiIcon(ActionIcon.Add, size = 20.dp)
            Text("添加时刻")
        }
    }
    if (rule.times.isEmpty()) Text("未添加时刻，按全天重复",style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun RepeatHistory(id: Long, rule: RepeatRule, today: LocalDate) {
    val ctx = LocalContext.current
    val repo = requireAppContainer().tasks
    val marks by remember(repo) { repo.completions() }.collectAsState(emptyList())
    val scope = rememberCoroutineScope()
    if (rule.quota != null) {
        val latest = marks.firstOrNull { it.taskId == id && it.slot.startsWith("Q:") }
        if (latest != null) TextButton({ scope.launch { repo.quota(id,latest.slot.removePrefix("Q:"),true) } }) { Text("撤销最近一次完成") }
        return
    }
    var date by remember { mutableStateOf(minOf(today,rule.end ?: today)) }
    TextButton(onClick = {
        DatePickerDialog(ctx,{ _,y,m,d -> date = LocalDate.of(y,m+1,d) },date.year,date.monthValue-1,date.dayOfMonth).show()
    }) { Text("补勾或撤销 · $date") }
    val slots = rule.slots(date)
    if (slots.isEmpty()) Text("当天无计划",style = MaterialTheme.typography.bodySmall)
    for (slot in slots) Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Checkbox(marks.any { it.taskId == id && it.slot == slot }, { checked -> scope.launch { repo.mark(id,slot,checked) } },enabled = date <= today)
        Text(slot)
    }
}
