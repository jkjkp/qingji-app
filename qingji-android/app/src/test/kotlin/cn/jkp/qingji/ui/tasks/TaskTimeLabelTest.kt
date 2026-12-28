package cn.jkp.qingji.ui.tasks

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test

/** 统一时间标签规则（单点、同日区间、跨天区间、逾期与未安排）。 */
class TaskTimeLabelTest {
    private val now = LocalDateTime.parse("2026-12-09T12:00:00") // 周三
    private fun label(section: String, start: String? = null, startT: String? = null, due: String? = null, dueT: String? = null) =
        taskTimeLabel(section, start?.let(LocalDate::parse), startT?.let(LocalTime::parse), due?.let(LocalDate::parse), dueT?.let(LocalTime::parse), now)

    @Test fun overduePreservesTimeAndRangeContext() {
        assertEquals("昨天", label("已逾期", due = "2026-12-08"))
        assertEquals("昨天 18:00", label("已逾期", due = "2026-12-08", dueT = "18:00"))
        assertEquals("12/7 一 09:30", label("已逾期", due = "2026-12-07", dueT = "09:30"))
        assertEquals("今天 11:30", label("已逾期", due = "2026-12-09", dueT = "11:30"))
        assertEquals("昨天 06:00–09:00", label("已逾期", start = "2026-12-08", startT = "06:00", due = "2026-12-08", dueT = "09:00"))
        assertEquals("12/7 – 昨天 18:00", label("已逾期", start = "2026-12-07", due = "2026-12-08", dueT = "18:00"))
    }

    @Test fun singlePointShowsConciseTimeWithoutRedundantUndated() {
        assertEquals("14:00", label("今天", due = "2026-12-09", dueT = "14:00"))
        assertEquals("09:30", label("明天", due = "2026-12-10", dueT = "09:30"))
        assertEquals("", label("今天", due = "2026-12-09"))
        assertEquals("", label("明天", due = "2026-12-10"))
        assertEquals("周六 20:00", label("本周", due = "2026-12-12", dueT = "20:00"))
        assertEquals("周一 08:30", label("下周", due = "2026-12-14", dueT = "08:30"))
        assertEquals("12/28", label("更晚", due = "2026-12-28"))
        assertEquals("2027/1/5", label("更晚", due = "2027-01-05"))
        assertEquals("", label("未安排"))
    }

    @Test fun sameDayAndCrossDayRangesDisplayBothEndpointsClearly() {
        assertEquals("09:30–11:00", label("明天", start = "2026-12-10", startT = "09:30", due = "2026-12-10", dueT = "11:00"))
        assertEquals("周一 09:00–11:00", label("下周", start = "2026-12-14", startT = "09:00", due = "2026-12-14", dueT = "11:00"))
        assertEquals("今天 – 明天 11:45", label("今天", start = "2026-12-09", due = "2026-12-10", dueT = "11:45"))
        assertEquals("09:00 – 明天 11:45", label("今天", start = "2026-12-09", startT = "09:00", due = "2026-12-10", dueT = "11:45"))
        assertEquals("昨天 – 明天 11:45", label("今天", start = "2026-12-08", due = "2026-12-10", dueT = "11:45"))
        assertEquals("09:00 – 周六 18:00", label("明天", start = "2026-12-10", startT = "09:00", due = "2026-12-12", dueT = "18:00"))
    }
}
