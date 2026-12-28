package cn.jkp.qingji.data.task

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TaskDetailsInputTest {
    private val valid = TaskDetailsInput(" 标题 ", " 备注 ", "2026-12-10", "", "2026-12-11", "09:30")

    @Test fun preservesDateOnlyAndNormalizesText() {
        val result = valid.validated()
        assertEquals("标题", result.title)
        assertEquals("备注", result.note)
        assertEquals("2026-12-10", result.startDate)
        assertEquals("", result.startTime)
        assertEquals("09:30", result.dueTime)
    }

    @Test fun rejectsInvalidDatesTimesAndMissingTitles() {
        listOf(
            valid.copy(title = "  "),
            valid.copy(dueDate = "2026-02-30"),
            valid.copy(dueTime = "25:00"),
            valid.copy(dueTime = "9:30"),
            valid.copy(dueDate = "", dueTime = "09:30"),
        ).forEach { input -> assertThrows(IllegalArgumentException::class.java) { input.validated() } }
    }
}
