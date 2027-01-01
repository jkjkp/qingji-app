package cn.jkp.qingji.ui.tasks

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.calendar.*
import cn.jkp.qingji.domain.task.PeriodKind
import cn.jkp.qingji.domain.task.RepeatRule
import cn.jkp.qingji.ui.components.OptionItem
import java.time.LocalDate
import java.time.LocalTime

internal fun lunarOptions(
    date: LocalDate, time: String, selected: RepeatRule?, choose: (RepeatRule) -> Unit,
): List<OptionItem> {
    val lunar = LunarCalendar.from(date) ?: return emptyList()
    return listOf(PeriodKind.MONTHLY, PeriodKind.YEARLY).map { period ->
        val monthly = period == PeriodKind.MONTHLY
        val pattern = when {
            monthly -> LunarPattern(0, LeapPolicy.BOTH)
            lunar.month.leap -> LunarPattern(lunar.month.month, LeapPolicy.LEAP)
            else -> LunarPattern(lunar.month.month, LeapPolicy.REGULAR)
        }
        OptionItem("${period.label}（农历）", selected?.period == period && selected.lunar != null,
            description = if (monthly) "可选初一、十五等多个日期" else "农历${lunar.label}，可调整") {
            choose(RepeatRule(period, date, setOf(lunar.day),
                time.takeIf { it.isNotEmpty() }?.let { setOf(LocalTime.parse(it)) }.orEmpty(), lunar = pattern))
        }
    }
}

@Composable
internal fun LunarRepeatOptions(rule: RepeatRule, today: LocalDate, change: (RepeatRule) -> Unit) {
    val lunar = requireNotNull(rule.lunar)
    var picking by remember { mutableStateOf(false) }
    val days = rule.days
    if (!lunar.monthly) {
        Row {
            TextButton({ picking = true }) { Text("月份 · ${monthName(lunar.month)} ▾") }
            DropdownMenu(picking, onDismissRequest = { picking = false }) {
                for (month in 1..12) DropdownMenuItem(text = { Text(monthName(month)) }, onClick = {
                    change(rule.copy(lunar = lunar.copy(month = month)))
                    picking = false
                })
            }
            TextButton({ change(rule.copy(days = setOf(0), lunar = LunarPattern(12, LeapPolicy.PREFER_LEAP))) }) {
                Text("设为除夕")
            }
        }
    }
    Text(if (lunar.monthly) "农历日期（可多选）" else "农历日期", style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (day in 1..31) {
            val key = day % 31
            FilterChip(key in days, {
                val next = when {
                    !lunar.monthly -> setOf(key)
                    key !in days -> days + key
                    days.size > 1 -> days - key
                    else -> days
                }
                change(rule.copy(days = next))
            }, label = { Text(dayName(key)) })
        }
    }
    Text("闰月处理", style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        LeapPolicy.entries.filter { !lunar.monthly || it in listOf(LeapPolicy.BOTH, LeapPolicy.REGULAR) }.forEach {
            FilterChip(lunar.leap == it, { change(rule.copy(lunar = lunar.copy(leap = it))) }, label = { Text(it.label) })
        }
    }
    if (30 in days) FilterChip(lunar.clamp, { change(rule.copy(lunar = lunar.copy(clamp = !lunar.clamp))) },
        label = { Text(if (lunar.clamp) "小月按月末" else "小月跳过，点按改为月末") })
    val next = remember(rule, today) {
        lunar.dates(maxOf(today, rule.anchor), rule.end, days).take(3).joinToString("、")
    }
    Text(if (next.isNotEmpty()) "接下来 · $next" else if (rule.end == null) "历表截至 2100 年，范围内无后续日期"
        else "结束日前无后续日期", style = MaterialTheme.typography.bodySmall)
}
