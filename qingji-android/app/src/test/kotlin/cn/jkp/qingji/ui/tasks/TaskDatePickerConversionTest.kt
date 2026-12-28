package cn.jkp.qingji.ui.tasks

import cn.jkp.qingji.ui.components.toPickerDate
import cn.jkp.qingji.ui.components.toPickerMillis
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class TaskDatePickerConversionTest {
    @Test fun pickerDatesUseUtcWithoutShiftingTheCalendarDay() {
        val day = LocalDate.of(2028, 2, 29)
        assertEquals(Instant.parse("2028-02-29T00:00:00Z").toEpochMilli(), day.toPickerMillis())
        assertEquals(day, day.toPickerMillis().toPickerDate())
    }
}
