package cn.jkp.qingji.data.conversation.session

import cn.jkp.qingji.data.database.SessionBackup
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 同一个消息编解码器兼容旧的等待回填和新的即时闭合两种会话。 */
class DraftCompatibilityTest : DraftFixture() {
    private val backup = SessionBackup(db, { JSONObject() }, { })
    private suspend fun replaceFromBackup() {
        val buffer = ByteArrayOutputStream()
        backup.export(buffer)
        turns.clear()
        backup.restore(buffer.toByteArray().inputStream())
        db.sessions.store.trimCache()
    }

    @Test fun oldPendingBackupCompletesOriginalToolOnce() = scenario {
        val card = cards.pending(load("untagged")).single()
        val cid = card.conversationId
        val toolCall = JSONObject(events(card).last().payload!!).getJSONArray("tool_calls").getJSONObject(0)
        assertFalse(events(card).any { it.role == "tool" })
        replaceFromBackup()
        assertEquals(card, current(card))
        val args = rows(card).map { it.id }.toSet()
        repeat(2) { proposals.resolve(cid,card.batchId!!,args) }
        val result = events(card).single { it.role == "tool" }
        assertEquals(toolCall.getString("id"),result.toolCallId)
        val payload = JSONObject(JSONObject(result.payload!!).getString("content"))
        assertEquals("done",payload.getString("status"))
        assertEquals("取图书",payload.getJSONObject("saved_task").getString("title"))
        assertEquals(listOf("取图书"),saved())
    }

    @Test fun newProposalClosesToolsOnCreationNotAtConfirmation() = scenario {
        val turn = start("寄件和购物")
        val calls = listOf(call("寄件"),call("购物"))
        val card = place(turn,*calls.toTypedArray())
        val before = events(card).filter { it.role == "tool" }
        assertEquals(calls.map { it.id },before.map { it.toolCallId })
        before.forEach {
            val payload = JSONObject(JSONObject(it.payload!!).getString("content"))
            assertEquals("pending",payload.getString("status"))
            assertFalse(payload.has("saved_task"))
        }
        assertTrue(saved().isEmpty())
        val chosen = rows(card).first()
        repeat(2) { proposals.resolve(turn.conversationId,card.batchId!!,setOf(chosen.id)) }
        val after = events(card)
        assertEquals(before,after.filter { it.role=="tool" })
        val fact = after.single { it.kind=="draft_receipt" }
        assertNull(fact.toolCallId)
        assertTrue(JSONObject(fact.payload!!).getString("content").contains("saved_task"))
        assertEquals(listOf("寄件"),saved())
        assertEquals(listOf("done","cancelled"),rows(card).map { it.status })
    }

    @Test fun pendingDraftCoexistsWithRunningTurnAcrossBackupAndReplay() = scenario {
        val a = newDraft("新草稿")
        val cid = a.conversationId
        val b = start("再问个问题", cid)
        turns.checkpoint(b, "terminal")
        val before = events(a)
        replaceFromBackup()
        repeat(2) {
            val state = db.sessions.files.read(cid)
            assertNull(state.activeTurn)
            assertNull(state.pending)
            assertEquals(before,turns.messages(cid).first())
            assertEquals(a.messageId,current(a).messageId)
            assertEquals("新草稿",fields(a).getString("title"))
        }
    }

    @Test fun codecRoundTripIndexRebuildAndUnfinishedTail() = scenario {
        val card = newDraft("取件")
        val cid = card.conversationId
        val files = db.sessions.files
        val state = files.read(cid)
        assertNull(state.activeTurn)
        assertNull(state.pendingTurn)
        assertEquals(card,state.interactions[card.id])
        val dao = db.sessionIndex()
        dao.clear()
        files.file(cid).appendText("{")
        SessionIndexReconciler(files, dao) { fail(it) }.reconcile()
        val index = dao.all().single()
        assertEquals("ok",index.status)
        assertNull(index.pendingTurn)
        assertEquals(index.fileSize-1,index.committedOffset)
        assertEquals(state.proposals,files.read(cid).proposals)
        assertEquals(state.messages,files.read(cid).messages)
    }
}
