package cn.jkp.qingji.ui.ledger

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.jkp.qingji.domain.ledger.displayMoney
import cn.jkp.qingji.ui.components.QingjiAmount
import cn.jkp.qingji.ui.components.QingjiFittedAmount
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

/** Muted section label, optional trailing count right-aligned; grouped by whitespace, no rule. */
@Composable
internal fun LedgerSectionHead(text: String, modifier: Modifier = Modifier, trailing: String? = null) =
    QingjiSectionHead(text, modifier, trailing)

internal fun amountLabel(fen: Long, income: Boolean): String =
    (if (income) "+" else "−") + "¥" + displayMoney(fen)

@Composable
internal fun LedgerAmount(
    fen: Long,
    income: Boolean,
    modifier: Modifier = Modifier,
    maxWidth: Dp? = null,
    minFontSize: TextUnit = 12.sp,
    textAlign: TextAlign = TextAlign.Start,
) {
    val text = amountLabel(fen, income)
    val color = if (income) incomeColor() else expenseColor()
    val style = MaterialTheme.typography.amountRow
    if (maxWidth == null) {
        QingjiAmount(text, style, color, modifier, textAlign = textAlign)
    } else {
        QingjiFittedAmount(
            text, style, color, maxWidth, minFontSize, modifier,
            step = 0.5.sp, textAlign = textAlign,
        )
    }
}
