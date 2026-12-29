package cn.jkp.qingji.data.search

import cn.jkp.qingji.domain.search.AmountRange
import cn.jkp.qingji.domain.search.LedgerFlow
import cn.jkp.qingji.domain.search.SearchFilters
import cn.jkp.qingji.domain.search.SearchKind
import cn.jkp.qingji.domain.search.SearchTerms
import cn.jkp.qingji.domain.search.TimeWindow
import cn.jkp.qingji.domain.search.TodoStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SearchSqlTest {
    private val today = LocalDate.parse("2026-12-10")

    private fun criteria(
        text: String = "",
        kinds: Set<SearchKind> = SearchKind.entries.toSet(),
        filters: SearchFilters = SearchFilters(),
        window: TimeWindow? = null,
    ) = SearchCriteria(
        kinds = kinds,
        phrase = text.trim(),
        terms = SearchTerms.expand(text),
        filters = filters,
        window = window,
        fromDate = window?.let { LocalDate.parse("2026-12-01") },
        toDateExclusive = window?.let { LocalDate.parse("2026-12-08") },
        today = today,
        nowTime = "10:00",
    )

    @Test
    fun rowsJoinEveryKindWithStableOrdering() {
        val statement = SearchSql.rows(criteria(text = "午饭"), limit = 30, offset = 0)
        assertTrue(statement.sql.contains("UNION ALL"))
        assertTrue(statement.sql.contains("ORDER BY tier ASC, completed_sort ASC"))
        assertTrue(statement.sql.contains("CASE WHEN t.completed_time IS NOT NULL THEN 1 ELSE 0 END AS completed_sort"))
        assertTrue(statement.sql.contains("LIMIT ? OFFSET ?"))
        assertEquals(30, statement.args[statement.args.size - 2])
        assertEquals(0, statement.args[statement.args.size - 1])
        // 档位表达式排在 SELECT 里，所以第一个绑定值是完整短语。
        assertEquals("%午饭%", statement.args.first())
        assertTrue(statement.args.contains("%午餐%"))
    }

    @Test
    fun userInputIsAlwaysBoundNotInterpolated() {
        val hostile = "50%' OR 1=1 --_"
        val statement = SearchSql.rows(criteria(text = hostile), limit = 30, offset = 0)
        assertFalse(statement.sql.contains("OR 1=1"))
        assertTrue(statement.args.filterIsInstance<String>().any { it.contains("\\%") && it.contains("\\_") })
    }

    @Test
    fun overdueFilterBindsTodayTwiceAndCurrentTime() {
        val statement = SearchSql.rows(
            criteria(kinds = setOf(SearchKind.TODO), filters = SearchFilters(todoStatus = TodoStatus.OVERDUE)),
            limit = 30,
            offset = 0,
        )
        assertTrue(statement.sql.contains("completed_time IS NULL"))
        assertTrue(statement.sql.contains("(CASE WHEN t.due_date IS NOT NULL THEN t.due_time ELSE t.start_time END) <= ?"))
        val strings = statement.args.filterIsInstance<String>()
        assertEquals(2, strings.count { it == "2026-12-10" })
        assertTrue(strings.contains("10:00"))
    }

    @Test
    fun timeWindowUsesDueDateForTodosAndOccurredTimeForTheOthers() {
        val window = TimeWindow(1_000L, 2_000L)
        val statement = SearchSql.rows(criteria(window = window), limit = 30, offset = 0)
        assertTrue(statement.sql.contains("COALESCE(t.due_date, t.start_date) >= ?"))
        assertTrue(statement.sql.contains("COALESCE(t.start_date, t.due_date) < ?"))
        assertTrue(statement.sql.contains("e.occurred_time >= ?"))
        assertTrue(statement.sql.contains("i.occurred_time >= ?"))
        assertTrue(statement.args.contains(1_000L))
        assertTrue(statement.args.contains(2_000L))
        assertTrue(statement.args.contains("2026-12-01"))
        assertTrue(statement.args.contains("2026-12-08"))
    }

    @Test
    fun ledgerFiltersNarrowTheLedgerBranchOnly() {
        val statement = SearchSql.rows(
            criteria(
                kinds = setOf(SearchKind.LEDGER),
                filters = SearchFilters(flow = LedgerFlow.REFUND, amount = AmountRange(500, 2000)),
            ),
            limit = 30,
            offset = 0,
        )
        assertTrue(statement.sql.contains("e.is_refund = 1"))
        assertTrue(statement.sql.contains("ABS(e.amount_fen) >= ?"))
        assertTrue(statement.sql.contains("ABS(e.amount_fen) <= ?"))
        assertFalse(statement.sql.contains("FROM task"))
    }

    @Test
    fun countsAggregateEachBranchBeforeUnion() {
        val statement = SearchSql.counts(criteria(text = "午饭"))
        assertEquals(3, statement.sql.split("COUNT(*) AS total").size - 1)
        assertFalse(statement.sql.contains("GROUP BY kind"))
        assertFalse(statement.sql.contains("ORDER BY tier"))
    }

    @Test
    fun branchesFollowEnumOrderForStableUnion() {
        val statement = SearchSql.rows(criteria(kinds = setOf(SearchKind.IDEA, SearchKind.TODO)), limit = 30, offset = 0)
        assertTrue(statement.sql.indexOf("'TODO'") < statement.sql.indexOf("'IDEA'"))
    }

    @Test
    fun ideaBranchSearchesAndRanksTitleWithContent() {
        val statement = SearchSql.rows(criteria(text = "书单", kinds = setOf(SearchKind.IDEA)), limit = 30, offset = 0)
        assertTrue(statement.sql.contains("IFNULL(i.title, '') AS title, i.content AS snippet"))
        val ideaSql = statement.sql.substringAfter("SELECT 'IDEA' AS kind")
        assertTrue(ideaSql.contains("IFNULL(i.title, '') LIKE ? ESCAPE '\\'"))
        assertTrue(ideaSql.contains("i.content LIKE ? ESCAPE '\\'"))
        // 标题和正文都算主要字段，完整短语命中时同属第 0 档。
        assertTrue(ideaSql.contains("CASE WHEN (IFNULL(i.title, '') LIKE ? ESCAPE '\\' OR i.content LIKE ? ESCAPE '\\') THEN 0"))
    }

    @Test
    fun completedTodosOnlySinkWhenThereIsAKeyword() {
        val filterOnly = SearchSql.rows(criteria(kinds = setOf(SearchKind.TODO)), limit = 30, offset = 0)
        assertTrue(filterOnly.sql.contains("0 AS completed_sort"))
        val keyword = SearchSql.rows(criteria(text = "读书", kinds = setOf(SearchKind.TODO)), limit = 30, offset = 0)
        assertTrue(keyword.sql.contains("CASE WHEN t.completed_time IS NOT NULL THEN 1 ELSE 0 END AS completed_sort"))
    }
}
