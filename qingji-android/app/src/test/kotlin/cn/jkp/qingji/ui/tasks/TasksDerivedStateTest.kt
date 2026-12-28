package cn.jkp.qingji.ui.tasks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TasksDerivedStateTest {
    private val tasks = listOf(
        TaskSample(1, "逾期任务", "已逾期", "12/8 二"),
        TaskSample(2, "今天任务", "今天", "14:00", note = "记得买菜"),
        TaskSample(3, "明天任务", "明天", "09:00"),
        TaskSample(4, "更晚任务", "更晚", "1/15"),
        TaskSample(5, "已完成任务", "今天", "08:30", done = true),
        TaskSample(6, "未安排任务", "未安排", "未安排"),
    )

    @Test fun selectionOnlyIncludesExpandedSectionsInTheCurrentTab() {
        val derived = deriveTasksState(tasks, "", "日")
        assertEquals(setOf(2L, 3L, 6L), derived.selectableIds("doing", emptySet()))
        assertEquals(setOf(3L, 4L), derived.selectableIds("doing", setOf("今天", "更晚", "未安排")))
        assertEquals(setOf(1L), derived.selectableIds("over", emptySet()))
        assertEquals(setOf(5L), derived.selectableIds("done", emptySet()))
    }

    @Test
    fun derivesListsCountsAndGroupsInOnePass() {
        val derived = deriveTasksState(tasks, query = "", view = "日")
        assertEquals(listOf(1L), derived.overdue.map { it.id })
        assertEquals(listOf(5L), derived.doneRows.map { it.id })
        // 进行中只统计未逾期且未完成项，与是否匹配搜索词无关。
        assertEquals(4, derived.doingTotal)
        assertEquals(listOf("常规", "今天", "明天", "本周"), derived.mainSections)
        assertEquals(listOf(2L), derived.mainGroupsBySection["今天"].orEmpty().map { it.id })
        assertEquals(listOf(3L), derived.mainGroupsBySection["明天"].orEmpty().map { it.id })
        assertTrue(derived.mainGroupsBySection["常规"].orEmpty().isEmpty())
        assertEquals(
            listOf("更晚" to listOf(4L), "未安排" to listOf(6L)),
            derived.laterGroups.map { (section, rows) -> section to rows.map { it.id } },
        )
        assertTrue(derived.doingLayout.laterCollapsedByDefault)
        assertTrue(derived.doingLayout.showEmptyDayPlaceholders)
        assertFalse(derived.doingLayout.showAllClearEmpty)
        assertEquals(setOf("今天", "明天"), derived.anchoredEmptySections)
    }

    @Test
    fun searchMatchesTitleOrNoteIgnoringCaseWhileCountsStayGlobal() {
        val byNote = deriveTasksState(tasks, query = "买菜", view = "日")
        assertEquals(listOf(2L), byNote.mainGroupsBySection["今天"].orEmpty().map { it.id })
        assertEquals(4, byNote.doingTotal)
        assertFalse(byNote.doingLayout.showEmptyDayPlaceholders)

        val byTitle = deriveTasksState(tasks, query = "任务", view = "日")
        assertEquals(listOf(1L), byTitle.overdue.map { it.id })
        assertEquals(listOf(5L), byTitle.doneRows.map { it.id })
        assertEquals(4, byTitle.doingTotal)
    }

    @Test
    fun viewTrimsSectionsAndLaterGroupsFollowVisibleRange() {
        val weekly = deriveTasksState(tasks, query = "", view = "周")
        assertEquals(listOf("常规", "今天", "明天", "本周"), weekly.mainSections)
        assertTrue(weekly.laterGroups.isEmpty())
        assertEquals(4, weekly.doingTotal)

        val monthly = deriveTasksState(tasks, query = "", view = "月")
        assertEquals(listOf("常规", "今天", "明天", "本周"), monthly.mainSections)
        assertTrue(monthly.laterGroups.isEmpty())

        val yearly = deriveTasksState(tasks, query = "", view = "年")
        assertEquals(
            listOf("更晚" to listOf(4L)),
            yearly.laterGroups.map { (section, rows) -> section to rows.map { it.id } },
        )
    }

    @Test
    fun allClearAndSearchingChangeLayoutFlags() {
        val clear = deriveTasksState(
            listOf(TaskSample(1, "仅逾期", "已逾期", "12/8 二"), TaskSample(2, "仅完成", "今天", "", done = true)),
            query = "",
            view = "日",
        )
        assertTrue(clear.doingLayout.showAllClearEmpty)
        assertFalse(clear.doingLayout.showEmptyDayPlaceholders)

        val searching = deriveTasksState(tasks, query = "任务", view = "日")
        assertFalse(searching.doingLayout.showEmptyDayPlaceholders)
        assertFalse(searching.doingLayout.laterCollapsedByDefault)
    }

    @Test
    fun focusTaskMapsToTheListTabItBelongsTo() {
        assertEquals("over", taskTab(TaskSample(1, "逾期", "已逾期", "12/8 二")))
        assertEquals("doing", taskTab(TaskSample(2, "今天", "今天", "14:00")))
        assertEquals("doing", taskTab(TaskSample(3, "未安排", "未安排", "未安排")))
        assertEquals("done", taskTab(TaskSample(4, "完成", "今天", "", done = true)))
        assertEquals(null, taskTab(null))
    }
}
