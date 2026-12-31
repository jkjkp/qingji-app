package cn.jkp.qingji

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.idea.IdeaInput
import cn.jkp.qingji.data.idea.IdeaRepository
import cn.jkp.qingji.data.idea.addTagToIdeas
import cn.jkp.qingji.data.idea.addTagsToIdeas
import cn.jkp.qingji.data.idea.mergeTag
import cn.jkp.qingji.data.idea.observeTagUsage
import cn.jkp.qingji.data.idea.purgeTag
import cn.jkp.qingji.data.idea.removeTagFromIdeas
import cn.jkp.qingji.data.idea.restoreDeletedTag
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.data.ledger.mergeCategory
import cn.jkp.qingji.data.ledger.observeCategoryUsage
import cn.jkp.qingji.data.ledger.purgeCategory
import cn.jkp.qingji.data.ledger.restoreDeletedCategory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class LabelOpsTest {
    private lateinit var db: QingjiDatabase

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
    }

    @After fun tearDown() = db.close()

    private fun idea(repo: IdeaRepository, tagIds: Set<Long>, text: String, time: Long): Long =
        runBlocking { repo.save(null, IdeaInput(text, time, tagIds, emptyList())) }

    @Test fun mergingTagMovesLinksAndDeduplicates() = runBlocking {
        val repo = IdeaRepository(db)
        val reading = repo.addTag("读书")
        val notes = repo.addTag("笔记")
        val onlyReading = idea(repo, setOf(reading), "只属于读书", 1_000L)
        val onlyNotes = idea(repo, setOf(notes), "只属于笔记", 2_000L)
        val both = idea(repo, setOf(reading, notes), "两边都有", 3_000L)

        repo.mergeTag(reading, notes)

        val tags = repo.observeTags().first()
        assertTrue(tags.first { it.id == reading }.isDeleted)
        assertFalse(tags.first { it.id == notes }.isDeleted)
        listOf(onlyReading, onlyNotes, both).forEach { id ->
            assertEquals(listOf(notes), repo.findWithTags(id)!!.tags.map { it.tagId })
        }
        assertEquals(mapOf(notes to 3), repo.observeTagUsage().first())
    }

    @Test fun deletedTagCanBeRestoredAndPurged() = runBlocking {
        val repo = IdeaRepository(db)
        val id = repo.addTag("读书")
        val ideaId = idea(repo, setOf(id), "带标签的想法", 1_000L)
        repo.deleteTag(id)
        repo.restoreDeletedTag(id)
        assertFalse(repo.observeTags().first().single().isDeleted)

        repo.deleteTag(id)
        repo.purgeTag(id)
        assertTrue(repo.observeTags().first().isEmpty())
        assertTrue(repo.findWithTags(ideaId)!!.tags.isEmpty())
        val again = repo.addTag("读书")
        assertNotEquals(id, again)
    }

    @Test fun readdingSameNameRestoresOldTagAndActiveRestoreIsRejected() = runBlocking {
        val repo = IdeaRepository(db)
        val old = repo.addTag("读书")
        repo.deleteTag(old)
        val again = repo.addTag("读书")
        assertEquals(old, again)
        assertFalse(repo.observeTags().first().single().isDeleted)
        try {
            repo.restoreDeletedTag(old)
            fail("仍在使用的标签不应再次恢复")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("未删除"))
        }
    }

    @Test fun batchAddAndRemoveTagLinks() = runBlocking {
        val repo = IdeaRepository(db)
        val first = repo.addTag("甲")
        val second = repo.addTag("乙")
        val i1 = idea(repo, emptySet(), "第一条", 1_000L)
        val i2 = idea(repo, emptySet(), "第二条", 2_000L)

        repo.addTagsToIdeas(listOf(first, second), listOf(i1, i2))
        repo.addTagToIdeas(first, listOf(i1))
        assertEquals(2, repo.observeTagUsage().first()[first])
        assertEquals(2, repo.observeTagUsage().first()[second])

        repo.removeTagFromIdeas(first, listOf(i1))
        assertEquals(1, repo.observeTagUsage().first()[first])
        assertEquals(setOf(second), repo.findWithTags(i1)!!.tags.map { it.tagId }.toSet())

        repo.deleteTag(second)
        try {
            repo.addTagToIdeas(second, listOf(i1))
            fail("已删除标签不应再关联想法")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("已删除"))
        }
    }

    @Test fun mergingCategoryMovesEntriesAndUsage() = runBlocking {
        val repo = LedgerRepository(db)
        val food = repo.addCategory("餐饮")
        val travel = repo.addCategory("旅行")
        val e1 = repo.save(null, LedgerInput("expense", false, "12.30", travel, "车票", 1_000L, "高铁"))
        val e2 = repo.save(null, LedgerInput("expense", false, "8.00", food, "午饭", 2_000L, ""))

        repo.mergeCategory(travel, food)

        assertTrue(repo.observeCategories().first().first { it.id == travel }.isDeleted)
        val moved = repo.observeEntries(0, Long.MAX_VALUE).first()
        assertEquals(mapOf(e1 to food, e2 to food), moved.associate { it.id to it.categoryId })
        assertEquals(mapOf(food to 2), repo.observeCategoryUsage().first())
        repo.purgeCategory(travel)
        assertNull(repo.observeCategories().first().firstOrNull { it.id == travel })
    }

    @Test fun categoryRestoreAndPurgeGuard() = runBlocking {
        val repo = LedgerRepository(db)
        val food = repo.addCategory("餐饮")
        val travel = repo.addCategory("旅行")
        val entry = repo.save(null, LedgerInput("expense", false, "9.90", travel, "车票", 1_000L, ""))
        repo.deleteCategory(travel)
        try {
            repo.purgeCategory(travel)
            fail("仍有账目使用的类别不应被彻底清除")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("合并"))
        }
        repo.restoreDeletedCategory(travel)
        assertFalse(repo.observeCategories().first().first { it.id == travel }.isDeleted)
        repo.mergeCategory(travel, food)
        assertEquals(food, repo.observeEntries(0, Long.MAX_VALUE).first().single { it.id == entry }.categoryId)
        repo.purgeCategory(travel)
        assertNull(repo.observeCategories().first().firstOrNull { it.id == travel })
    }
}
