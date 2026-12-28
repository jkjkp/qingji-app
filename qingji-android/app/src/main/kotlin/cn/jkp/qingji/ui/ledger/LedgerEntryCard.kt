package cn.jkp.qingji.ui.ledger

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import cn.jkp.qingji.R
import cn.jkp.qingji.domain.ledger.displayMoney
import cn.jkp.qingji.ui.components.QingjiTile
import cn.jkp.qingji.ui.components.QingjiTileTone
import cn.jkp.qingji.ui.feature.ledger.rememberLedgerOverviewFeature

/** Entry tile in “我的”: consumes the shared ledger overview presenter. */
@Composable
fun LedgerEntryCard(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val overview = rememberLedgerOverviewFeature()
    val lines = when {
        overview.failed -> listOf("账单读取失败", "")
        overview.loading -> listOf("", "")
        else -> listOf("${overview.month.monthValue} 月 · ${overview.count} 笔", "支出 ¥${displayMoney(overview.expenseFen)}")
    }
    QingjiTile(
        title = "账单", lines = lines, onClick = onClick, modifier = modifier,
        icon = R.drawable.ic_ledger, tone = QingjiTileTone.Peach,
    )
}
