package cn.jkp.qingji.ui.ledger

import androidx.compose.runtime.Composable
import cn.jkp.qingji.ui.feature.rememberLocalCalendarState
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** The month the list is showing, today's local date for the trend range, and the zone both use. */
internal data class LedgerCalendar(val month: YearMonth, val today: LocalDate, val zone: ZoneId)

/** Delegates to the shared headless local calendar hook so all UI packs stay in sync. */
@Composable
internal fun rememberLedgerCalendar(): LedgerCalendar {
    val state = rememberLocalCalendarState()
    return LedgerCalendar(state.month, state.today, state.zone)
}
