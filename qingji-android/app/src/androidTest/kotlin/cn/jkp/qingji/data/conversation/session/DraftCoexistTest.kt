package cn.jkp.qingji.data.conversation.session

import cn.jkp.qingji.data.conversation.summarize
import cn.jkp.qingji.agent.interaction.InteractionOutcome
import cn.jkp.qingji.agent.loop.message
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.ToolCallInput
import cn.jkp.qingji.data.conversation.presentQuestion
import cn.jkp.qingji.domain.interaction.DecisionStatus
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DraftCoexistTest : DraftFixture() {
    @Test fun E001_twoIndependentTasks() = scenario {
        val a = newDraft("去取拍子")
        val b = newDraft("带杯子", a.conversationId)
        val both = proposals.pendingDrafts(a.conversationId)
        assertEquals(listOf(a.id,b.id),both.map { it.card.id })
        assertEquals(listOf(false,false),both.map { it.suspended })
        assertTrue(both.all { !it.card.blocking && !it.turn.active && it.turn.detachedDraft })
        val state = db.sessions.files.read(a.conversationId)
        assertEquals(2,ChatWindow().read(state,1).cards.size)
        assertNull(state.pendingTurn)
        assertTrue(saved().isEmpty())
    }

    @Test fun E002_readWhileWaiting() = scenario {
        val a = newDraft("带雨伞")
        val check = start("有什么待办？",a.conversationId)
        val state = db.sessions.files.read(a.conversationId)
        assertEquals(check,state.activeTurn)
        turns.checkpoint(check,"terminal",listOf(JSONObject().put("role","assistant").put("content","没有已保存的待办。")))
        assertEquals(a,current(a))
        assertEquals("带雨伞",fields(a).getString("title"))
    }

    @Test fun E003_editActiveWithoutMovingEitherAnchor() = scenario {
        val a = newDraft("取拍子")
        val b = newDraft("取快递",a.conversationId)
        val anchors = events(a).map { it.id }
        proposals.revise(b,rows(b).single(),mapOf("note" to "丰巢"))
        assertEquals(anchors,events(a).take(anchors.size).map { it.id })
        assertEquals(b.messageId,events(b).last().replyToMessageId)
        assertTrue(events(b).last().content!!.contains("丰巢"))
        assertFalse(fields(a).has("note"))
        assertEquals("丰巢",fields(b).getString("note"))
    }

    @Test fun E004_questionDoesNotSupersedeDetachedCard() = scenario {
        val a = newDraft("出门")
        val turn = start("充电",a.conversationId)
        val ask = ToolCall("ask1","ask_user","""{"question":"哪一种？","options":[{"id":"idea","label":"想法","value":"想法"},{"id":"task","label":"待办","value":"待办"}]}""")
        val header = Completion.Success("",listOf(ask),"tool_calls").message()
        turns.presentQuestion(turn,ToolCallInput(ask.id,ask.name,ask.arguments),header)
        val question = cards.byTurn(a.conversationId,turn.id).single()
        coordinator.skipQuestion(question)
        assertEquals(DecisionStatus.Skipped,current(question).decisionStatus)
        assertEquals(DecisionStatus.Pending,current(a).decisionStatus)
        assertTrue(saved().isEmpty())
    }

    @Test fun E005_switchBackToFirstDraft() = scenario {
        val a = newDraft("先去超市")
        val b = newDraft("再去花店",a.conversationId)
        val original = proposals.restoreDraft(proposals.suspendDraft(current(a)))
        assertFalse(original.draftSuspended)
        assertFalse(current(b).draftSuspended)
        proposals.revise(original,rows(original).single(),mapOf("title" to "买菜"))
        assertEquals("买菜",fields(a).getString("title"))
        assertEquals("再去花店",fields(b).getString("title"))
    }

    @Test fun E006_differentDomainsKeepIndependentValues() = scenario {
        val a = newDraft("学习 Kotlin")
        val idea = ToolCall("idea","propose_idea","""{"content":"读书笔记"}""")
        val b = place(start("记个想法",a.conversationId),idea)
        proposals.revise(b,rows(b).single(),mapOf("content" to "学习计划"))
        assertEquals("学习计划",fields(b).getString("content"))
        assertEquals("学习 Kotlin",fields(a).getString("title"))
        assertTrue(proposals.pendingDrafts(b.conversationId).all { it.card.responseKey==null })
    }

    @Test fun E007_duplicateNamesOnlySelectedIdentityCommitted() = scenario {
        val a = newDraft("寄件")
        val b = newDraft("寄件",a.conversationId)
        assertNotEquals(a.batchId,b.batchId)
        assertTrue(coordinator.confirm(b,rows(b).map { it.id }.toSet()) is InteractionOutcome.Continue)
        assertEquals(listOf("寄件"),saved())
        assertEquals("placed",rows(a).single().status)
        assertEquals("done",rows(b).single().status)
        assertEquals(a.id,proposals.pendingDrafts(b.conversationId).single().card.id)
    }

    @Test fun E008_partialBatchDoesNotCancelNeighbor() = scenario {
        val a = newDraft("读书")
        val b = place(start("列清单",a.conversationId),call("牛奶"),call("苹果"))
        val chosen = rows(b).last()
        coordinator.confirm(b,setOf(chosen.id))
        assertEquals(listOf("苹果"),saved())
        assertEquals(listOf("cancelled","done"),rows(b).map { it.status })
        assertEquals("placed",rows(a).single().status)
    }

    @Test fun E009_cancelParkedWithoutChangingCurrent() = scenario {
        val a = newDraft("早起")
        val b = newDraft("散步",a.conversationId)
        assertTrue(coordinator.cancel(current(a)) is InteractionOutcome.Continue)
        finish(a)
        assertEquals(b,current(b))
        assertEquals(DecisionStatus.Cancelled,current(a).decisionStatus)
        assertEquals(1,events(a).count { it.actionKey!=null && it.interactionId==a.id })
        assertTrue(saved().isEmpty())
    }

    @Test fun E010_historyCompressionKeepsOldObject() = scenario {
        val a = newDraft("买菜")
        val cid = a.conversationId
        val through = turns.lastSeq(cid)
        val b = newDraft("洗碗",cid)
        turns.summarize(cid,through,turns.lastSeq(cid),"此前请求：准备晚饭")
        db.sessions.store.trimCache()
        val restored = proposals.restoreDraft(proposals.suspendDraft(current(a)))
        assertTrue(events(a).single { it.id==a.messageId }.isCompacted)
        assertEquals("买菜",fields(restored).getString("title"))
        assertFalse(current(b).draftSuspended)
        assertTrue(coordinator.confirm(restored,rows(a).map { it.id }.toSet()) is InteractionOutcome.Continue)
        assertEquals(listOf("买菜"),saved())
    }
}
