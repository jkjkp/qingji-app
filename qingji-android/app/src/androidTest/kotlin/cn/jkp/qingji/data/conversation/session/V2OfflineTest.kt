package cn.jkp.qingji.data.conversation.session

import cn.jkp.qingji.agent.loop.CaptureModel
import cn.jkp.qingji.agent.loop.Model
import cn.jkp.qingji.agent.loop.TurnLoop
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.writeTools
import cn.jkp.qingji.agent.transport.Completion
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class V2OfflineTest : V2DraftFixture() {
    private val registry = ToolRegistry(writeTools())
    private val offlineModel = Model { _,_,_ -> error("离线不能发出网络调用") }
    private suspend fun offline(t: SessionTurn) =
        TurnLoop(turns,registry,offlineModel,proposals,clock,offline=true).run(t.conversationId,t.id)
    private fun target(a: SessionInteraction) = JSONObject(params).put("draftTarget",JSONObject().put("id",a.id)
        .put("revision",a.revision).put("batch",a.batchId).put("messageId",a.messageId)).toString()

    @Test fun J001_localPatchWhileOffline() = scenario {
        val a = newDraft("取拍子")
        val turn = requireNotNull(proposals.followUpDraft(a,"备注改成先穿线"))
        offline(turn)
        assertEquals("先穿线",fields(a).getString("note"))
        assertTrue(turns.queue().first().isEmpty())
        assertTrue(saved().isEmpty())
    }

    @Test fun J002_offlineConfirmationUsesLocalReceipt() = scenario {
        val a = newDraft("取件")
        val turn = proposals.resolve(a.conversationId,a.batchId!!,setOf(rows(a).single().id))
        assertEquals("terminal",offline(turn).status)
        assertEquals(listOf("取件"),saved())
        val message = events(a).last()
        assertEquals("assistant",message.role)
        assertTrue(message.content.orEmpty().contains("取件"))
        assertTrue(turns.queue().first().isEmpty())
    }

    @Test fun J003_independentInputPreservedExactlyOnce() = scenario {
        val original = "新建待办 买蓝色水杯"
        val t = offline(start(original))
        val queued = turns.queue().first().single()
        assertEquals(queued.id,t.deferredCaptureId)
        assertEquals(original,queued.rawText)
        assertFalse(t.active)
        assertTrue(saved().isEmpty())
    }

    @Test fun J004_duplicateWordingKeepsDistinctQueueIds() = scenario {
        val original = "添加待办 买菜"
        val a = offline(start(original))
        val b = offline(start(original,a.conversationId))
        assertNotEquals(a.captureId,b.captureId)
        db.sessions.store.trimCache()
        val queued = turns.queue().first()
        assertEquals(listOf(a.captureId,b.captureId),queued.map { it.id })
        assertEquals(listOf(original,original),queued.map { it.rawText })
        assertTrue(saved().isEmpty())
    }

    @Test fun J005_independentCaptureRetainsOriginalRetryIdentity() = scenario {
        val t = offline(start("新建待办 带伞"))
        now += 7000
        val retry = turns.retry(t,t.model,t.endpoint,JSONObject(requireNotNull(t.params)))
        val next = offline(retry)
        assertEquals(t.id,next.id)
        assertEquals(t.captureId,next.captureId)
        assertEquals(t.captureId,turns.queue().first().single().id)
        assertEquals(t.createTime,next.createTime)
    }

    @Test fun J006_draftDependentTextCannotBecomeIndependentCapture() = scenario {
        val a = newDraft("取件")
        val raw = "把它改到我明天最后一节课结束之后"
        val t = offline(start(raw,a.conversationId,target(a)))
        assertEquals("waiting_user",t.status)
        assertNotNull(t.lastError)
        assertNull(t.captureId)
        assertEquals(raw,events(a).last { it.role=="user" }.content)
        assertEquals(a.revision,JSONObject(t.params!!).getJSONObject("draftTarget").getInt("revision"))
        assertEquals(a,current(a))
        assertTrue(turns.queue().first().isEmpty())
    }

    @Test fun J007_readRequestNotReplayedAsNewRecord() = scenario {
        val request = "查一下下个月要带的东西有哪些"
        val t = offline(start(request))
        assertEquals("waiting_user",t.status)
        assertNotNull(t.lastError)
        assertNull(t.captureId)
        assertEquals(request,turns.messages(t.conversationId).first().first { it.role=="user" }.content)
        assertTrue(turns.queue().first().isEmpty())
    }

    @Test fun J008_detachedDraftAndQueuedCaptureStayIndependent() = scenario {
        val a = newDraft("去药店")
        val old = proposals.suspendDraft(a)
        val t = offline(start("添加待办 取快递",a.conversationId))
        assertEquals(t.id,turns.pending().single().id)
        assertEquals(t.captureId,turns.queue().first().single().id)
        assertEquals(old,current(a))
        assertTrue(proposals.pendingDrafts(a.conversationId).single().suspended)
    }

    @Test fun J009_queueRestoresDraftWithoutAutomaticWrite() = scenario {
        val raw = "新增待办 取文件"
        val t = offline(start(raw))
        val seen = mutableListOf<String>()
        val capture = CaptureModel(Model { _,history,tools ->
            assertEquals(0,tools.length())
            seen += history.getJSONObject(history.length()-1).getString("content")
            Completion.Success("""[{"kind":"task","title":"取文件","explicit":true}]""",emptyList(),"stop")
        },emptyList())
        val retry = turns.retry(t,t.model,t.endpoint,JSONObject(t.params!!))
        val next = TurnLoop(turns,registry,offlineModel,proposals,clock,capture).run(retry.conversationId,retry.id)
        assertEquals(listOf(raw),seen)
        assertTrue(next.detachedDraft)
        assertTrue(turns.queue().first().isEmpty())
        assertTrue(saved().isEmpty())
        assertEquals("取文件",fields(cards.pending(t.conversationId).single()).getString("title"))
    }

    @Test fun J010_midnightRetryPreservesRequestInstantAndZone() = scenario {
        val zone = ZoneId.of("Asia/Shanghai")
        now = LocalDateTime.parse("2026-12-26T23:58").atZone(zone).toInstant().toEpochMilli()
        val original = now
        val t = offline(start("明天去超市买菜",config=JSONObject(params).put("zone",zone.id).toString()))
        now += 5 * 60_000L
        val retry = turns.retry(t,t.model,t.endpoint,JSONObject(t.params!!))
        val capture = CaptureModel(Model { row,_,_ ->
            assertEquals(original,row.createTime)
            assertEquals(zone.id,JSONObject(row.params!!).getString("zone"))
            Completion.Success("""[{"kind":"task","title":"去超市买菜","dueDate":"2026-12-27"}]""",emptyList(),"stop")
        },emptyList())
        TurnLoop(turns,registry,offlineModel,proposals,clock,capture).run(retry.conversationId,retry.id)
        assertEquals("2026-12-27",fields(cards.pending(t.conversationId).single()).getString("dueDate"))
        assertTrue(saved().isEmpty())
    }
}
