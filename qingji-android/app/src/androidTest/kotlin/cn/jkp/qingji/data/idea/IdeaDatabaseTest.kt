package cn.jkp.qingji.data.idea

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.domain.time.TimeProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class IdeaDatabaseTest {
    @Test fun createEditSearchTagsAndUndo() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        var now = 1000L
        val repo = IdeaRepository(db, TimeProvider { now })
        try {
            val first = repo.save(null, IdeaInput("今天很累", 100, emptySet(), listOf("生活", " 生活 ")))
            val second = repo.save(null, IdeaInput("午饭不错", 200, emptySet(), emptyList()))
            assertEquals(listOf(second, first), repo.observeIdeas().first().map { it.idea.id })
            assertEquals(listOf(first), repo.observeIdeas(" 累 ").first().map { it.idea.id })
            assertEquals(listOf("生活"), repo.observeTags().first().map { it.name })
            assertEquals(2, repo.observeCount().first())

            now = 1100
            repo.save(first, IdeaInput("今天还行", 150, emptySet(), emptyList()))
            val edited = repo.observeIdeas().first().first { it.idea.id == first }
            assertEquals("今天还行", edited.idea.content)
            assertTrue(edited.tags.isEmpty())

            val tagId = repo.observeTags().first().single().id
            val tagged = repo.save(null, IdeaInput("带标签", 300, setOf(tagId), emptyList()))
            now = 1200
            repo.deleteTag(tagId)
            val history = repo.observeIdeas().first().first { it.idea.id == tagged }
            assertTrue(history.tags.single().tagDeleted)
            // A deleted tag stays on history ideas but cannot be newly selected.
            try {
                repo.save(null, IdeaInput("新想法", 400, setOf(tagId), emptyList()))
                fail("deleted tag accepted")
            } catch (_: IllegalArgumentException) { }
            assertEquals(tagId, repo.addTag(" 生活 "))
            try { repo.addTag("生活"); fail("duplicate tag accepted") } catch (_: IllegalArgumentException) { }

            now = 1300
            val receipt = repo.delete(second)
            try { repo.restore(DeletedIdea(receipt.id, receipt.token + 1)); fail("stale receipt accepted") } catch (_: IllegalArgumentException) { }
            assertEquals(0, repo.observeIdeas().first().count { it.idea.id == second })
            repo.restore(receipt)
            assertEquals(3, repo.observeIdeas().first().size)
            val secondDelete = repo.delete(second)
            try { repo.restore(receipt); fail("stale receipt accepted") } catch (_: IllegalArgumentException) { }
            repo.restore(secondDelete)
            assertEquals(3, repo.observeCount().first())
        } finally { db.close() }
    }

    @Test fun titleIsOptionalSearchableAndSummarized() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        var now = 1000L
        val repo = IdeaRepository(db, TimeProvider { now })
        try {
            val titled = repo.save(null, IdeaInput("正文内容", 100, emptySet(), emptyList(), "  年度书单  "))
            val plain = repo.save(null, IdeaInput("只有正文的想法", 200, emptySet(), emptyList(), "   "))
            assertEquals("年度书单", repo.observeIdeas().first().first { it.idea.id == titled }.idea.title)
            assertEquals(null, repo.observeIdeas().first().first { it.idea.id == plain }.idea.title)
            // 列表内搜索同时命中标题和正文。
            assertEquals(listOf(titled), repo.observeIdeas("书单").first().map { it.idea.id })
            assertEquals(listOf(plain), repo.observeIdeas("只有正文").first().map { it.idea.id })
            // 删除摘要优先使用标题，无标题退回正文。
            val titledPlan = repo.deletions.prepare(linkedSetOf(titled))
            assertEquals(listOf("年度书单"), titledPlan.samples)
            assertEquals(listOf("只有正文的想法"), repo.deletions.prepare(linkedSetOf(plain)).samples)

            now = 1100
            repo.save(titled, IdeaInput("正文内容", 100, emptySet(), emptyList(), "新的标题"))
            assertEquals("新的标题", repo.observeIdeas().first().first { it.idea.id == titled }.idea.title)
            repo.save(titled, IdeaInput("正文内容", 100, emptySet(), emptyList(), ""))
            assertEquals(null, repo.observeIdeas().first().first { it.idea.id == titled }.idea.title)
        } finally { db.close() }
    }

    @Test fun invalidInputsLeaveNoPartialWrites() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        val repo = IdeaRepository(db)
        try {
            for (invalid in listOf(
                IdeaInput("  ", 100, emptySet(), emptyList()),
                IdeaInput("内容", 100, emptySet(), listOf("  ")),
            )) {
                try { repo.save(null, invalid); fail("invalid idea accepted") } catch (_: IllegalArgumentException) { }
            }
            assertEquals(0, repo.observeCount().first())
        } finally { db.close() }
    }
}
