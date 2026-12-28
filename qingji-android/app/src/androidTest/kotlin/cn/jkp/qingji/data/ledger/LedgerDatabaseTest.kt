package cn.jkp.qingji.data.ledger

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.jkp.qingji.data.database.*
import cn.jkp.qingji.domain.time.TimeProvider
import cn.jkp.qingji.data.search.SearchRepository
import cn.jkp.qingji.domain.search.SearchQuery
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LedgerDatabaseTest {
    @Test fun searchMatchesTitleNoteAndCategoryWithoutDoubleCounting() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(ctx, QingjiDatabase::class.java).build()
        try {
            val ledger = LedgerRepository(db)
            val category = ledger.addCategory("餐饮")
            val input = LedgerInput("expense", false, "128", category, "海底捞，和朋友一起", 1, "晚饭")
            val dinner = ledger.save(null, input)
            val other = ledger.save(null, input.copy(title = "", note = "晚饭"))
            val search = SearchRepository(db)
            val rows = search.search(SearchQuery(text = "晚饭"))
            assertEquals(listOf(dinner, other), rows.map { it.id })
            assertEquals(listOf(0, 1), rows.map { it.tier })
            assertEquals("晚饭", rows.first().title)
            assertTrue(rows.first().titleHighlights.isNotEmpty())
            val query = SearchQuery(text = "晚饭 海底捞 餐饮")
            val hit = search.search(query).single()
            assertEquals(dinner, hit.id)
            assertTrue(hit.categoryHighlights.isNotEmpty())
            assertTrue(requireNotNull(hit.snippet).highlights.isNotEmpty())
            assertEquals(1, search.counts(query).values.sum())
            ledger.save(dinner, input.copy(title = "  "))
            assertNull(ledger.findEntry(dinner)?.title)
            assertEquals(input.note, ledger.findEntry(dinner)?.note)
            assertTrue(search.search(query).isEmpty())
        } finally { db.close() }
    }

    @Test fun refundCategoriesDeleteTokensAndPersistence() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "test-ledger-${UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder(context, QingjiDatabase::class.java, name)
            .addCallback(LEDGER_CREATE_CALLBACK).addMigrations(MIGRATION_1_2).build()
        var db = open()
        try {
            var repo = LedgerRepository(db, TimeProvider { 1000 })
            val categories = repo.observeCategories().first()
            assertEquals(7, categories.size)
            val category = categories.first().id
            fun input(amount: String, type: String = "expense", refund: Boolean = false, at: Long = 100) =
                LedgerInput(type, refund, amount, category, "note", at)
            val expense = repo.save(null, input("100"))
            repo.save(null, input("20", "income", true))
            repo.save(null, input("300", "income"))
            repo.save(null, input("10", "income", true, 200)) // next range excludes prior month
            // 结余 = 收入 − 支出: 320.00 in, 100.00 out.
            assertEquals(LedgerTotals(10000, 32000, 22000, 3), repo.observeTotals(100, 200).first())
            assertEquals(8000, repo.observeCategoryAmounts(100, 200).first().single().amount)
            assertEquals(-1000, repo.observeCategoryAmounts(200, 300).first().single().amount)
            assertEquals(LedgerTotals(), repo.observeTotals(300, 400).first())
            repo.save(expense, input("101"))
            val deleted = repo.delete(expense)
            assertEquals(2, repo.observeEntries(100, 200).first().size)
            assertEquals(-2000, repo.observeCategoryAmounts(100, 200).first().single().amount)
            repo.deleteCategory(category)
            repo.restore(deleted)
            assertEquals("餐饮", repo.observeCategoryAmounts(100, 200).first().single().name)
            repo.save(expense, input("102")) // retained hidden category is allowed
            try { repo.save(null, input("1")); fail("deleted category accepted") } catch (_: IllegalArgumentException) { }
            assertEquals(category, repo.addCategory(" 餐饮 "))
            try { repo.addCategory("餐饮"); fail("duplicate accepted") } catch (_: IllegalArgumentException) { }
            val secondDelete = repo.delete(expense)
            try { repo.restore(deleted); fail("stale receipt accepted") } catch (_: IllegalArgumentException) { }
            db.close()
            db = open()
            repo = LedgerRepository(db)
            assertEquals(7, repo.observeCategories().first().size)
            assertTrue(db.ledger().find(expense)!!.isDeleted)
            repo.restore(secondDelete)
            assertEquals(10200, db.ledger().find(expense)!!.amountFen)
            assertEquals(4, repo.observeEntries(0, 300).first().size)
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun invalidInputsAndAggregateOverflowLeaveNoPartialWrites() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).addCallback(LEDGER_CREATE_CALLBACK).build()
        try {
            val repo = LedgerRepository(db)
            val category = repo.observeCategories().first().first().id
            val input = LedgerInput("expense", false, "1", category, "", 100)
            for (invalid in listOf(input.copy(refund = true), input.copy(categoryId = -1), input.copy(amount = "0"), input.copy(type = "x"))) {
                try { repo.save(null, invalid); fail("invalid input accepted") } catch (_: IllegalArgumentException) { }
            }
            val id = repo.save(null, input.copy(amount = "92233720368547758.07"))
            try { repo.save(null, input); fail("aggregate overflow accepted") } catch (_: IllegalArgumentException) { }
            assertEquals(1, repo.observeTotals(0, 200).first().count)
            repo.save(id, input)
            assertEquals(100, repo.observeTotals(0, 200).first().expense)
        } finally { db.close() }
    }
}
