package cn.jkp.qingji.domain.ledger

import org.junit.Assert.*
import org.junit.Test
import java.time.YearMonth
import java.time.ZoneId

class LedgerRulesTest {
    @Test fun exactAmountsAndLimits() {
        assertEquals(1, parseAmountFen("0.01"))
        assertEquals(3500, parseAmountFen(" 35 "))
        assertEquals(123, parseAmountFen("1.23"))
        assertEquals(Long.MAX_VALUE, parseAmountFen("92233720368547758.07"))
        assertEquals("-0.01", money(-1))
        for (bad in listOf("0", "-1", "1.234", "NaN", "1e2", "", "92233720368547758.08")) {
            assertThrows(IllegalArgumentException::class.java) { parseAmountFen(bad) }
        }
    }
    @Test fun occurredTimeRequiresDateAndMinute() {
        val zone = ZoneId.of("Asia/Shanghai")
        assertEquals(0L, occurredTime("1970-01-01", "08:00", zone))
        assertThrows(IllegalArgumentException::class.java) { occurredTime("2026-12-10", "", zone) }
        assertThrows(java.time.DateTimeException::class.java) { occurredTime("2026-02-30", "10:00", zone) }
    }
    @Test fun monthUsesCalendarAndLocalZone() {
        val zone = ZoneId.of("America/New_York")
        val month = YearMonth.of(2024, 3)
        val (start, end) = monthBounds(month, zone)
        assertEquals(month, currentMonth(start, zone))
        assertEquals(month, currentMonth(end - 1, zone))
        assertEquals(month.plusMonths(1), currentMonth(end, zone))
        assertEquals(31 * 24 - 1, (end - start) / 3600000)
        val (febStart, febEnd) = monthBounds(YearMonth.of(2024, 2), ZoneId.of("Asia/Shanghai"))
        assertEquals(29, (febEnd - febStart) / 86400000)
    }
}
