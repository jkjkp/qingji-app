package cn.jkp.qingji.domain.task

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class RepeatRuleTest {
    @Test fun invalidDaysAndBounds() {
        val date = LocalDate.of(2096,2,29)
        val annual = RepeatRule(PeriodKind.YEARLY,date)
        assertEquals(LocalDate.of(2104,2,29),annual.next(date.plusDays(1),emptySet()))
        val monthly = RepeatRule(PeriodKind.MONTHLY,date,setOf(31))
        assertEquals(LocalDate.of(2096,3,31),monthly.next(date,emptySet()))
        val weekly = RepeatRule(PeriodKind.WEEKLY,date,setOf(1,3))
        assertEquals(weekly,RepeatRule.decode(weekly.encode()))
        assertTrue(weekly.next(date,emptySet())!!.dayOfWeek.value in setOf(1,3))
    }
    @Test fun multipleTimesAndUndo() {
        val date = LocalDate.of(2026,12,12)
        val rule = RepeatRule(PeriodKind.DAILY,date,times=setOf(LocalTime.NOON,LocalTime.of(8,0)),end=date.plusDays(1))
        val slots = rule.slots(date)
        assertEquals(2,slots.size)
        assertEquals(date,rule.next(date,setOf(slots.first())))
        assertEquals(date.plusDays(1),rule.next(date,slots.toSet()))
        assertNull(rule.next(date,(slots+rule.slots(date.plusDays(1))).toSet()))
    }
}
