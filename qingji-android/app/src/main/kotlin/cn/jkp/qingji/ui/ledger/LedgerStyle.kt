package cn.jkp.qingji.ui.ledger

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import cn.jkp.qingji.domain.ledger.money
import cn.jkp.qingji.ui.components.QingjiChipColors
import cn.jkp.qingji.ui.components.QingjiSectionHead
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign
import cn.jkp.qingji.ui.theme.expenseColor
import cn.jkp.qingji.ui.theme.incomeColor
import cn.jkp.qingji.ui.theme.amountRow

/** Refunds are income, so they use the semantic refund chip token. */
@Composable
internal fun refundChipColors(): QingjiChipColors {
    val tone = QingjiDesign.colors.refundChip
    return QingjiChipColors(tone.container, tone.content)
}

/** Muted section label with the hairline the prototype draws after it. */
@Composable
internal fun LedgerSectionHead(text: String, modifier: Modifier = Modifier, trailing: String? = null) =
    QingjiSectionHead(text, modifier, trailing)

@Composable
internal fun LedgerAmount(fen: Long, income: Boolean, modifier: Modifier = Modifier) {
    Text(
        text = (if (income) "+" else "−") + "¥" + money(fen),
        modifier = modifier,
        color = if (income) incomeColor() else expenseColor(),
        style = MaterialTheme.typography.amountRow,
        maxLines = 1,
    )
}
