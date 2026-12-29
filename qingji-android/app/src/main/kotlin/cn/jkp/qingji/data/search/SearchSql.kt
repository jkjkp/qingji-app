package cn.jkp.qingji.data.search

import cn.jkp.qingji.domain.search.LedgerFlow
import cn.jkp.qingji.domain.search.SearchFilters
import cn.jkp.qingji.domain.search.SearchKind
import cn.jkp.qingji.domain.search.SearchTerm
import cn.jkp.qingji.domain.search.SearchTerms
import cn.jkp.qingji.domain.search.TimeWindow
import cn.jkp.qingji.domain.search.TodoStatus
import java.time.LocalDate

internal data class SearchCursor(val tier: Int, val completed: Int, val updated: Long, val kind: String, val id: Long)

internal data class SqlStatement(val sql: String, val args: List<Any?>)

/** 一次查询需要的全部条件，时间窗口已由仓库按设备时区换算成毫秒与日期。 */
internal data class SearchCriteria(
    val kinds: Set<SearchKind>,
    val phrase: String,
    val terms: List<SearchTerm>,
    val filters: SearchFilters,
    val window: TimeWindow?,
    val fromDate: LocalDate?,
    val toDateExclusive: LocalDate?,
    val today: LocalDate,
    val nowTime: String,
    val matchIdeaTags: Boolean = filters.ideaTags != null,
)

/**
 * 三类记录用 UNION ALL 拼成一张结果表，排序档位用 CASE 在 SQL 里算。
 * 这里只拼接固定片段；用户关键词与筛选值全部走绑定参数。
 */
internal object SearchSql {
    private const val ESCAPE = " ESCAPE '\\'"

    private data class Expr(val sql: String, val args: List<Any?> = emptyList())

    fun rows(c: SearchCriteria, limit: Int, offset: Int, after: SearchCursor? = null): SqlStatement {
        require(c.kinds.isNotEmpty()) { "没有可查询的类型" }
        val args = mutableListOf<Any?>()
        val sql = StringBuilder()
        c.kinds.sortedBy { it.ordinal }.forEachIndexed { index, kind ->
            if (index > 0) sql.append("\nUNION ALL\n")
            branch(sql, args, kind, c, withTier = true)
        }
        if (after != null) {
            // 按完整排序键翻页，跨类型 ID 相同、同毫秒写入与已完成降序都要保持原顺序。
            sql.insert(0, "SELECT * FROM (")
            sql.append(") WHERE (tier, completed_sort, -update_time, kind, id) > (?, ?, -?, ?, ?)")
            args.addAll(listOf(after.tier, after.completed, after.updated, after.kind, after.id))
        }
        sql.append("\nORDER BY tier ASC, completed_sort ASC,")
        // 同一档内已完成待办排在未完成之后；其余按最近修改时间降序，再用类型和 ID 保证稳定。
        sql.append(" update_time DESC, kind ASC, id ASC")
        sql.append("\nLIMIT ? OFFSET ?")
        args += limit
        args += offset
        return SqlStatement(sql.toString(), args)
    }

    fun counts(c: SearchCriteria): SqlStatement {
        require(c.kinds.isNotEmpty()) { "没有可查询的类型" }
        val args = mutableListOf<Any?>()
        val inner = StringBuilder()
        c.kinds.sortedBy { it.ordinal }.forEachIndexed { index, kind ->
            if (index > 0) inner.append("\nUNION ALL\n")
            inner.append("SELECT '${kind.name}' AS kind, COUNT(*) AS total FROM (")
            branch(inner, args, kind, c, withTier = false)
            inner.append(")")
        }
        return SqlStatement("SELECT * FROM ($inner) WHERE total > 0", args)
    }

    private fun branch(
        sql: StringBuilder,
        args: MutableList<Any?>,
        kind: SearchKind,
        c: SearchCriteria,
        withTier: Boolean,
    ) {
        // tier 出现在 SELECT 里，参数必须先于 WHERE 追加，顺序才与占位符一致。
        val tier = if (withTier && c.terms.isNotEmpty()) tierExpr(kind, c) else Expr("0")
        // 需求 5.9：只有带关键词时才把已完成待办排后；仅筛选时纯按最近修改时间降序。
        val completedSort = if (c.terms.isNotEmpty()) "CASE WHEN t.completed_time IS NOT NULL THEN 1 ELSE 0 END" else "0"
        args.addAll(tier.args)
        when (kind) {
            SearchKind.TODO -> {
                sql.append("SELECT 'TODO' AS kind, t.id AS id")
                if (withTier) sql.append(
                    ", t.title AS title, t.note AS snippet, 0 AS amount_fen, NULL AS entry_type," +
                        " 0 AS is_refund, NULL AS category_name, NULL AS occurred_time," +
                        " COALESCE(t.due_date, t.start_date) AS due_date," +
                        " CASE WHEN t.due_date IS NOT NULL THEN t.due_time ELSE t.start_time END AS due_time," +
                        " t.completed_time AS completed_time, t.update_time AS update_time, ${tier.sql} AS tier," +
                        " $completedSort AS completed_sort",
                )
                sql.append(" FROM task t WHERE t.is_deleted = 0")
            }
            SearchKind.LEDGER -> {
                sql.append("SELECT 'LEDGER' AS kind, e.id AS id")
                if (withTier) sql.append(
                    ", e.title AS title, e.note AS snippet, e.amount_fen AS amount_fen," +
                        " e.entry_type AS entry_type, e.is_refund AS is_refund," +
                        " c.name AS category_name, e.occurred_time AS occurred_time," +
                        " NULL AS due_date, NULL AS due_time, NULL AS completed_time," +
                        " e.update_time AS update_time, ${tier.sql} AS tier, 0 AS completed_sort",
                )
                sql.append(" FROM ledger_entry e LEFT JOIN ledger_category c ON c.id = e.category_id")
                sql.append(" WHERE e.is_deleted = 0")
            }
            SearchKind.IDEA -> {
                sql.append("SELECT 'IDEA' AS kind, i.id AS id")
                if (withTier) sql.append(
                    ", IFNULL(i.title, '') AS title, i.content AS snippet, 0 AS amount_fen, NULL AS entry_type," +
                        " 0 AS is_refund, NULL AS category_name, i.occurred_time AS occurred_time," +
                        " NULL AS due_date, NULL AS due_time, NULL AS completed_time," +
                        " i.update_time AS update_time, ${tier.sql} AS tier, 0 AS completed_sort",
                )
                sql.append(" FROM idea i WHERE i.is_deleted = 0")
            }
        }
        keywordExpr(kind, c)?.let {
            sql.append(" AND ").append(it.sql)
            args.addAll(it.args)
        }
        val filter = filterExpr(kind, c)
        if (filter.sql.isNotEmpty()) {
            sql.append(" AND (").append(filter.sql).append(")")
            args.addAll(filter.args)
        }
    }

    private fun fields(kind: SearchKind): List<String> = when (kind) {
        SearchKind.TODO -> listOf("t.title", "IFNULL(t.note, '')")
        SearchKind.LEDGER -> listOf("IFNULL(e.title, '')", "IFNULL(e.note, '')", "IFNULL(c.name, '')")
        SearchKind.IDEA -> listOf("IFNULL(i.title, '')", "i.content")
    }

    private fun primaryFields(kind: SearchKind): List<String> = when (kind) {
        SearchKind.TODO -> listOf("t.title")
        SearchKind.LEDGER -> listOf("e.title", "c.name")
        SearchKind.IDEA -> listOf("IFNULL(i.title, '')", "i.content")
    }

    // 用 EXISTS 避免同一条想法因多个匹配标签在计数或翻页时重复出现。
    private const val TAG_LINKS = " FROM idea_tag_link l JOIN idea_tag g ON g.id = l.tag_id" +
        " WHERE l.idea_id = i.id AND l.is_deleted = 0"

    private fun matches(kind: SearchKind, c: SearchCriteria): List<String> {
        val expressions = fields(kind).map { "$it LIKE ?$ESCAPE" }
        return if (kind == SearchKind.IDEA && c.matchIdeaTags)
            expressions + "EXISTS (SELECT 1$TAG_LINKS AND g.name LIKE ?$ESCAPE)"
        else expressions
    }

    /** 每个词都要命中；一个词可以落在不同字段。 */
    private fun keywordExpr(kind: SearchKind, c: SearchCriteria): Expr? {
        if (c.terms.isEmpty()) return null
        val args = mutableListOf<Any?>()
        val searchable = matches(kind, c)
        val groups = c.terms.map { term ->
            val ors = mutableListOf<String>()
            term.variants.distinct().forEach { variant ->
                val pattern = SearchTerms.likePattern(variant)
                searchable.forEach { field ->
                    ors += field
                    args += pattern
                }
            }
            "(" + ors.joinToString(" OR ") + ")"
        }
        return Expr(groups.joinToString(" AND "), args)
    }

    /**
     * 0：完整短语命中主要字段；1：完整短语命中备注或所有原词分别命中；2：只有同义词才全部命中。
     */
    private fun tierExpr(kind: SearchKind, c: SearchCriteria): Expr {
        val args = mutableListOf<Any?>()
        val fields = matches(kind, c)
        val phrase = SearchTerms.likePattern(c.phrase)
        val phrasePrimary = primaryFields(kind).joinToString(" OR ") {
            args += phrase
            "$it LIKE ?$ESCAPE"
        }
        val phraseAny = fields.map { field ->
            args += phrase
            field
        }.joinToString(" OR ")
        val original = c.terms.map { term ->
            val word = SearchTerms.likePattern(term.word)
            val ors = fields.map { field ->
                args += word
                field
            }
            "(" + ors.joinToString(" OR ") + ")"
        }.joinToString(" AND ")
        return Expr(
            "CASE WHEN ($phrasePrimary) THEN 0" +
                " WHEN (($phraseAny) OR ($original)) THEN 1 ELSE 2 END",
            args,
        )
    }

    private fun filterExpr(kind: SearchKind, c: SearchCriteria): Expr {
        val args = mutableListOf<Any?>()
        val parts = mutableListOf<String>()
        val window = c.window
        when (kind) {
            SearchKind.TODO -> {
                val effDue = "COALESCE(t.due_date, t.start_date)"
                val effStart = "COALESCE(t.start_date, t.due_date)"
                val effTime = "(CASE WHEN t.due_date IS NOT NULL THEN t.due_time ELSE t.start_time END)"
                if (c.filters.noDeadline) parts += "$effDue IS NULL"
                // 没有日期安排的待办不会被时间条件带出，不拿创建日期补；跨天任务按区间与时间窗口相交匹配。
                val from = c.fromDate
                val to = c.toDateExclusive
                if (window != null && from != null && to != null) {
                    parts += "$effDue IS NOT NULL"
                    parts += "$effStart < ?"
                    args += to.toString()
                    parts += "$effDue >= ?"
                    args += from.toString()
                }
                when (c.filters.todoStatus) {
                    TodoStatus.OPEN -> parts += "t.completed_time IS NULL"
                    TodoStatus.DONE -> parts += "t.completed_time IS NOT NULL"
                    TodoStatus.IN_PROGRESS, TodoStatus.OVERDUE -> {
                        parts += "t.completed_time IS NULL"
                        val overdue = "($effDue IS NOT NULL AND ($effDue < ? OR " +
                            "($effDue = ? AND $effTime IS NOT NULL AND $effTime <= ?)))"
                        parts += if (c.filters.todoStatus == TodoStatus.IN_PROGRESS) "NOT $overdue" else overdue
                        args += c.today.toString()
                        args += c.today.toString()
                        args += c.nowTime
                    }
                    null -> Unit
                }
            }
            SearchKind.LEDGER -> {
                if (window != null) {
                    parts += "e.occurred_time >= ?"
                    args += window.startMs
                    parts += "e.occurred_time < ?"
                    args += window.endMs
                }
                when (c.filters.flow) {
                    LedgerFlow.EXPENSE -> parts += "e.entry_type = 'expense'"
                    LedgerFlow.INCOME -> parts += "(e.entry_type = 'income' AND e.is_refund = 0)"
                    LedgerFlow.REFUND -> parts += "e.is_refund = 1"
                    null -> Unit
                }
                c.filters.amount?.let { amount ->
                    amount.minFen?.let {
                        parts += "ABS(e.amount_fen) >= ?"
                        args += it
                    }
                    amount.maxFen?.let {
                        parts += "ABS(e.amount_fen) <= ?"
                        args += it
                    }
                }
            }
            SearchKind.IDEA -> {
                if (window != null) {
                    parts += "i.occurred_time >= ?"
                    args += window.startMs
                    parts += "i.occurred_time < ?"
                    args += window.endMs
                }
                val tags = c.filters.ideaTags
                if (tags?.untagged == true) parts += "NOT EXISTS (SELECT 1$TAG_LINKS)"
                if (tags != null && tags.ids.isNotEmpty()) {
                    val slots = tags.ids.joinToString(",") { "?" }
                    parts += "(SELECT COUNT(*)$TAG_LINKS AND l.tag_id IN ($slots)) = ?"
                    args.addAll(tags.ids)
                    args += tags.ids.size
                }
            }
        }
        return Expr(parts.joinToString(" AND "), args)
    }
}
