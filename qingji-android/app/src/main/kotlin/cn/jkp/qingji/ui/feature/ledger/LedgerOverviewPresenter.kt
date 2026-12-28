package cn.jkp.qingji.ui.feature.ledger

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalInspectionMode
import cn.jkp.qingji.data.ledger.LedgerTotals
import cn.jkp.qingji.domain.ledger.monthBounds
import cn.jkp.qingji.rememberAppContainer
import cn.jkp.qingji.ui.feature.rememberLocalCalendarState
import kotlinx.coroutines.flow.catch
import java.time.YearMonth

/** 各风格的「我的」账单入口卡使用同一份当月汇总。 */
@Immutable
data class LedgerOverviewState(
    val loading: Boolean,
    val month: YearMonth,
    val expenseFen: Long = 0L,
    val incomeFen: Long = 0L,
    val count: Long = 0L,
    val failed: Boolean = false,
) {
    /** 结余 = 收入 - 支出，遵循需求 5.4 单一口径。 */
    val balanceFen: Long get() = incomeFen - expenseFen
}

fun ledgerOverviewFrom(month: YearMonth, totals: LedgerTotals?, failed: Boolean): LedgerOverviewState =
    when {
        failed -> LedgerOverviewState(loading = false, month = month, failed = true)
        totals == null -> LedgerOverviewState(loading = true, month = month)
        else -> LedgerOverviewState(
            loading = false,
            month = month,
            expenseFen = totals.expense,
            incomeFen = totals.income,
            count = totals.count,
        )
    }

@Composable
fun rememberLedgerOverviewFeature(): LedgerOverviewState {
    val calendar = rememberLocalCalendarState()
    val month = calendar.month
    if (LocalInspectionMode.current) {
        return LedgerOverviewState(loading = false, month = month)
    }
    val container = rememberAppContainer() ?: return LedgerOverviewState(loading = false, month = month)
    val (start, end) = monthBounds(month, calendar.zone)
    val cache = container.overviewCache
    val repo = container.ledger
    var failed by remember(month) { mutableStateOf(false) }
    val initial = remember(month) { if (cache.ledgerMonth == month) cache.ledgerTotals else null }
    val totals by remember(repo, start, end) {
        repo.observeTotals(start, end).catch { failed = true }
    }.collectAsState(initial = initial)

    LaunchedEffect(month, totals) {
        if (totals != null) {
            cache.ledgerMonth = month
            cache.ledgerTotals = totals
        }
    }
    return ledgerOverviewFrom(month, totals, failed)
}
