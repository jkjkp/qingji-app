package cn.jkp.qingji.data.ledger

import androidx.sqlite.db.SimpleSQLiteQuery
import cn.jkp.qingji.domain.ledger.TrendSample
import java.security.MessageDigest

/** 空时间范围只由调用方明确选择全部历史时使用。 */
internal data class LedgerQuery(
    val period: Pair<Long, Long>?,
    val category: String? = null,
    val type: String? = null,
    val refunds: Boolean = false,
    val keyword: String? = null,
    val id: Long? = null,
    val exactTitle: String? = null,
    val missing: Boolean? = null,
    val byAmount: Boolean = false,
    val mode: String = "total",
)

data class LedgerCounts(val count: Long, val missing: Long, val expense: Long, val income: Long)
data class LedgerMatch(@androidx.room.Embedded val entry: LedgerEntryEntity, val category: String)
internal data class LedgerRead(
    val totals: LedgerCounts, val version: String, val items: List<LedgerMatch>,
    val next: String?, val points: List<CategoryAmount>, val samples: List<TrendSample>,
)

// 与 Kotlin Char.isWhitespace 一致，覆盖旧数据中的制表符、不换行空格和全角空格。
private val spaces = (Char.MIN_VALUE..Char.MAX_VALUE).filter { it.isWhitespace() }.joinToString("")
private val emptyTitle = "length(trim(coalesce(e.title,''), '$spaces')) = 0"

internal fun LedgerDao.readLedger(q: LedgerQuery, handle: String?, limit: Int): LedgerRead? {
    val args = mutableListOf<Any>()
    val where = buildString {
        append(" FROM ledger_entry e JOIN ledger_category c ON c.id=e.category_id WHERE e.is_deleted=0")
        q.period?.let { append(" AND e.occurred_time>=? AND e.occurred_time<?"); args.add(it.first); args.add(it.second) }
        q.category?.let { append(" AND c.name=?"); args.add(it) }
        q.type?.let { append(" AND e.entry_type=?"); args.add(it) }
        if (q.refunds) append(" AND e.is_refund=1")
        q.id?.let { append(" AND e.id=?"); args.add(it) }
        q.exactTitle?.let { append(" AND e.title=?"); args.add(it) }
        q.missing?.let { append(if (it) " AND ($emptyTitle)" else " AND NOT ($emptyTitle)") }
        q.keyword?.let {
            append(" AND (instr(lower(e.title),?) OR instr(lower(e.note),?) OR instr(lower(c.name),?))")
            repeat(3) { _ -> args.add(it.lowercase()) }
        }
    }
    fun statement(sql: String) = SimpleSQLiteQuery(sql, args.toTypedArray())
    val totals = readCounts(statement("""SELECT count(*) AS count,
        count(CASE WHEN $emptyTitle THEN 1 END) AS missing,
        coalesce(sum(CASE WHEN e.entry_type='expense' THEN e.amount_fen END),0) AS expense,
        coalesce(sum(CASE WHEN e.entry_type='income' THEN e.amount_fen END),0) AS income $where"""))
    // 不以 max(update_time) 识别版本。同一毫秒修改、删除、覆盖恢复都可能留下相同的时间。
    val digest = MessageDigest.getInstance("SHA-256")
    fun field(v: String?) {
        val bytes = v?.toByteArray()
        digest.update((bytes?.size ?: -1).toString().toByteArray())
        digest.update(0)
        if (bytes != null) digest.update(bytes)
    }
    field(where)
    args.forEach { field(it.toString()) }
    field(q.mode)
    field(q.byAmount.toString())
    readVersion(statement("SELECT e.*, c.name $where ORDER BY e.id")).use { c ->
        while (c.moveToNext()) for (i in 0 until c.columnCount) field(c.getString(i))
    }
    val version = android.util.Base64.encodeToString(digest.digest(), android.util.Base64.URL_SAFE or
        android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
    val audit = q.mode == "title_audit"
    val count = if (audit) totals.missing else totals.count
    val start = "$version:first"
    // 图表与汇总使用同一事务和筛选条件，不受明细分页影响。
    val points = queryPoints(q,where,args)
    val samples = if (q.mode == "trend" || q.mode == "balance") readTrendSamples(statement(
        "SELECT e.occurred_time AS occurredTime, e.entry_type='income' AS income, e.amount_fen AS amountFen $where"
    )) else emptyList()
    if (handle == null && !audit && q.mode!="overview" && count > limit) {
        return LedgerRead(totals,version,emptyList(),start,points,samples)
    }
    val sort = if (q.byAmount) "e.amount_fen" else "e.occurred_time"
    val sql = buildString {
        append("SELECT e.*,c.name AS category $where")
        if (audit) append(" AND ($emptyTitle)")
        if (handle != null && handle != start) {
            val cursor = handle.split(':')
            if (cursor.size != 3 || cursor.first() != version) return null
            val key = cursor[1].toLongOrNull() ?: return null
            val id = cursor[2].toLongOrNull() ?: return null
            append(" AND ($sort < ? OR ($sort = ? AND e.id < ?))")
            args.addAll(listOf(key,key,id))
        }
        append(" ORDER BY $sort DESC, e.id DESC LIMIT ?")
        args.add(limit + 1)
    }
    val page = readMatches(statement(sql))
    val next = if (page.size <= limit) null else page[limit - 1].entry.run {
        "$version:${if (q.byAmount) amountFen else occurredTime}:$id"
    }
    return LedgerRead(totals,version,page.take(limit),next,points,samples)
}

private fun LedgerDao.queryPoints(q: LedgerQuery, where: String, args: List<Any>): List<CategoryAmount> {
    val sql = when (q.mode) {
        "category_rank", "category_share" -> """SELECT c.id AS id,c.name AS name,
            sum(CASE WHEN e.entry_type='expense' THEN e.amount_fen ELSE -e.amount_fen END) AS amount
            $where AND (e.entry_type='expense' OR e.is_refund=1) GROUP BY c.id ORDER BY amount DESC,c.id"""
        else -> return emptyList()
    }
    return readPoints(SimpleSQLiteQuery(sql, args.toTypedArray()))
}
