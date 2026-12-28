package cn.jkp.qingji.ui.chat

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.conversation.session.CHAT_WINDOW
import cn.jkp.qingji.data.conversation.session.ChatSlice
import cn.jkp.qingji.data.conversation.session.ChatWindow
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.database.QingjiDatabase
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** G011–020 使用真实会话文件读取绝对游标，卡片绑定到指定的合成助手行。 */
class V2CardPagingTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(ctx.cacheDir, UUID.randomUUID().toString())
    private val db = Room.inMemoryDatabaseBuilder(ctx, QingjiDatabase::class.java).build()
        .also { it.sessionDirectory = dir }
    private val repo = TurnRepository(db)
    private val reader = ChatWindow()
    private lateinit var cid: String
    private lateinit var pinned: SessionInteraction
    private lateinit var pager: HistoryPager
    private var savedId: Long? = null
    private var reads = 0
    private var intercept: suspend (Long?) -> Unit = {}
    private val current get() = requireNotNull(pager.window)
    private val order get() = current.chat.entries.map { it.id }
    private val target get() = pinned.messageId

    @After fun cleanup() {
        db.close()
        if (dir.exists()) check(dir.deleteRecursively())
    }

    private fun row(text: String) = JSONObject().put("role", "assistant").put("content", text)
    private suspend fun page(end: Int?, size: Int, anchor: Long?): ChatSlice {
        intercept(anchor)
        reads++
        return repo.historyPage(cid, end, size, anchor, reader).copy(interactions = listOf(pinned))
    }
    private fun scenario(block: suspend () -> Unit) = runBlocking {
        val turn = repo.start("会话原文", "test", "https://example.invalid", "{}")
        cid = turn.conversationId
        repo.checkpoint(turn, "terminal", List(860) {
            if (it in 90..175) JSONObject().put("role", "tool").put("content", "{}")
            else row("消息$it")
        })
        pinned = SessionInteraction(id = 3, conversationId = cid, turnId = turn.id, messageId = 70,
            blockId = "p0", type = "proposal", blocking = true, decisionStatus = "pending", executionStatus = "none",
            definition = """{"items":[{"proposalId":2,"tool":"propose_idea","summary":"打球"}]}""",
            createdTime = 1, updatedTime = 1)
        pager = HistoryPager(cid, this, 40, { savedId }, read = ::page)
        pager.updated()
        awaitLoad()
        assertTrue(current.earlier && !current.later)
        assertFalse(target in order)
        block()
        pager.cancel()
    }

    private suspend fun awaitLoad() {
        withTimeout(6000) { while (pager.loading) delay(1) }
        assertTrue(order.size <= CHAT_WINDOW)
        assertEquals(order.distinct().sorted(), order)
        val cards = current.chat.entries.filter { entry -> entry.blocks.any { it is ChatBlock.Proposal } }
        assertEquals(if (target in order) listOf(target) else emptyList<Long>(), cards.map { it.id })
    }

    // 模拟重进会话时以先前阅读的消息为首屏锚点。界面没有独立定位按钮。
    private suspend fun reopen(id: Long = target) {
        savedId = id
        assertTrue(pager.load(Direction.Initial))
        awaitLoad()
        assertTrue(id in order)
    }

    @Test fun g011DistantCardUsesSingleBoundedRead() = scenario {
        val before = reads
        reopen()
        assertEquals(before + 1, reads)
        assertTrue(current.data.size <= 40)
        assertTrue(current.earlier && current.later)
    }

    @Test fun g012ReadingAcrossHiddenToolsKeepsCardAndCursor() = scenario {
        reopen()
        val before = reads
        assertTrue(pager.load(Direction.Later))
        awaitLoad()
        assertTrue(reads >= before + 2)
        assertTrue(target in order)
        assertTrue(order.last() > 177)
        assertTrue(order.none { it in 92L..177L })
    }

    @Test fun g013ReadingAnchorSurvivesAppendThenReopen() = scenario {
        val previous = order[6]
        reopen()
        val append = repo.start("插入新请求", "test", "https://example.invalid", "{}", cid)
        repo.checkpoint(append, "terminal", listOf(row("插入新回复")))
        pager.updated()
        awaitLoad()
        assertTrue(target in order)
        assertFalse(order.contains(863L))
        reopen(previous)
        assertFalse(target in order)
    }

    @Test fun g014HiddenToolsCannotMoveTheCardIntoAnEmptyPage() = scenario {
        savedId = 128
        assertTrue(pager.load(Direction.Initial))
        awaitLoad()
        assertTrue(order.isEmpty())
        assertTrue(pager.load(Direction.Earlier))
        awaitLoad()
        assertTrue(order.isNotEmpty())
        assertTrue(order.none { it in 92L..177L })
        assertTrue(pager.load(Direction.Earlier))
        awaitLoad()
        assertTrue(target in order)
    }

    @Test fun g015RetryFailedReopenKeepsTheOriginalWindowUntilSuccess() = scenario {
        val prior = current
        intercept = { if (it == target) throw IOException("test") }
        savedId = target
        assertTrue(pager.load(Direction.Initial))
        awaitLoad()
        assertTrue(pager.failed)
        assertSame(prior, current)
        intercept = {}
        assertTrue(pager.retry())
        awaitLoad()
        assertTrue(target in order)
    }

    @Test fun g016CancelledReopenCannotOverwriteAnotherPosition() = scenario {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        intercept = { id ->
            if (id == target) withContext(NonCancellable) {
                entered.complete(Unit)
                withTimeout(5000) { release.await() }
            }
        }
        savedId = target
        assertTrue(pager.load(Direction.Initial))
        withTimeout(3000) { entered.await() }
        try {
            pager.cancel()
            reopen(310)
        } finally { release.complete(Unit) }
        yield()
        assertTrue(310L in order && target !in order)
    }

    @Test fun g017BackToLatestLeavesTheCardOnlyInItsOwnPage() = scenario {
        val latest = order.last()
        reopen()
        assertTrue(pager.load(Direction.Latest))
        awaitLoad()
        assertEquals(latest, order.last())
        assertFalse(target in order)
        assertFalse(current.later)
    }

    @Test fun g018CardExactlyAtEndOfPageDoesNotDuplicateOnNextRead() = scenario {
        reopen(41)
        assertEquals(target, order.last())
        assertTrue(pager.load(Direction.Later))
        awaitLoad()
        val item = current.chat.entries.single { it.id == target }
        assertEquals("打球", (item.blocks.last() as ChatBlock.Proposal).items.single().summary)
    }

    @Test fun g019CrossWindowRevisionVisibleAfterEviction() = scenario {
        reopen()
        assertTrue(pager.load(Direction.Latest))
        awaitLoad()
        assertFalse(target in order)
        pinned = pinned.copy(revision = 2, definition = pinned.definition.replace("打球", "跑步"))
        reopen()
        val card = current.chat.entries.flatMap { it.blocks }.filterIsInstance<ChatBlock.Proposal>().single()
        assertEquals(2, card.interaction.revision)
        assertEquals("跑步", card.items.single().summary)
    }

    @Test fun g020FullRoundTripEvictsAndRecoversTheSameCard() = scenario {
        val expected = (1L..861L).filterNot { it in 92L..177L }
        val backwards = order.toMutableSet()
        while (current.earlier) {
            val cursor = current.slice.start
            assertTrue(pager.load(Direction.Earlier))
            awaitLoad()
            assertTrue(current.slice.start < cursor)
            backwards += order
        }
        assertTrue(target in order)
        assertEquals(expected, backwards.sorted())
        val forwards = order.toMutableSet()
        while (current.later) {
            val cursor = current.slice.end
            assertTrue(pager.load(Direction.Later))
            awaitLoad()
            assertTrue(current.slice.end > cursor)
            forwards += order
        }
        assertFalse(target in order)
        assertEquals(expected, forwards.sorted())
        reopen()
    }
}
