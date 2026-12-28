package cn.jkp.qingji.data.conversation.session

import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.ledger.LedgerRepository
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

abstract class V2FieldFixture : V2DraftFixture() {
    protected val ledger = LedgerRepository(db,clock)
    protected val day = "2026-12-27"
    protected val daily = "DAILY|2026-12-27||08:00,20:00||"

    protected suspend fun range() = place(start("去取拍子"),ToolCall("run","propose_task",
        """{"title":"去取拍子","note":"三点穿好","startDate":"$day","startTime":"15:00","dueDate":"$day","dueTime":"19:00"}"""))

    protected suspend fun repeating() = place(start("吃药"),ToolCall("repeat","propose_task",
        """{"title":"吃药","repeatRule":"$daily"}"""))

    protected suspend fun entry(): SessionInteraction {
        ledger.addCategory("通勤")
        return place(start("离家打车"),ToolCall("ride","propose_entry",
            """{"amount":"18.00","type":"expense","category":"通勤","title":"打车","note":"出门"}"""))
    }

    protected suspend fun idea() = place(start("书单"),ToolCall("books","propose_idea",
        """{"content":"整理书单","tags":"阅读,工作"}"""))

    protected suspend fun edit(card: SessionInteraction, vararg changes: Pair<String,String>): SessionInteraction {
        val before = events(card)
        proposals.revise(card,rows(card).single(),changes.toMap())
        val updated = current(card)
        val after = events(card)
        assertEquals(card.revision + 1,updated.revision)
        assertEquals(card.messageId,updated.messageId)
        assertEquals(before.size + 1,after.size)
        assertEquals(card.messageId,after.last().replyToMessageId)
        return updated
    }

    protected suspend fun voice(card: SessionInteraction, key: String, value: String): SessionInteraction {
        val row = rows(card).single()
        proposals.respondToDraft(card,value,"edit",value,key,row.id)
        val updated = current(card)
        assertEquals(card.revision + 1,updated.revision)
        val after = events(card)
        assertEquals(value,after[after.lastIndex-1].content)
        assertEquals(card.messageId,after.last().replyToMessageId)
        return updated
    }

    protected suspend fun fact(card: SessionInteraction, key: String) =
        JSONObject(rows(card).single().payload).getJSONObject("fieldOrigins").getJSONObject(key)

    protected suspend fun model(card: SessionInteraction, text: String, changes: Map<String,String>,
        origins: Map<String,String> = emptyMap()): SessionInteraction {
        val target = JSONObject().put("id",card.id).put("revision",card.revision)
            .put("batch",card.batchId).put("messageId",card.messageId)
        val owner = start(text,card.conversationId,JSONObject(params).put("draftTarget",target).toString())
        val event = events(card).last { it.turnId == owner.id && it.role == "user" }
        try {
            return proposals.patchDraft(card,changes,event.id,owner,origins)
        } finally {
            turns.checkpoint(owner,"terminal")
        }
    }

    protected suspend fun rejectAll(card: SessionInteraction, vararg changes: Pair<String,String>) {
        val before = rows(card)
        val eventsBefore = events(card)
        rejected { proposals.revise(card,before.single(),changes.toMap()) }
        assertEquals(card,current(card))
        assertEquals(before,rows(card))
        assertEquals(eventsBefore,events(card))
        assertTrue(saved().isEmpty())
    }

    protected suspend fun confirm(card: SessionInteraction) {
        coordinator.confirm(card,setOf(rows(card).single().id))
        assertEquals("done",rows(card).single().status)
    }
}
