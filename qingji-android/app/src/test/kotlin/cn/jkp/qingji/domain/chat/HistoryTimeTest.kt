package cn.jkp.qingji.domain.chat

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class HistoryTimeTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val today = LocalDate.of(2026, 12, 13)

    private fun at(date: LocalDate, time: LocalTime = LocalTime.NOON) =
        date.atTime(time).atZone(zone).toInstant().toEpochMilli()

    @Test fun groupsByCalendarDay() {
        val now = at(today)
        assertEquals(HistoryGroup.TODAY, historyGroup(at(today), now, zone))
        assertEquals(HistoryGroup.YESTERDAY, historyGroup(at(today.minusDays(1)), now, zone))
        assertEquals(HistoryGroup.THIS_WEEK, historyGroup(at(today.minusDays(6)), now, zone))
        assertEquals(HistoryGroup.EARLIER, historyGroup(at(today.minusDays(7)), now, zone))
        assertEquals(HistoryGroup.EARLIER, historyGroup(at(today.minusYears(1)), now, zone))
    }

    @Test fun labelsUseTimeDayMonthAndYear() {
        val now = at(today)
        assertEquals("09:05", historyTimeLabel(at(today, LocalTime.of(9, 5)), now, zone))
        assertEquals("昨天", historyTimeLabel(at(today.minusDays(1)), now, zone))
        assertEquals("12-1", historyTimeLabel(at(today.minusDays(12)), now, zone))
        assertEquals("2025-12-31", historyTimeLabel(at(LocalDate.of(2025, 12, 31)), now, zone))
    }
}
