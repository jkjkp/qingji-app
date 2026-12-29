package cn.jkp.qingji.data.search

import androidx.sqlite.db.SimpleSQLiteQuery
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.domain.time.TimeProvider
import cn.jkp.qingji.domain.search.SearchItem
import cn.jkp.qingji.domain.search.SearchKind
import cn.jkp.qingji.domain.search.SearchQuery
import cn.jkp.qingji.domain.search.SearchSnippets
import cn.jkp.qingji.domain.search.SearchTerms
import cn.jkp.qingji.domain.search.SearchTag
import cn.jkp.qingji.domain.search.localDateOf
import cn.jkp.qingji.domain.search.timeOfDay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.ZoneId

/**
 * 全局搜索的只读入口：把界面条件换成时间窗口和 SQL，再把行映射成可展示结果。
 * 不写入数据库，也不产生热力图活动；记录本身的新增、编辑和删除仍走各自仓库。
 */
class SearchRepository(
    db: QingjiDatabase,
    private val time: TimeProvider = SystemTimeProvider,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) {
    companion object {
        const val PAGE_SIZE = 30
    }

    private val dao = db.search()
    internal val changes = db.invalidationTracker.createFlow(
        "task", "idea", "idea_tag", "idea_tag_link", "ledger_entry", "ledger_category", emitInitialState = false,
    )

    internal val taskChanges = db.invalidationTracker.createFlow("task", emitInitialState = false)

    internal val ideaChanges = db.invalidationTracker.createFlow(
        "idea", "idea_tag", "idea_tag_link", emitInitialState = false,
    )

    data class IdeaIndex(val tags: List<IdeaTagCount>, val untagged: Int) {
        val empty get() = tags.isEmpty() && untagged == 0
    }

    suspend fun ideaIndex() = IdeaIndex(dao.ideaTagCounts(), dao.untaggedCount())

    internal data class Page(val items: List<SearchItem>, val cursor: SearchCursor?)

    internal suspend fun page(query: SearchQuery, after: SearchCursor? = null, limit: Int = PAGE_SIZE): Page =
        readPage(query, limit, 0, after)

    suspend fun search(query: SearchQuery, limit: Int = PAGE_SIZE, offset: Int = 0): List<SearchItem> =
        readPage(query, limit, offset, null).items

    private suspend fun readPage(query: SearchQuery, limit: Int, offset: Int, after: SearchCursor?): Page {
        val criteria = criteria(query)
        if (criteria.kinds.isEmpty()) return Page(emptyList(), null)
        val statement = SearchSql.rows(criteria, limit, offset, after)
        return withContext(Dispatchers.IO) {
            val rows = dao.rows(SimpleSQLiteQuery(statement.sql, statement.args.toTypedArray()))
            val cursor = rows.lastOrNull()?.let {
                val done = if (criteria.terms.isNotEmpty() && it.completedTime != null) 1 else 0
                SearchCursor(it.tier, done, it.updateTime, it.kind, it.id)
            }
            val tags = if (!criteria.matchIdeaTags) emptyMap() else {
                rows.filter { it.kind == SearchKind.IDEA.name }.map { it.id }.chunked(900).flatMap { dao.resultTags(it) }.groupBy { it.ideaId }
            }
            Page(rows.map { item(it, criteria, if (it.kind == SearchKind.IDEA.name) tags[it.id].orEmpty() else emptyList()) }, cursor)
        }
    }

    /** 搜索页按当前范围统计。未锁定时返回条件允许的所有分类计数。 */
    suspend fun counts(query: SearchQuery, locked: Boolean = false): Map<SearchKind, Int> {
        // 只统计当前条件允许的类型：待办状态只作用于待办，收支和金额只作用于账目。
        val criteria = criteria(if (locked) query else query.copy(kinds = query.filters.allowedKinds()))
        if (criteria.kinds.isEmpty()) return emptyMap()
        val statement = SearchSql.counts(criteria)
        return withContext(Dispatchers.IO) {
            dao.counts(SimpleSQLiteQuery(statement.sql, statement.args.toTypedArray()))
                .mapNotNull { row -> SearchKind.entries.firstOrNull { it.name == row.kind }?.let { it to row.total } }
                .toMap()
        }
    }

    private fun criteria(query: SearchQuery): SearchCriteria {
        val now = time.nowMillis()
        val zoneId = zone()
        val filters = query.filters
        val allowed = filters.allowedKinds()
        val kinds = if (query.kinds.isEmpty()) allowed else query.kinds intersect allowed
        val window = filters.time?.window(now, zoneId)
        return SearchCriteria(
            kinds = kinds,
            phrase = query.text.trim(),
            terms = SearchTerms.expand(query.text),
            filters = filters,
            window = window,
            fromDate = window?.let { localDateOf(it.startMs, zoneId) },
            toDateExclusive = window?.let { localDateOf(it.endMs, zoneId) },
            today = localDateOf(now, zoneId),
            nowTime = timeOfDay(now, zoneId),
            matchIdeaTags = filters.ideaTags != null || query.matchIdeaTags,
        )
    }

    private fun item(row: SearchRow, criteria: SearchCriteria, tags: List<IdeaResultTag>): SearchItem {
        val kind = SearchKind.entries.first { it.name == row.kind }
        val needles = criteria.terms.flatMap { it.variants }
        val note = row.snippet.orEmpty()
        val category = row.categoryName.orEmpty()
        val title = when (kind) {
            SearchKind.TODO, SearchKind.LEDGER -> row.title.orEmpty()
            SearchKind.IDEA -> row.title.orEmpty()
        }
        val snippet = when (kind) {
            SearchKind.TODO, SearchKind.LEDGER -> note.takeIf { it.isNotBlank() }?.let { SearchSnippets.snippet(it, needles) }
            SearchKind.IDEA -> {
                val content = row.snippet.orEmpty()
                if (criteria.filters.ideaTags != null && content.length > SearchSnippets.SHORT_PREVIEW_LENGTH) {
                    // 展平空行，缩短前文，保证大字下两行内也能看见命中词。
                    SearchSnippets.snippet(content.replace('\n', ' ').replace('\r', ' '), needles, leading = 8)
                } else SearchSnippets.snippet(content, needles)
            }
        }
        val fields = when (kind) {
            SearchKind.TODO -> listOf(title, note)
            SearchKind.LEDGER -> listOf(title, note, category)
            SearchKind.IDEA -> listOf(row.title.orEmpty(), row.snippet.orEmpty()) + tags.map { it.name }
        }
        val matchedVia = criteria.terms.firstNotNullOfOrNull { term ->
            if (fields.any { it.contains(term.word, ignoreCase = true) }) null
            else term.variants.drop(1).firstOrNull { variant -> fields.any { it.contains(variant, ignoreCase = true) } }
        }
        return SearchItem(
            kind = kind,
            id = row.id,
            title = title,
            ledgerTitle = row.title.takeIf { kind == SearchKind.LEDGER },
            ledgerNote = row.snippet.takeIf { kind == SearchKind.LEDGER },
            titleHighlights = SearchSnippets.highlightRanges(title, needles),
            snippet = snippet,
            matchedVia = matchedVia,
            dueDate = row.dueDate,
            dueTime = row.dueTime,
            completed = row.completedTime != null,
            amountFen = row.amountFen,
            income = row.entryType != null && row.entryType != "expense",
            refund = row.isRefund == 1,
            categoryName = category.ifEmpty { "未分类" },
            categoryHighlights = SearchSnippets.highlightRanges(category, needles),
            occurredAt = row.occurredTime,
            tier = row.tier,
            ideaTags = tags.map { tag ->
                val matched = criteria.filters.ideaTags?.ids?.contains(tag.id) == true ||
                    needles.any { tag.name.contains(it, ignoreCase = true) }
                SearchTag(tag.id, tag.name, tag.hidden, matched)
            }.sortedByDescending { it.matched },
        )
    }
}
