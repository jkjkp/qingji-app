package cn.jkp.qingji.ui.tasks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DoingListLayoutTest {
    @Test
    fun normalListCollapsesLaterSectionsByDefaultAndShowsEmptyDayPlaceholders() {
        val layout = doingListLayout(
            hasMainRows = true,
            hasLaterRows = true,
            searching = false,
        )
        assertTrue(layout.showEmptyDayPlaceholders)
        assertTrue(layout.collapsedByDefault("下周"))
        assertTrue(layout.collapsedByDefault("更晚"))
        assertFalse(layout.collapsedByDefault("未安排"))
        assertFalse(layout.showAllClearEmpty)
    }

    @Test
    fun emptyNearTermExpandsLaterSectionsByDefaultWithDayPlaceholders() {
        val layout = doingListLayout(
            hasMainRows = false,
            hasLaterRows = true,
            searching = false,
        )
        assertTrue(layout.showEmptyDayPlaceholders)
        assertFalse(layout.laterCollapsedByDefault)
        assertFalse(layout.showAllClearEmpty)
    }

    @Test
    fun allClearHidesDayPlaceholdersAndShowsEmptyBlock() {
        val layout = doingListLayout(
            hasMainRows = false,
            hasLaterRows = false,
            searching = false,
        )
        assertFalse(layout.showEmptyDayPlaceholders)
        assertFalse(layout.laterCollapsedByDefault)
        assertTrue(layout.showAllClearEmpty)
    }

    @Test
    fun searchingHidesDayPlaceholdersAndExpandsLaterMatches() {
        val layout = doingListLayout(
            hasMainRows = true,
            hasLaterRows = true,
            searching = true,
        )
        assertFalse(layout.showEmptyDayPlaceholders)
        assertFalse(layout.laterCollapsedByDefault)
        assertFalse(layout.showAllClearEmpty)
    }

    @Test
    fun sectionCollapsedTogglesRelativeToDefault() {
        assertTrue(isSectionCollapsed("更晚", defaultCollapsed = true, toggled = emptySet()))
        assertFalse(isSectionCollapsed("更晚", defaultCollapsed = true, toggled = setOf("更晚")))
        assertFalse(isSectionCollapsed("更晚", defaultCollapsed = false, toggled = emptySet()))
        assertTrue(isSectionCollapsed("更晚", defaultCollapsed = false, toggled = setOf("更晚")))
    }

    @Test
    fun postponeQuickOptionsUsesNextMondayOnWeekdays() {
        val options = postponeQuickOptions(LocalDate.of(2026, 12, 9))
        assertEquals(
            listOf(
                PostponeOption("今天", LocalDate.of(2026, 12, 9), "12/9"),
                PostponeOption("明天", LocalDate.of(2026, 12, 10), "12/10"),
                PostponeOption("后天", LocalDate.of(2026, 12, 11), "12/11"),
                PostponeOption("下周一", LocalDate.of(2026, 12, 14), "12/14"),
            ),
            options,
        )
    }

    @Test
    fun postponeQuickOptionsAvoidsDuplicateMondayOnSunday() {
        val options = postponeQuickOptions(LocalDate.of(2026, 12, 13))
        assertEquals(
            listOf(
                PostponeOption("今天", LocalDate.of(2026, 12, 13), "12/13"),
                PostponeOption("明天", LocalDate.of(2026, 12, 14), "12/14"),
                PostponeOption("后天", LocalDate.of(2026, 12, 15), "12/15"),
                PostponeOption("一周后", LocalDate.of(2026, 12, 20), "12/20"),
            ),
            options,
        )
    }

    @Test
    fun postponeFeedbackLabelFormatsRelativeAndAbsoluteTargets() {
        val today = LocalDate.of(2026, 12, 13)
        assertEquals("今天", postponeFeedbackLabel(today, today, null))
        assertEquals("明天", postponeFeedbackLabel(today, today.plusDays(1), ""))
        assertEquals("12月20日 09:30", postponeFeedbackLabel(today, LocalDate.of(2026, 12, 20), "09:30"))
    }
}
