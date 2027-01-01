package cn.jkp.qingji.data.ledger

import cn.jkp.qingji.domain.DeleteKind
import cn.jkp.qingji.data.database.deletionStore
import androidx.room.withTransaction
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.activity.ActivityAction
import cn.jkp.qingji.data.activity.ActivityRecorder
import cn.jkp.qingji.data.activity.ActivitySnapshot
import cn.jkp.qingji.data.activity.activityStamp
import cn.jkp.qingji.data.activity.change
import cn.jkp.qingji.data.activity.excerpt
import cn.jkp.qingji.domain.time.TimeProvider
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.domain.ledger.money
import cn.jkp.qingji.domain.ledger.parseAmountFen
import cn.jkp.qingji.domain.ledger.StatsPeriod
import cn.jkp.qingji.domain.ledger.TrendGrain
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import cn.jkp.qingji.domain.activity.ActivityKind

data class LedgerInput(
    val type: String, val refund: Boolean, val amount: String, val categoryId: Long,
    val note: String, val occurredTime: Long, val title: String = "", val fxSnapshot: String? = null,
)
data class DeletedEntry(val id: Long, val token: Long)

class LedgerRepository(internal val db: QingjiDatabase, internal val time: TimeProvider = SystemTimeProvider) {
    internal val exchangeRates get() = db.exchangeRates
    private val entries = db.ledger()
    internal val categories = db.ledgerCategories()
    private val activity = ActivityRecorder(db.activityEvents(), time)
    internal suspend fun read(query: LedgerQuery, cursor: String?, limit: Int) =
        db.withTransaction { entries.readLedger(query, cursor, limit) }

    suspend fun daily(start: Long,end: Long,category: Long?) = entries.daily(start,end,category)
    fun observeCategories() = categories.observeAll()
    fun observeEntries(start: Long, end: Long) = entries.observeEntries(start, end)
    /** 类别详情用：该类别下全部未删除账目，按发生时间倒序。 */
    fun observeCategoryEntries(categoryId: Long) = entries.observeCategoryEntries(categoryId)
    fun observeTotals(start: Long, end: Long, category: Long? = null) = entries.observeTotals(start, end, category)
    fun observeCategoryAmounts(start: Long, end: Long) = entries.observeCategoryAmounts(start, end)

    // 同一次读取覆盖概览、排行和明细，编辑或撤销时不混用不同版本的分子和分母。
    internal fun observeStatistics(period: StatsPeriod, zone: ZoneId, grains: List<TrendGrain>) =
        db.invalidationTracker.createFlow("ledger_entry", "ledger_category").map {
            val start = period.from(zone)
            val end = period.until(zone)
            val snapshot = db.withTransaction {
                LedgerStatsSnapshot(
                    entries.entriesInPeriod(start, end),
                    entries.periodTotals(start, end),
                    entries.periodTotals(period.previous.from(zone), start),
                    entries.categoryAmounts(start, end, gross = true),
                    entries.categoryAmounts(start, end, gross = false),
                )
            }
            LedgerStatistics(snapshot, period, zone, grains)
        }.flowOn(Dispatchers.Default)

    /** 搜索结果点开时按 ID 重新读取；已删除的账目当作不存在。 */
    suspend fun findEntry(id: Long): LedgerEntryEntity? = withContext(Dispatchers.IO) {
        entries.find(id)?.takeIf { !it.isDeleted }
    }

    suspend fun save(id: Long?, input: LedgerInput): Long = db.withTransaction {
        val amount = parseAmountFen(input.amount)
        val fx = input.fxSnapshot?.let { cn.jkp.qingji.domain.ledger.ForeignMoney.decode(it).verify(amount) }
        require(input.type in listOf("expense", "income")) { "收支类型无效" }
        require(!input.refund || input.type == "income") { "退款必须记为收入" }
        val old = id?.let { requireNotNull(entries.find(it)) { "账目已不存在" } }
        require(old == null || !old.isDeleted) { "账目已删除" }
        val category = requireNotNull(categories.find(input.categoryId)) { "请选择类别" }
        require(!category.isDeleted || old?.categoryId == category.id) { "此类别已删除，请重新选择" }
        checkCapacity(amount, old?.amountFen ?: 0)
        val now = time.nowMillis()
        val entry = LedgerEntryEntity(id = id ?: 0, entryType = input.type, isRefund = input.refund,
            fxSnapshot = fx?.json()?.toString(), amountFen = amount, categoryId = category.id, note = input.note.trim().ifEmpty { null },
            title = input.title.trim().ifEmpty { null },
            occurredTime = input.occurredTime, createTime = old?.createTime ?: now,
            updateTime = maxOf(now, old?.updateTime ?: now))
        val savedId = if (old == null) entries.insert(entry) else {
            check(entries.update(entry) == 1)
            old.id
        }
        activity.record(ActivityKind.LEDGER, if (old == null) ActivityAction.CREATE else ActivityAction.UPDATE,
            savedId, entry.snapshot(category.name, old))
        savedId
    }

    /** 批量补标题及其撤销都只写该字段，原样保留历史备注、类别和时间。 */
    internal suspend fun changeTitle(id: Long, title: String?) = db.withTransaction {
        val old = requireNotNull(entries.find(id)?.takeUnless { it.isDeleted })
        val next = old.copy(title=title,updateTime=maxOf(old.updateTime,time.nowMillis()))
        check(entries.update(next)==1)
        activity.record(ActivityKind.LEDGER,ActivityAction.UPDATE,id,
            next.snapshot(requireNotNull(categories.find(old.categoryId)).name,old))
    }

    private fun LedgerEntryEntity.direction() = when {
        isRefund -> "退款"
        entryType == "income" -> "收入"
        else -> "支出"
    }

    private fun LedgerEntryEntity.snapshot(category: String, old: LedgerEntryEntity? = null): ActivitySnapshot {
        val changes = buildList {
            if (old == null) return@buildList
            change("金额", "¥${money(old.amountFen)}", "¥${money(amountFen)}")
            change("类型", old.direction(), direction())
            if (old.categoryId != categoryId) change("类别", categories.find(old.categoryId)?.name, category)
            change("标题", old.title, title)
            change("备注", old.note, note)
            change("时间", activityStamp(old.occurredTime), activityStamp(occurredTime))
        }
        return ActivitySnapshot(
            title = (title ?: note)?.excerpt() ?: direction(),
            detail = listOfNotNull(
                "退款".takeIf { isRefund && (title != null || note != null) },
                note?.excerpt()?.takeIf { title != null },
            ).joinToString(" · "),
            amountFen = if (entryType == "expense") -amountFen else amountFen,
            labels = listOf(category.excerpt(24)), changes = changes,
        )
    }

    // Bound the total absolute amount so every SQL SUM remains an exact 64-bit integer.
    private fun checkCapacity(amount: Long, replacing: Long = 0) {
        require(amount <= Long.MAX_VALUE - (entries.activeAmount() - replacing)) { "累计金额过大" }
    }

    private fun amounts(ids: List<Long>): DeleteAmounts =
        ids.chunked(500).map(entries::deleteAmounts).reduce { a, b ->
            DeleteAmounts(Math.addExact(a.expense, b.expense), Math.addExact(a.income, b.income),
                Math.addExact(a.refunds, b.refunds))
        }

    internal val deletions by lazy {
        db.deletionStore(
            DeleteKind.Ledger, entries::forDeletion, LedgerEntryEntity::id,
            title = { row -> row.title ?: row.note?.takeIf { it.isNotBlank() } ?: categories.find(row.categoryId)?.name.orEmpty() },
            impact = { rows ->
                val totals = amounts(rows.map { it.id })
                "支出 ¥${money(totals.expense)}，收入 ¥${money(totals.income)}（含退款 ¥${money(totals.refunds)}）。删除后将同步更新统计。"
            },
            remove = { row, minimum -> deleteRow(row, minimum).token },
            beforeRestore = { ids ->
                val total = amounts(ids)
                checkCapacity(Math.addExact(total.expense, total.income))
            },
            restore = { id, token -> restoreRow(DeletedEntry(id, token)) },
        )
    }

    internal val labelDeletions by lazy {
        db.deletionStore(
            DeleteKind.Category, categories::forDeletion, LedgerCategoryEntity::id, LedgerCategoryEntity::name,
            impact = { rows ->
                val used = if (rows.size == 1) "已关联 ${categories.activeEntryCount(rows.single().id)} 条账目。" else ""
                "${used}保留历史账目及关联，新增时不再显示这些类别；可在标签管理右上角「更多选项」的「已删除类别」中恢复。"
            },
            remove = { row, minimum ->
                val token = maxOf(minimum, time.nowMillis(), Math.addExact(row.updateTime, 1))
                check(categories.update(row.copy(isDeleted = true, deleteTime = token, updateTime = token)) == 1)
                token
            },
            restore = ::restoreCategoryRow,
        )
    }

    suspend fun delete(id: Long): DeletedEntry = db.withTransaction {
        val old = requireNotNull(entries.find(id)) { "账目已不存在" }
        require(!old.isDeleted) { "账目已删除" }
        deleteRow(old)
    }

    private fun deleteRow(old: LedgerEntryEntity, minimum: Long = Long.MIN_VALUE): DeletedEntry {
        val id = old.id
        val token = maxOf(minimum, time.nowMillis(), Math.addExact(old.updateTime, 1))
        check(entries.update(old.copy(isDeleted = true, deleteTime = token, updateTime = token)) == 1)
        activity.record(ActivityKind.LEDGER, ActivityAction.DELETE, id, old.snapshot(categories.find(old.categoryId)?.name ?: "未分类"))
        return DeletedEntry(id, token)
    }

    suspend fun restore(deleted: DeletedEntry) = db.withTransaction {
        restoreRow(deleted, checkAmount = true)
    }

    private fun restoreRow(deleted: DeletedEntry, checkAmount: Boolean = false) {
        val old = requireNotNull(entries.find(deleted.id)) { "账目已不存在" }
        require(old.isDeleted && old.deleteTime == deleted.token) { "此删除已失效" }
        requireNotNull(categories.find(old.categoryId)) { "原类别不存在" }
        if (checkAmount) checkCapacity(old.amountFen)
        check(entries.restore(deleted.id, deleted.token, maxOf(time.nowMillis(), old.updateTime)) == 1)
        activity.undoDelete(ActivityKind.LEDGER, deleted.id)
    }

    suspend fun addCategory(rawName: String): Long = db.withTransaction {
        val name = rawName.trim()
        require(name.isNotEmpty()) { "类别名称不能为空" }
        val old = categories.findName(name)
        require(old == null || old.isDeleted) { "类别已存在" }
        val now = time.nowMillis()
        if (old == null) categories.insert(LedgerCategoryEntity(name = name, createTime = now, updateTime = now))
        else { categories.update(old.copy(isDeleted = false, deleteTime = null, updateTime = now)); old.id }
    }

    suspend fun deleteCategory(id: Long): Long = db.withTransaction {
        val old = requireNotNull(categories.find(id)) { "类别不存在" }
        require(!old.isDeleted) { "类别已删除" }
        val now = time.nowMillis()
        check(categories.update(old.copy(isDeleted = true, deleteTime = now, updateTime = now)) == 1)
        now
    }

    /** 原地改名：账目按 id 关联，历史账目、统计与搜索会同步显示新名称。 */
    suspend fun renameCategory(id: Long, rawName: String): Long = db.withTransaction {
        val name = rawName.trim()
        require(name.isNotEmpty()) { "类别名称不能为空" }
        val old = requireNotNull(categories.find(id)) { "类别不存在" }
        require(!old.isDeleted) { "类别已删除" }
        require(name != old.name) { "新名称与原名称相同" }
        require(categories.byName(name).none { it.id != id }) { "已有同名类别" }
        check(categories.update(old.copy(name = name, updateTime = time.nowMillis())) == 1)
        id
    }

    suspend fun restoreCategory(id: Long, token: Long) = db.withTransaction {
        restoreCategoryRow(id, token)
    }

    private fun restoreCategoryRow(id: Long, token: Long) {
        val old = requireNotNull(categories.find(id)) { "类别不存在" }
        require(old.isDeleted && old.deleteTime == token) { "此删除已失效" }
        require(categories.byName(old.name).none { it.id != id && !it.isDeleted }) { "已有同名类别" }
        check(categories.update(old.copy(isDeleted = false, deleteTime = null, updateTime = time.nowMillis())) == 1)
    }

    suspend fun categoryUsage(id: Long): Int = categories.activeEntryCount(id)
}
