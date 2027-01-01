package cn.jkp.qingji.ui.ledger

import cn.jkp.qingji.ui.components.balanceText
import cn.jkp.qingji.ui.components.balanceColor
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.jkp.qingji.data.ledger.LedgerTotals
import cn.jkp.qingji.domain.ledger.displayMoney
import cn.jkp.qingji.ui.components.QingjiAmount
import cn.jkp.qingji.ui.components.QingjiFittedAmount
import cn.jkp.qingji.ui.components.amountStyle
import cn.jkp.qingji.ui.components.fitAmountFontSize
import cn.jkp.qingji.ui.components.measureAmountWidth
import cn.jkp.qingji.ui.components.measureLabelWidth
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign
import cn.jkp.qingji.ui.theme.amountSummary
import cn.jkp.qingji.ui.theme.expenseColor
import cn.jkp.qingji.ui.theme.incomeColor
import cn.jkp.qingji.ui.theme.metadata
import java.time.YearMonth

private val SummaryMinAmount = 13.sp
private val SummaryMaxAmount = 16.sp

private data class SummaryValue(val label: String, val text: String, val color: Color)

/** Three numbers only — wrapped by SectionCard so Classic stays flat while Dawn frames it in glass. */
@Composable
internal fun LedgerMonthSummary(totals: LedgerTotals) {
    val net = totals.net
    val values = listOf(
        SummaryValue("支出", "¥${displayMoney(totals.expense)}", expenseColor()),
        SummaryValue("收入", "¥${displayMoney(totals.income)}", incomeColor()),
        // 结余 = 收入 − 支出, same name and same sign as the statistics page, so the third
        // column never reads 「净支出 −¥5,520」 (see BalanceWording.kt).
        SummaryValue("结余", balanceText(net), balanceColor(net)),
    )
    QingjiDesign.components.SectionCard(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        BoxWithConstraints(
            Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag("ledgerSummary"),
        ) {
            val style = MaterialTheme.typography.amountSummary
            val gap = 12.dp
            val measurer = rememberTextMeasurer()
            val density = LocalDensity.current
            val columnWidth = ((maxWidth - gap * 2) / 3).coerceAtLeast(0.dp)
            val columnPx = with(density) { columnWidth.roundToPx() }
            val labelStyle = MaterialTheme.typography.metadata
            val stackedGap = 12.dp
            val stackedWidth = (maxWidth - with(density) { measureLabelWidth(labelStyle, "支出", measurer).toDp() } - stackedGap)
                .coerceAtLeast(0.dp)
            val stackedPx = with(density) { stackedWidth.roundToPx() }
            // 三栏等分：先在三栏内逐级缩小，最小字号仍放不下时改为纵向逐行，不截断金额。
            val (columns, threeColumnSize, stackedSize) = remember(
                values, maxWidth, style, labelStyle, density.density, density.fontScale, measurer,
            ) {
                val fitted = fitAmountFontSize(
                    values.map { it.text }, style, columnPx,
                    SummaryMinAmount, SummaryMaxAmount, 0.5.sp, measurer,
                )
                val fits = values.all {
                    measureAmountWidth(it.text, amountStyle(style, fitted), measurer) <= columnPx
                }
                Triple(
                    fits, fitted,
                    fitAmountFontSize(
                        values.map { it.text }, style, stackedPx,
                        SummaryMinAmount, SummaryMaxAmount, 0.5.sp, measurer,
                    ),
                )
            }
            if (columns) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                ) {
                    values.forEach { item ->
                        Stat(item.label, item.text, item.color, threeColumnSize, Modifier.weight(1f))
                    }
                }
            } else {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    values.forEach { item ->
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                item.label, style = MaterialTheme.typography.metadata,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            BoxWithConstraints(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                                QingjiFittedAmount(
                                    item.text, style, item.color,
                                    maxWidth = maxWidth, minFontSize = SummaryMinAmount,
                                    maxFontSize = stackedSize, step = 0.5.sp,
                                    textAlign = TextAlign.End,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Receipt-style close of the month, so the reader does not scroll back up to check the total. */
@Composable
internal fun LedgerMonthFooter(month: YearMonth, totals: LedgerTotals) {
    Text(
        text = "${month.monthValue} 月共 ${totals.count} 笔 · 支出 ¥${displayMoney(totals.expense)} · 月结",
        modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp),
        style = MaterialTheme.typography.metadata.copy(fontFeatureSettings = "tnum"),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun Stat(
    label: String, value: String, color: Color, fontSize: TextUnit, modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(2.dp))
        QingjiAmount(value, MaterialTheme.typography.amountSummary, color, fontSize = fontSize)
    }
}
