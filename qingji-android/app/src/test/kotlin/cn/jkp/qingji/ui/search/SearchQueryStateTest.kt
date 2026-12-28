package cn.jkp.qingji.ui.search

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.SaverScope
import cn.jkp.qingji.domain.search.IdeaTagFilter
import cn.jkp.qingji.domain.search.SearchQuery
import cn.jkp.qingji.domain.search.AmountRange
import cn.jkp.qingji.domain.search.LedgerFlow
import cn.jkp.qingji.domain.search.SearchFilters
import cn.jkp.qingji.domain.search.SearchKind
import cn.jkp.qingji.domain.search.TimeFilter
import cn.jkp.qingji.domain.search.TimePreset
import cn.jkp.qingji.domain.search.TodoStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** 搜索页保存条件、示例套用与条件提示的纯逻辑；不依赖 Android 运行环境。 */
class SearchQueryStateTest {
    private val scope = SaverScope { true }

    private fun <T> roundTrip(saver: Saver<T, Any>, value: T): T? {
        val saved = with(saver) { with(scope) { save(value) } } ?: return null
        return saver.restore(saved)
    }

    @Test fun examplesMapToKindAndFilters() {
        val (weekKinds, weekFilters) = exampleSelection(SearchExample.WEEK_LEDGER)
        assertEquals(setOf(SearchKind.LEDGER), weekKinds)
        assertEquals(SearchFilters(time = TimeFilter(TimePreset.THIS_WEEK)), weekFilters)

        val openTodos = exampleSelection(SearchExample.OPEN_TODOS)
        assertEquals(setOf(SearchKind.TODO), openTodos.first)
        assertEquals(TodoStatus.OPEN, openTodos.second.todoStatus)

        val month = exampleSelection(SearchExample.MONTH_EXPENSE)
        assertEquals(setOf(SearchKind.LEDGER), month.first)
        assertEquals(LedgerFlow.EXPENSE, month.second.flow)
        assertEquals(TimePreset.THIS_MONTH, month.second.time?.preset)

        val ideas = exampleSelection(SearchExample.WEEK_IDEAS)
        assertEquals(setOf(SearchKind.IDEA), ideas.first)
        assertEquals(TimePreset.THIS_WEEK, ideas.second.time?.preset)
        assertEquals(IdeaTagFilter(), ideas.second.ideaTags)
    }

    @Test fun everyScopeWaitsForInputOrAFilter() {
        val global = SearchQuery("  ", setOf(SearchKind.IDEA))
        val ideas = global.copy(filters = SearchFilters(ideaTags = IdeaTagFilter()))
        assertTrue(global.isEmpty && ideas.isEmpty)
        SearchKind.entries.forEach { kind ->
            assertTrue(global.copy(kinds = setOf(kind)).isEmpty)
            assertTrue(!global.copy(text = "报销", kinds = setOf(kind)).isEmpty)
        }
        assertTrue(!ideas.copy(text = "旅行").isEmpty)
        assertTrue(!ideas.copy(filters = ideas.filters.copy(time = TimeFilter(TimePreset.TODAY))).isEmpty)
        for (tags in listOf(IdeaTagFilter(setOf(9, 12)), IdeaTagFilter(untagged = true))) {
            val filters = SearchFilters(ideaTags = tags)
            assertTrue(!ideas.copy(filters = filters).isEmpty)
            assertEquals(filters, roundTrip(FiltersSaver, filters))
        }
    }

    @Test fun lockedTaskEntryWaitsForUserIntentAndRestoresConditions() {
        val initial = SearchQuery("  ", setOf(SearchKind.TODO))
        assertTrue(initial.isEmpty)
        assertTrue(!initial.copy(text = "会议").isEmpty)
        for (filters in listOf(
            SearchFilters(noDeadline = true),
            SearchFilters(todoStatus = TodoStatus.IN_PROGRESS),
            SearchFilters(time = TimeFilter(TimePreset.NEXT_WEEK)),
        )) {
            assertTrue(!initial.copy(filters = filters).isEmpty)
            assertEquals(filters, roundTrip(FiltersSaver, filters))
        }
    }

    @Test fun scopeChangePreservesTimeAndDropsOnlyIncompatibleFilters() {
        val time = TimeFilter(TimePreset.THIS_WEEK)
        val ledger = SearchFilters(time, flow = LedgerFlow.INCOME, amount = AmountRange(100))
        assertEquals(ledger, ledger.forScope(null))
        val ideas = ledger.forScope(SearchKind.IDEA)
        assertEquals(SearchFilters(time, ideaTags = IdeaTagFilter()), ideas)
        assertTrue(blockedKinds(ideas).isEmpty())
        assertEquals(SearchFilters(time), ideas.forScope(null))
        val tagged = ideas.copy(ideaTags = IdeaTagFilter(untagged = true))
        assertEquals(setOf(SearchKind.LEDGER, SearchKind.TODO), blockedKinds(tagged))
        assertEquals(SearchFilters(time), tagged.forScope(SearchKind.TODO))
        assertTrue(SearchFilters(noDeadline = true).forScope(SearchKind.LEDGER).isEmpty)
    }

    @Test fun kindsSaverRoundTrips() {
        val value = setOf(SearchKind.LEDGER, SearchKind.IDEA)
        assertEquals(value, roundTrip(KindsSaver, value))
        val emptySaved = with(KindsSaver) { with(scope) { save(emptySet()) } }
        assertTrue(emptySaved == null || KindsSaver.restore(emptySaved) == emptySet<SearchKind>())
    }

    @Test fun filtersSaverRoundTrips() {
        val value = SearchFilters(
            time = TimeFilter(
                TimePreset.CUSTOM,
                customStart = LocalDate.parse("2026-12-01"),
                customEnd = LocalDate.parse("2026-12-15"),
            ),
            todoStatus = TodoStatus.OPEN,
            flow = LedgerFlow.EXPENSE,
            amount = AmountRange(minFen = 100, maxFen = 5000),
        )
        assertEquals(value, roundTrip(FiltersSaver, value))
        assertEquals(SearchFilters(), roundTrip(FiltersSaver, SearchFilters()))
    }

    @Test fun blockedKindsFollowActiveConditions() {
        assertTrue(blockedKinds(SearchFilters()).isEmpty())
        assertEquals(
            SearchKind.entries.filter { it != SearchKind.TODO }.toSet(),
            blockedKinds(SearchFilters(todoStatus = TodoStatus.OPEN)),
        )
        assertEquals(
            SearchKind.entries.filter { it != SearchKind.LEDGER }.toSet(),
            blockedKinds(SearchFilters(flow = LedgerFlow.EXPENSE)),
        )
    }

    @Test fun hintOnlyWhenKindsAreEmpty() {
        assertEquals("已按待办条件筛选，只显示待办", filterHint(emptySet(), SearchFilters(todoStatus = TodoStatus.OPEN)))
        assertEquals("已按账目条件筛选，只显示账目", filterHint(emptySet(), SearchFilters(flow = LedgerFlow.EXPENSE)))
        assertNull(filterHint(setOf(SearchKind.TODO), SearchFilters(todoStatus = TodoStatus.OPEN)))
        assertNull(filterHint(emptySet(), SearchFilters()))
    }
}
