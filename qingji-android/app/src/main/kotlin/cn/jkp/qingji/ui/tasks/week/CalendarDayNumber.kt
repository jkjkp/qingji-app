package cn.jkp.qingji.ui.tasks.week

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.theme.calendarDate

internal val LocalLunarLabels = androidx.compose.runtime.compositionLocalOf { true }

@Composable
internal fun LunarLabel(date: java.time.LocalDate) {
    if (LocalLunarLabels.current) {
        val lunar = cn.jkp.qingji.domain.calendar.LunarCalendar.from(date) ?: return
        Text(lunar.shortLabel, maxLines = 1, style = MaterialTheme.typography.labelSmall,
            color = if (lunar.festival == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary)
    }
}

@Composable
internal fun CalendarDayNumber(day: Int, today: Boolean, color: Color, modifier: Modifier, minimum: Dp) {
    val style = MaterialTheme.typography.calendarDate(today)
    // 日期单行排版，圆底受列宽限制，文字行高不受圆底限制。
    val diameter = with(LocalDensity.current) {
        maxOf(minimum, style.lineHeight.toDp(), style.fontSize.toDp() * 1.4f)
    }
    Box(Modifier.width(diameter), contentAlignment = Alignment.Center) {
        Spacer(Modifier.fillMaxWidth().aspectRatio(1f).then(modifier))
        Text(day.toString(), style = style, color = color, maxLines = 1, softWrap = false)
    }
}
