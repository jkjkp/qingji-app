package cn.jkp.qingji.data.search

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.idea.IdeaEntity
import cn.jkp.qingji.data.idea.IdeaTagLinkEntity
import cn.jkp.qingji.data.idea.IdeaTagEntity
import cn.jkp.qingji.domain.search.IdeaTagFilter
import cn.jkp.qingji.data.ledger.LedgerCategoryEntity
import cn.jkp.qingji.data.ledger.LedgerEntryEntity
import cn.jkp.qingji.data.task.TaskEntity
import cn.jkp.qingji.domain.time.TimeProvider
import cn.jkp.qingji.domain.search.AmountRange
import cn.jkp.qingji.domain.search.LedgerFlow
import cn.jkp.qingji.domain.search.SearchFilters
import cn.jkp.qingji.domain.search.SearchKind
import cn.jkp.qingji.domain.search.SearchQuery
import cn.jkp.qingji.domain.search.TimeFilter
import cn.jkp.qingji.domain.search.TimePreset
import cn.jkp.qingji.domain.search.TodoStatus
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class SearchDatabaseTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = at("2026-12-10T10:00")
    private lateinit var db: QingjiDatabase
    private lateinit var repo: SearchRepository

    private fun at(local: String): Long =
        LocalDateTime.parse(local).atZone(zone).toInstant().toEpochMilli()

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        repo = SearchRepository(db, TimeProvider { now }, { zone })
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun task(
        title: String,
        note: String? = null,
        due: String? = null,
        dueTime: String? = null,
        completed: Boolean = false,
        deleted: Boolean = false,
        update: Long = 1_000,
    ): Long = db.tasks().insert(
        TaskEntity(
            title = title, note = note, dueDate = due, dueTime = dueTime,
            completedTime = if (completed) at("2026-12-09T09:00") else null,
            isDeleted = deleted, createTime = 1, updateTime = update,
        ),
    )

    private fun category(name: String, deleted: Boolean = false): Long =
        db.ledgerCategories().insert(LedgerCategoryEntity(name = name, isDeleted = deleted, createTime = 1, updateTime = 1))

    private fun entry(
        amountFen: Long,
        categoryId: Long,
        note: String? = null,
        type: String = "expense",
        occurred: Long = at("2026-12-09T12:00"),
        refund: Boolean = false,
        deleted: Boolean = false,
        update: Long = 1_000,
    ): Long = db.ledger().insert(
        LedgerEntryEntity(
            entryType = type, isRefund = refund, amountFen = amountFen, categoryId = categoryId,
            note = note, occurredTime = occurred, isDeleted = deleted, createTime = 1, updateTime = update,
        ),
    )

    private fun idea(content: String, occurred: Long = at("2026-12-09T08:00"), deleted: Boolean = false, update: Long = 1_000): Long =
        db.ideas().insert(IdeaEntity(content = content, occurredTime = occurred, isDeleted = deleted, createTime = 1, updateTime = update))

    @Test fun ideaTagMatchesAreScopedUniqueAndRespectHistoryAndTime() = runBlocking {
        val tags = db.ideaTags()
        val trip = tags.insert(IdeaTagEntity(name = "旅行", createTime = 1, updateTime = 1))
        val plan = tags.insert(IdeaTagEntity(name = "旅行计划%", isDeleted = true, createTime = 1, updateTime = 1))
        fun link(id: Long, tag: Long, removed: Boolean = false) {
            tags.insertLink(IdeaTagLinkEntity(ideaId = id, tagId = tag, isDeleted = removed, createTime = 1, updateTime = 1))
        }
        val both = idea("云南", occurred = now)
        val one = idea("青海")
        val none = idea("江南")
        link(both, trip)
        link(both, plan)
        link(one, trip)
        link(none, trip, true)
        link(idea("已删除", deleted = true), plan)
        fun query(text: String = "", filter: IdeaTagFilter = IdeaTagFilter(), time: TimeFilter? = null) =
            SearchQuery(text, setOf(SearchKind.IDEA), SearchFilters(time = time, ideaTags = filter))
        val index = repo.ideaIndex()
        assertEquals(1, index.untagged)
        assertEquals(listOf(2, 1), index.tags.map { it.total })
        assertTrue(index.tags.last().hidden)
        assertTrue(repo.search(SearchQuery("旅行")).isEmpty())
        val mixed = SearchQuery("旅行", matchIdeaTags = true)
        assertEquals(2, repo.counts(mixed)[SearchKind.IDEA])
        assertEquals(listOf(both, one), repo.search(mixed).map { it.id })
        assertTrue(repo.search(mixed).all { item -> item.ideaTags.any { it.matched } })
        assertEquals(2, repo.counts(query("旅行"))[SearchKind.IDEA])
        assertEquals(listOf(both, one), repo.search(query("旅行")).map { it.id })
        assertEquals(both, repo.search(query("云南 旅行")).single().id)
        assertEquals(both, repo.search(query("%")).single().id)
        assertEquals(both, repo.search(query(filter = IdeaTagFilter(setOf(trip, plan)))).single().id)
        assertEquals(both, repo.search(query("旅行", time = TimeFilter(TimePreset.TODAY))).single().id)
        assertEquals(none, repo.search(query(filter = IdeaTagFilter(untagged = true))).single().id)
        val page = repo.page(query("旅行"), limit = 1)
        assertEquals(2, page.items.single().ideaTags.size)
        assertEquals(one, repo.page(query("旅行"), page.cursor).items.single().id)
    }

    @Test
    fun keywordMatchesAllThreeKindsAndSkipsDeleted() = runBlocking {
        task(title = "开会", note = "讨论午饭")
        val categoryId = category("餐饮")
        entry(amountFen = 3500, categoryId = categoryId, note = "楼下午饭")
        idea("午饭吃面")
        task(title = "午饭清单", deleted = true)
        idea("午饭草稿", deleted = true)

        val items = repo.search(SearchQuery(text = "午饭"))
        assertEquals(3, items.size)
        assertEquals(setOf(SearchKind.TODO, SearchKind.LEDGER, SearchKind.IDEA), items.map { it.kind }.toSet())
    }

    @Test
    fun synonymsRankLastAndSayWhatMatched() = runBlocking {
        val direct = task(title = "午饭", update = 400)
        val noteOnly = task(title = "开会", note = "午饭", update = 300)
        val synonym = idea("想吃午餐", update = 200)

        val items = repo.search(SearchQuery(text = "午饭"))
        assertEquals(listOf(direct, noteOnly, synonym), items.map { it.id })
        assertEquals(listOf(0, 1, 2), items.map { it.tier })
        assertNull(items[0].matchedVia)
        assertNull(items[1].matchedVia)
        assertEquals("午餐", items[2].matchedVia)
        assertEquals(SearchKind.IDEA, items[2].kind)
    }

    @Test
    fun completedTodosComeAfterOpenOnesInTheSameTier() = runBlocking {
        val open = task(title = "周报", update = 500)
        val done = task(title = "周报", completed = true, update = 900)

        val items = repo.search(SearchQuery(text = "周报"))
        assertEquals(listOf(open, done), items.map { it.id })
    }

    @Test
    fun filtersApplyToTheirOwnKind() = runBlocking {
        val inWeek = task(title = "本周待办", due = "2026-12-08")
        task(title = "下周待办", due = "2026-12-20")
        task(title = "已完成待办", due = "2026-12-09", completed = true)
        val categoryId = category("餐饮")
        val expense = entry(amountFen = 5000, categoryId = categoryId, note = "本周支出")
        entry(amountFen = 8000, categoryId = categoryId, note = "本周收入", type = "income")
        entry(amountFen = 2000, categoryId = categoryId, note = "上月支出", occurred = at("2026-11-01T12:00"))
        val recentIdea = idea("本周想法")

        val week = repo.search(SearchQuery(filters = SearchFilters(time = TimeFilter(TimePreset.THIS_WEEK))))
        assertTrue(week.any { it.id == inWeek })
        assertTrue(week.any { it.id == expense })
        assertTrue(week.any { it.id == recentIdea })
        assertTrue(week.none { it.snippet?.text == "上月支出" })

        val open = repo.search(SearchQuery(filters = SearchFilters(todoStatus = TodoStatus.OPEN)))
        assertEquals(listOf(SearchKind.TODO), open.map { it.kind }.distinct())
        assertTrue(open.none { it.title == "已完成待办" })

        val expenses = repo.search(SearchQuery(filters = SearchFilters(flow = LedgerFlow.EXPENSE)))
        assertEquals(listOf(SearchKind.LEDGER), expenses.map { it.kind }.distinct())
        assertEquals(2, expenses.size)

        val ranged = repo.search(SearchQuery(filters = SearchFilters(amount = AmountRange(3000, 6000))))
        assertEquals(listOf(expense), ranged.map { it.id })
    }

    @Test
    fun cursorMatchesOffsetAcrossTiesAndLockedCounts() = runBlocking {
        repeat(48) { i ->
            task("分页", completed = i % 2 == 0, update = (i % 4).toLong())
            idea("分页", update = (i % 4).toLong())
        }
        val query = SearchQuery("分页", setOf(SearchKind.TODO))
        assertEquals(mapOf(SearchKind.TODO to 48), repo.counts(query, locked = true))
        assertEquals(48, repo.counts(query)[SearchKind.IDEA])
        for (q in listOf(query, query.copy(kinds = emptySet()), query.copy(text = ""))) {
            val expected = repo.search(q, limit = 120)
            val actual = mutableListOf<cn.jkp.qingji.domain.search.SearchItem>()
            var cursor: SearchCursor? = null
            do {
                val page = repo.page(q, cursor)
                actual += page.items
                cursor = page.cursor
                assertTrue(actual.size <= expected.size)
            } while (cursor != null)
            assertEquals(expected, actual)
        }
    }

    @Test
    fun typeCountsAndPaginationStayConsistent() = runBlocking {
        repeat(35) { index -> idea("词条 $index", update = index.toLong()) }

        val query = SearchQuery(text = "词条")
        assertEquals(35, repo.counts(query)[SearchKind.IDEA])
        val first = repo.search(query, limit = 30, offset = 0)
        val second = repo.search(query, limit = 30, offset = 30)
        assertEquals(30, first.size)
        assertEquals(5, second.size)
        assertEquals(35, (first + second).map { it.id }.distinct().size)
    }

    @Test
    fun hiddenCategoryKeepsItsHistorySearchable() = runBlocking {
        val hidden = category("旧类别", deleted = true)
        val id = entry(amountFen = 1200, categoryId = hidden, note = null)

        val items = repo.search(SearchQuery(text = "旧类别"))
        assertEquals(listOf(id), items.map { it.id })
        assertEquals("旧类别", items.single().categoryName)
    }

    @Test
    fun percentAndUnderscoreAreOrdinaryCharacters() = runBlocking {
        val exact = task(title = "进度 100%")
        task(title = "进度 1000")
        idea("代码 a_b")
        idea("代码 axb")

        assertEquals(listOf(exact), repo.search(SearchQuery(text = "100%")).map { it.id })
        assertEquals(1, repo.search(SearchQuery(text = "a_b")).size)
        assertEquals("代码 a_b", repo.search(SearchQuery(text = "a_b")).single().snippet?.text?.trim())
    }

    @Test
    fun amountFilterComparesAbsoluteValue() = runBlocking {
        val categoryId = category("餐饮")
        val refund = entry(amountFen = 4500, categoryId = categoryId, type = "income", refund = true)
        entry(amountFen = 1000, categoryId = categoryId)

        val items = repo.search(SearchQuery(text = "餐饮", filters = SearchFilters(amount = AmountRange(minFen = 4000))))
        assertEquals(listOf(refund), items.map { it.id })
        assertTrue(items.single().refund)
        assertTrue(items.single().income)
    }

    @Test
    fun timeFilterIgnoresTodosWithoutDueDate() = runBlocking {
        task(title = "有截止", due = LocalDate.parse("2026-12-10").toString())
        val noDue = task(title = "没截止")

        val items = repo.search(SearchQuery(filters = SearchFilters(time = TimeFilter(TimePreset.TODAY))))
        assertTrue(items.none { it.id == noDue })
        assertEquals(1, items.size)
    }

    @Test
    fun queryWithoutKeywordKeepsFiltersOnly() = runBlocking {
        task(title = "今天到期", due = "2026-12-10")
        task(title = "今天完成", due = "2026-12-10", completed = true)

        val items = repo.search(SearchQuery(filters = SearchFilters(time = TimeFilter(TimePreset.TODAY), todoStatus = TodoStatus.OPEN)))
        assertEquals(listOf("今天到期"), items.map { it.title })
    }
}
