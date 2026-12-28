package cn.jkp.qingji.ui.ledger

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.components.ChevronDirection
import cn.jkp.qingji.ui.components.DateStepButton
import cn.jkp.qingji.ui.components.QingjiChevron
import cn.jkp.qingji.ui.theme.QingjiRadius
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.SecondaryActionWeight
import java.time.YearMonth

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LedgerMonthSheet(
    month: YearMonth,
    currentMonth: YearMonth,
    onDismiss: () -> Unit,
    onSelect: (YearMonth) -> Unit,
) {
    // 面板内的年份只用于浏览，点选具体月份后才切换流水。
    var year by rememberSaveable { mutableIntStateOf(month.year) }
    var choosingYear by rememberSaveable { mutableStateOf(false) }
    val first = if (choosingYear) (year - 1) / 12 * 12 + 1 else 1
    val last = if (choosingYear) minOf(9999, first + 11) else 12
    val style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
        containerColor = colors.surface,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = QingjiSpacing.PageHorizontal).padding(bottom = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (choosingYear) "选择年份" else "选择月份", Modifier.weight(1f), style = style)
                TextButton(onClick = onDismiss) { Text("取消", fontWeight = SecondaryActionWeight) }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                DateStepButton(if (choosingYear) "上一组年份" else "上一年", true, if (choosingYear) first > 1 else year > 1) {
                    year = if (choosingYear) first - 1 else year - 1
                }
                Row(
                    Modifier.weight(1f).heightIn(min = 48.dp).clickable(role = Role.Button) { choosingYear = !choosingYear },
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (choosingYear) "$first – ${last}年" else "${year}年",
                        Modifier.weight(1f, fill = false), style = style, textAlign = TextAlign.Center,
                    )
                    QingjiChevron(Modifier.size(16.dp), ChevronDirection.Down, if (choosingYear) "返回选月" else "选择年份")
                }
                DateStepButton(if (choosingYear) "下一组年份" else "下一年", false, if (choosingYear) last < 9999 else year < 9999) {
                    year = if (choosingYear) last + 1 else year + 1
                }
            }
            PeriodGrid(first..last, choosingYear,
                selected = if (choosingYear) year else month.monthValue.takeIf { year == month.year },
                today = if (choosingYear) currentMonth.year else currentMonth.monthValue.takeIf { year == currentMonth.year },
            ) { number ->
                if (choosingYear) {
                    year = number
                    choosingYear = false
                } else onSelect(YearMonth.of(year, number))
            }
            TextButton(onClick = { onSelect(currentMonth) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Text("回到本月")
            }
        }
    }
}

@Composable
private fun PeriodGrid(range: IntRange, years: Boolean, selected: Int?, today: Int?, onPick: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.labelLarge
    val sample = if (years) "8888" else "12月"
    val labelWidth = rememberTextMeasurer().measure(sample, style).size.width
    val cell = maxOf(48.dp, with(LocalDensity.current) { labelWidth.toDp() } + 12.dp)
    val gap = 6.dp
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = gap)) {
        val columns = when {
            maxWidth >= cell * 4 + gap * 3 -> 4
            maxWidth >= cell * 3 + gap * 2 -> 3
            else -> 2
        }
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(gap)) {
            for (row in range.chunked(columns)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    for (n in row) {
                        val chosen = n == selected
                        Surface(
                            selected = chosen,
                            onClick = { onPick(n) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics {
                                if (n == today) stateDescription = if (years) "今年" else "本月"
                            },
                            shape = RoundedCornerShape(QingjiRadius.Sm),
                            color = if (chosen) colors.primary else colors.background,
                            contentColor = if (chosen) colors.onPrimary else colors.onSurface,
                            border = if (n == today && !chosen) BorderStroke(1.dp, colors.onSurface) else null,
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(if (years) "$n" else "${n}月", style = style)
                            }
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
