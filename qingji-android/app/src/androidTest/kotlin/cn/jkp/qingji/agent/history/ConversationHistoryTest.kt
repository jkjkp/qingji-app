package cn.jkp.qingji.agent.history

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.data.ledger.LedgerRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

/** 会话历史的数据层：摘要、重命名不改排序、删除只清对话且不阻断运行中的回合。 */
@RunWith(AndroidJUnit4::class)
class ConversationHistoryTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(ctx, QingjiDatabase::class.java).build()
    private val repo = TurnRepository(db)
    private val ledger = LedgerRepository(db)
    private val params = """{"provider":"test","support":"full"}"""

    @Before fun seed() {
        runBlocking {
            val food = ledger.addCategory("餐饮")
            val at = LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            ledger.save(null, LedgerInput("expense", false, "35", food, "午饭", at))
        }
    }

    @After fun close() = db.close()

    private suspend fun conversation(text: String): String {
        val turn = repo.start(text, "test", "https://example.invalid", params)
        repo.checkpoint(turn, "terminal")
        return turn.conversationId
    }

    @Test fun rowsCarryLastUserTextAndNewestFirst() = runBlocking {
        val first = conversation("本月支出多少")
        val second = conversation("写一个快速排序")
        val rows = repo.sessionRows().first()
        assertEquals(listOf(second, first), rows.map { it.conversation.id })
        assertEquals("写一个快速排序", rows.first().preview)
        assertEquals("本月支出多少", rows.first { it.conversation.id == first }.preview)
    }

    @Test fun renameKeepsOrderAndRejectsBlank() = runBlocking {
        val first = conversation("第一条")
        val second = conversation("第二条")
        repo.renameSession(first, "  改过的名字  ")
        val rows = repo.sessionRows().first()
        assertEquals(listOf(second, first), rows.map { it.conversation.id })
        assertEquals("改过的名字", rows.first { it.conversation.id == first }.conversation.title)
        assertTrue(runCatching { repo.renameSession(first, "   ") }.isFailure)
        assertTrue(runCatching { repo.renameSession(first, "长".repeat(37)) }.isFailure)
    }

    @Test fun deleteRemovesConversationOnly() = runBlocking {
        val target = conversation("记一笔午饭")
        val kept = conversation("写一个快速排序")
        repo.deleteSession(target)
        assertEquals(listOf(kept), repo.sessionRows().first().map { it.conversation.id })
        assertTrue(repo.messages(target).first().isEmpty())
        assertTrue(!db.sessions.files.file(target).exists())
        assertTrue(repo.messages(kept).first().isNotEmpty())
        assertEquals(1, ledger.observeEntries(0, Long.MAX_VALUE).first().size)
    }

    @Test fun deleteIsBlockedWhileTurnIsRunning() = runBlocking {
        val running = repo.start("正在处理的一条", "test", "https://example.invalid", params)
        assertTrue(runCatching { repo.deleteSession(running.conversationId) }.isFailure)
        assertEquals(1, repo.sessionRows().first().size)
    }
}
