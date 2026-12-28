package cn.jkp.qingji.data.conversation.session

import cn.jkp.qingji.agent.interaction.InteractionOutcome
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class V2DraftGuardTest : V2DraftFixture() {
    @Test fun E021_confirmEarlierRevisionAfterManualEdit() = scenario {
        val a = newDraft("旧标题")
        val row = rows(a).single()
        proposals.revise(a,row,mapOf("title" to "新标题"))
        assertTrue(coordinator.confirm(a,setOf(row.id)) is InteractionOutcome.Failed)
        assertTrue(saved().isEmpty())
        assertNull(current(a).responseKey)
        val source = JSONObject(rows(a).single().payload).getJSONObject("fieldOrigins")
        assertEquals("manual",source.getJSONObject("title").getString("source"))
    }

    @Test fun E022_identicalLocalIdsInSeparateSessions() = scenario {
        val a = newDraft("甲的草稿")
        val b = newDraft("乙的草稿")
        assertEquals(a.id,b.id)
        assertEquals(a.messageId,b.messageId)
        assertEquals(rows(a).single().id,rows(b).single().id)
        val cross = a.copy(conversationId=b.conversationId)
        assertTrue(coordinator.confirm(cross,setOf(rows(a).single().id)) is InteractionOutcome.Failed)
        assertTrue(coordinator.cancel(cross) is InteractionOutcome.Failed)
        assertEquals(a,current(a))
        assertEquals(b,current(b))
        assertTrue(saved().isEmpty())
    }

    @Test fun E023_staleOpenEditorAfterRestore() = scenario {
        val a = newDraft("旧编辑器")
        val old = rows(a).single()
        val restored = proposals.restoreDraft(proposals.suspendDraft(a))
        rejected { proposals.revise(a,old,mapOf("note" to "过期")) }
        assertEquals(restored,current(a))
        assertFalse(fields(a).has("note"))
    }

    @Test fun E024_foreignSelectionDoesNotAuthorizeBatch() = scenario {
        val a = newDraft("不勾选")
        val b = place(start("批量",a.conversationId),call("买菜"),call("买书"))
        val mixed = setOf(rows(a).single().id,rows(b).first().id)
        assertTrue(coordinator.confirm(b,mixed) is InteractionOutcome.Failed)
        assertEquals(b,current(b))
        assertTrue(saved().isEmpty())
    }

    @Test fun E025_concurrentConfirmOnlyConsumesOneAction() = scenario {
        val a = newDraft("只存一次")
        val selected = setOf(rows(a).single().id)
        val results = coroutineScope { List(2) { async { coordinator.confirm(a,selected) } }.awaitAll() }
        assertEquals(1,results.count { it is InteractionOutcome.Continue })
        assertEquals(1,results.count { it is InteractionOutcome.AlreadyHandled })
        assertEquals(1,events(a).count { it.actionKey!=null })
        assertEquals(listOf("只存一次"),saved())
    }

    @Test fun E026_noSecondExecutionWhileAnotherTurnRuns() = scenario {
        val a = newDraft("稍后再存")
        val running = start("正在查询",a.conversationId)
        val result = coordinator.confirm(a,setOf(rows(a).single().id))
        assertTrue(result is InteractionOutcome.Failed)
        assertEquals(a,current(a))
        assertEquals(running,db.sessions.files.read(a.conversationId).activeTurn)
        assertTrue(saved().isEmpty())
    }

    @Test fun E027_wrongOwnerTurnFromAnotherSession() = scenario {
        val a = newDraft("不许串改")
        val owner = bound(a,"改成别的",null)
        val before = events(a)
        rejected { proposals.patchDraft(a,mapOf("title" to "别的"),before.first().id,owner) }
        assertEquals("不许串改",fields(a).getString("title"))
        assertEquals(before,events(a))
    }

    @Test fun E028_modelInputCannotReferToAnOlderMessage() = scenario {
        val a = newDraft("旧指令")
        val source = events(a).first().id
        val owner = bound(a,"另一条指令")
        rejected { proposals.patchDraft(a,mapOf("title" to "误用"),source,owner) }
        assertEquals(a,current(a))
        assertEquals("旧指令",fields(a).getString("title"))
    }

    private suspend fun bound(card:SessionInteraction, text:String, cid:String?=card.conversationId): SessionTurn {
        val target = JSONObject().put("id",card.id).put("revision",card.revision)
            .put("batch",card.batchId).put("messageId",card.messageId)
        return start(text,cid,JSONObject(params).put("draftTarget",target).toString())
    }

    @Test fun unboundPatchIsRefusedEvenWithAValidCard() = scenario {
        val card = newDraft("会议")
        val owner = start("改到会议室",card.conversationId)
        rejected { proposals.patchDraft(card,mapOf("note" to "会议室"),events(card).last().id,owner) }
        assertEquals(card,current(card))
        assertEquals("",fields(card).optString("note"))
    }

    @Test fun E029_latePatchAfterNewerManualVersion() = scenario {
        val a = newDraft("安排时间")
        val owner = bound(a,"改成明天")
        val source = events(a).last().id
        proposals.revise(a,rows(a).single(),mapOf("dueDate" to "2026-12-30"))
        rejected { proposals.patchDraft(a,mapOf("dueDate" to "2026-12-27"),source,owner) }
        assertEquals("2026-12-30",fields(a).getString("dueDate"))
        assertEquals(a.revision+1,current(a).revision)
    }

    @Test fun E030_modelPatchThenReplayAfterStop() = scenario {
        val a = newDraft("慢跑")
        val owner = bound(a,"地点是体育场")
        val source = events(a).last().id
        val updated = proposals.patchDraft(a,mapOf("note" to "体育场"),source,owner,mapOf("note" to "user"))
        val history = events(a)
        assertEquals(a.messageId,history.last().replyToMessageId)
        assertEquals(owner.id,history.last().turnId)
        assertEquals(source,JSONObject(rows(a).single().payload).getJSONObject("fieldOrigins")
            .getJSONObject("note").getLong("messageId"))
        turns.checkpoint(owner,"terminal",abort=true)
        rejected { proposals.patchDraft(updated,mapOf("note" to "重复"),source,owner) }
        assertEquals("体育场",fields(a).getString("note"))
        assertEquals(updated,current(a))
        assertTrue(saved().isEmpty())
    }
}
