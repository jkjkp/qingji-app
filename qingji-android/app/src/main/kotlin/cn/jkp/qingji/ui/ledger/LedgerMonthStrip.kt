package cn.jkp.qingji.ui.ledger

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.components.ChevronDirection
import cn.jkp.qingji.ui.components.QingjiChevron
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.metadata
import java.time.YearMonth

@Composable
internal fun LedgerMonthStrip(
    month: YearMonth,
    count: Long,
    currentMonth: YearMonth,
    onMonthChange: (YearMonth) -> Unit,
) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val date = "${month.year}年${month.monthValue}月"
    val total = "共 $count 笔"
    val away = month != currentMonth
    val titleStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
    val countStyle = MaterialTheme.typography.metadata
    val actionStyle = MaterialTheme.typography.labelLarge
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    fun width(text: String, style: TextStyle) = with(density) { measurer.measure(text, style).size.width.toDp() }

    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = QingjiSpacing.PageHorizontal)) {
        // 按实测字宽换行，避免宽笔数或系统大字号把「回本月」挤出行外。
        val labelWidth = width(date, titleStyle) + 20.dp + 8.dp + width(total, countStyle)
        val actionsWidth = if (away) maxOf(48.dp, width("回本月", actionStyle) + 12.dp) else 0.dp
        val stacked = labelWidth + actionsWidth + 4.dp > maxWidth
        Column {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "选择月份") { picking = true },
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(date, style = titleStyle)
                    QingjiChevron(Modifier.size(16.dp), ChevronDirection.Down, "选择月份")
                }
                Text(total, Modifier.padding(start = 8.dp).weight(1f), style = countStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!stacked) MonthActions(month, currentMonth, onMonthChange)
            }
            if (stacked) Row(Modifier.align(Alignment.End)) { MonthActions(month, currentMonth, onMonthChange) }
        }
    }
    if (picking) LedgerMonthSheet(
        month, currentMonth,
        onDismiss = { picking = false },
        onSelect = { picking = false; onMonthChange(it) },
    )
}

@Composable
private fun MonthActions(month: YearMonth, currentMonth: YearMonth, onMonthChange: (YearMonth) -> Unit) {
    // 2026-12-28 移除左右翻月箭头，换月走「年月 ∨」面板；非本月保留一键回本月。
    if (month != currentMonth) {
        Text(
            "回本月",
            Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                .clickable(role = Role.Button) { onMonthChange(currentMonth) }
                .padding(horizontal = 6.dp).wrapContentSize(),
            style = MaterialTheme.typography.labelLarge,
        )
    }
}
