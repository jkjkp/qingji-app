package cn.jkp.qingji.domain.task

import cn.jkp.qingji.domain.calendar.*
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.*
import org.junit.Test

class LunarRuleTest {
    private fun date(text: String) = LocalDate.parse(text)
    private fun year(month: Int, day: Int, policy: LeapPolicy = LeapPolicy.REGULAR) =
        RepeatRule(PeriodKind.YEARLY, date("2025-01-01"), setOf(day), lunar = LunarPattern(month, policy))

    @Test fun supportedDaysRoundTripAndBoundaries() {
        var d = LunarCalendar.first
        while (d <= LunarCalendar.last) {
            val lunar = requireNotNull(LunarCalendar.from(d))
            val m = lunar.month
            assertEquals(d, LunarCalendar.toDate(m.year, m.month, lunar.day, m.leap))
            d = d.plusDays(1)
        }
        assertNull(LunarCalendar.from(d))
        assertNull(LunarCalendar.from(LunarCalendar.first.minusDays(1)))
        assertThrows(IllegalArgumentException::class.java) { LunarCalendar.toDate(2026, 6, 1, true) }
        assertThrows(IllegalArgumentException::class.java) { LunarCalendar.toDate(2025, 12, 30) }
    }

    @Test fun leapJuneAndLongWait() {
        val regular = date("2025-06-25")
        val leap = date("2025-07-25")
        assertEquals("闰六月初一", LunarCalendar.from(leap)?.label)
        assertTrue(year(6,1).matches(regular))
        assertFalse(year(6,1).matches(leap))
        val twice = year(6,1, LeapPolicy.BOTH)
        assertEquals(leap, twice.next(regular, setOf(regular.toString())))
        val prefer = year(6,1, LeapPolicy.PREFER_LEAP)
        assertEquals(leap, prefer.next(regular, emptySet()))
        assertEquals(2026, prefer.next(leap.plusDays(1), emptySet())?.year)
        val rare = year(6,1, LeapPolicy.LEAP)
        val far = requireNotNull(rare.next(leap.plusDays(1), emptySet()))
        assertTrue(far > leap.plusYears(8))
        assertEquals("闰六月初一", LunarCalendar.from(far)?.label)
        assertEquals("闰冬月初一", LunarCalendar.from(date("2033-12-22"))?.label)
    }

    @Test fun annualSlotsBoundsAndStorage() {
        val rule = year(8,15).copy(times = setOf(LocalTime.NOON), end = date("2028-10-03"))
        assertEquals(rule, RepeatRule.decode(rule.encode()))
        val day = date("2026-09-25")
        assertEquals(listOf("2026-09-25 12:00"), rule.slots(day))
        assertEquals(date("2027-09-15"), rule.next(day, rule.slots(day).toSet()))
        assertEquals(date("2028-10-03"), rule.next(date("2028-01-01"), emptySet()))
        assertNull(rule.next(date("2028-10-04"), emptySet()))
        assertThrows(IllegalArgumentException::class.java) { RepeatRule.decode(rule.encode()+"2") }
        assertThrows(IllegalArgumentException::class.java) { RepeatRule.decode(rule.encode().replace("|15|","|31|")) }
        assertEquals(PeriodKind.YEARLY, RepeatRule.decode("YEARLY|2025-01-01|||").period)
    }

    @Test fun eveAndSmallMonths() {
        val eve = date("2026-02-16")
        assertEquals("除夕", LunarCalendar.from(eve)?.festival)
        assertTrue(year(12,0, LeapPolicy.PREFER_LEAP).matches(eve))
        val monthly = RepeatRule(PeriodKind.MONTHLY, date("2025-01-01"), setOf(1,15),
            lunar = LunarPattern(0,LeapPolicy.BOTH))
        assertTrue(monthly.matches(date("2025-07-25")))
        assertTrue(monthly.matches(date("2025-08-08")))
        assertFalse(monthly.copy(days=setOf(30)).matches(eve))
        assertTrue(monthly.copy(days=setOf(30),lunar=LunarPattern(0,LeapPolicy.BOTH,true)).matches(eve))
    }
}
