package cn.jkp.qingji.data.conversation.session

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import cn.jkp.qingji.agent.interaction.InteractionCoordinator
import cn.jkp.qingji.agent.loop.input
import cn.jkp.qingji.agent.loop.message
import cn.jkp.qingji.agent.structured.StructuredSnapshots
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.InteractionRepository
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.conversation.presentQuestion
import cn.jkp.qingji.data.conversation.resolveQuestion
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.database.SessionBackup
import cn.jkp.qingji.domain.time.TimeProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** 每次重开磁盘 Room 和会话目录，不复用热点缓存。所有故障注入仅限当前测试私有的合成文件。 */
class V3QuestionRestartTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val name = "question-" + UUID.randomUUID()
    private val dir = File(ctx.cacheDir, name).also { check(it.mkdir()) }
    private val clock = TimeProvider { 1798338000000L }
    private fun open() = Room.databaseBuilder(ctx, QingjiDatabase::class.java, "$name.db").build()
        .also { it.sessionDirectory = dir }
    private var db = open()
    private val turns get() = TurnRepository(db, clock)
    private val cards get() = InteractionRepository(db, clock)
    private val coordinator get() = InteractionCoordinator(db, clock)

    @After fun cleanup() {
        db.close()
        ctx.deleteDatabase("$name.db")
        check(dir.deleteRecursively())
    }

    private suspend fun reopen(dropLastCommit: String? = null) {
        db.close()
        if (dropLastCommit != null) {
            val file = SessionFileStore(File(dir, "sessions")).file(dropLastCommit)
            check(file.isFile && file.length() > 1)
            RandomAccessFile(file, "rw").use { it.setLength(it.length() - 1) }
        }
        db = open()
        coordinator.recover()
    }

    private fun config() = JSONObject().put("draftProtocol", 3).put("clientMessageId", UUID.randomUUID().toString())
        .put("zone", "Asia/Shanghai").toString()

    private suspend fun input(text: String, cid: String? = null) = turns.start(text, "m", "e", config(), cid)

    private suspend fun ask(turn: SessionTurn): SessionInteraction {
        val wire = """{"version":1,"blocks":[{"type":"heading","level":1,"title":"提醒"}]}"""
        val args = """{"question":"具体几点提醒？","options":["晚六点","晚七点"]}"""
        val call = ToolCall("ask-" + turn.id, "ask_user", args)
        val owner = Completion.Success("", listOf(call), "tool_calls").message()
            .put("questionDisplay", JSONObject(StructuredSnapshots.encode(wire, null)))
        turns.presentQuestion(turn, call.input(), owner)
        return cards.byTurn(turn.conversationId, turn.id).single()
    }

    private suspend fun select(row: SessionInteraction) = coordinator.answerQuestion(row, "option_2", "m", "e", config())
    private suspend fun row(card: SessionInteraction) = requireNotNull(cards.find(card.conversationId, card.id))
    private suspend fun messages(cid: String) = turns.messages(cid).first()

    @Test fun restartBeforeAndAfterClickLeavesOneReceiptAndOnlyTheNewTurnRunnable() = runBlocking {
        val card = ask(input("去取球拍"))
        val cid = card.conversationId
        reopen()
        assertEquals(card, row(card))
        assertTrue(turns.pending().isEmpty())
        val started = select(card)
        reopen()
        assertEquals(listOf(started), turns.pending())
        val rows = messages(cid)
        assertEquals(listOf("user","assistant","tool","user"), rows.map { it.role })
        assertEquals("晚七点", rows.last().content)
        val display = JSONObject(rows[1].payload!!).getJSONObject("questionDisplay")
        assertEquals("提醒", StructuredSnapshots.plainText(display.toString()))
        assertEquals(rows.last().id, row(card).responseMessageId)
        assertEquals(rows.last().actionKey, row(card).responseKey)
        turns.checkpoint(started, "terminal")
        reopen()
        assertTrue(runCatching { select(card) }.exceptionOrNull() is IllegalArgumentException)
        assertEquals(rows, messages(cid))
        assertTrue(turns.pending().isEmpty())
    }

    @Test fun uncommittedPresentationOrAnswerCannotLeaveAnOrphanOrDuplicate() = runBlocking {
        val input = input("提醒我")
        val cid = input.conversationId
        ask(input)
        reopen(dropLastCommit = cid)
        assertTrue(cards.byTurn(cid, input.id).isEmpty())
        assertEquals(listOf(input), turns.pending())
        assertEquals(listOf("user"), messages(cid).map { it.role })
        val card = ask(input)
        select(card)
        reopen(dropLastCommit = cid)
        assertEquals(card, row(card))
        assertTrue(turns.pending().isEmpty())
        assertEquals(listOf("user","assistant","tool"), messages(cid).map { it.role })
        val next = select(card)
        reopen()
        assertEquals(listOf(next), turns.pending())
        assertEquals(listOf("user","assistant","tool","user"), messages(cid).map { it.role })
    }

    @Test fun exportRestoreKeepsIndependentOlderAndNewerQuestionsAndTheActualFreeReply() = runBlocking {
        val older = ask(input("旧事项"))
        val cid = older.conversationId
        val newer = ask(input("新事项", cid))
        val free = input("旧的那条定在 18:10", cid)
        turns.resolveQuestion(free, older.id, older.revision, "answered")
        turns.checkpoint(free, "terminal")
        val answered = row(older)
        val original = messages(cid)
        val backup = SessionBackup(db, { JSONObject() }, {})
        val bytes = ByteArrayOutputStream()
        backup.export(bytes)
        turns.clear()
        backup.restore(bytes.toByteArray().inputStream())
        reopen()
        assertEquals(original, messages(cid))
        assertEquals(answered, row(older))
        assertEquals(original.last().id, answered.responseMessageId)
        assertEquals("旧的那条定在 18:10", JSONObject(answered.response!!).getString("text"))
        assertEquals(newer, row(newer))
        coordinator.skipQuestion(newer)
        reopen()
        assertEquals("skipped", row(newer).decisionStatus)
        assertEquals(answered, row(older))
        assertEquals(2, messages(cid).count { it.role == "tool" })
        assertTrue(turns.pending().isEmpty())
    }
}
