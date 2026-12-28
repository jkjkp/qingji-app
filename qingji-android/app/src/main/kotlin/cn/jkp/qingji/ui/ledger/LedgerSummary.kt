package cn.jkp.qingji.ui.ledger

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.ledger.LedgerTotals
import cn.jkp.qingji.domain.ledger.money
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign
import cn.jkp.qingji.ui.theme.expenseColor
import cn.jkp.qingji.ui.theme.incomeColor
import cn.jkp.qingji.ui.theme.metadata
import java.time.YearMonth

/** Three numbers only — wrapped by SectionCard so Classic stays flat while Dawn frames it in glass. */
@Composable
internal fun LedgerMonthSummary(totals: LedgerTotals) {
    val net = totals.net
    QingjiDesign.components.SectionCard(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag("ledgerSummary"),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Stat("支出", "¥${money(totals.expense)}", expenseColor(), Modifier.weight(1f))
            Stat("收入", "¥${money(totals.income)}", incomeColor(), Modifier.weight(1f))
            Stat(
                // 结余 = 收入 − 支出, same name and same sign as the statistics page, so the third
                // column never reads 「净支出 −¥5,520」 (see BalanceWording.kt).
                "结余", balanceText(net),
                when {
                    net > 0 -> incomeColor()
                    net < 0 -> expenseColor()
                    else -> MaterialTheme.colorScheme.onSurface
                },
                Modifier.weight(1f),
            )
        }
    }
}

/** Receipt-style close of the month, so the reader does not scroll back up to check the total. */
@Composable
internal fun LedgerMonthFooter(month: YearMonth, totals: LedgerTotals) {
    Text(
        text = "${month.monthValue} 月共 ${totals.count} 笔 · 支出 ¥${money(totals.expense)} · 月结",
        modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp),
        style = MaterialTheme.typography.metadata,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun Stat(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(2.dp))
        Text(
            text = value, color = color,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            maxLines = 1,
        )
    }
}
