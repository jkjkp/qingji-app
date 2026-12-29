package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.ConversationIntake
import cn.jkp.qingji.agent.DraftReference
import cn.jkp.qingji.data.conversation.session.V2DraftFixture
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class V2ContextTest : V2DraftFixture() {
    @Test fun oldHandwrittenMessagesSurviveCompressionAndReload() = scenario {
        val card = newDraft("取件")
        val cid = card.conversationId
        proposals.followUpDraft(card,"备注改为先联系门卫")
        val updated = current(card)
        proposals.revise(updated,rows(card).single(),mapOf("note" to "手动保留凭证"))
        val changed = current(card)
        proposals.followUpDraft(changed,"改到25:80")
        val original = events(card)
        assertTrue(original.any { it.content.orEmpty().contains("未变") })
        val last = original.last().seq
        turns.summarize(cid,last,last,"当前目标：旧备注不能覆盖实际草稿")
        db.sessions.store.trimCache()
        val unrelated = newDraft("其他会话绝不出现")
        val target = current(card)
        val settings=JSONObject(params).put("draftTarget",JSONObject().put("id",target.id)
            .put("revision",target.revision).put("batch",target.batchId).put("messageId",target.messageId))
        val turn = start("结合上下文把安排解释一下",cid,settings.toString())
        val budget=ContextBudget(turns,turn,JSONArray())
        val context=ModelContextBuilder.build(budget.rows(),turn.id).focusedOn(turn.boundDraft(proposals.pendingDrafts(cid)))
        val text=requireNotNull(budget.request(context)).toString()
        listOf("备注改为先联系门卫","手动保留凭证","改到25:80","未变","当前待确认内容","manual","取件").forEach {
            assertTrue(it,text.contains(it))
        }
        assertFalse(text.contains("其他会话绝不出现"))
        assertNull(turn.boundDraft(proposals.pendingDrafts(unrelated.conversationId)))
        assertEquals("结合上下文把安排解释一下",context.getJSONObject(context.length()-1).getString("content"))
    }

    @Test fun oldApprovalIsRepresentedByOneReceiptNotAUserCommand() = scenario {
        val a = newDraft("跑步")
        val cid = a.conversationId
        coordinator.confirm(a,setOf(rows(a).single().id))
        finish(a)
        val turn = start("刚才添加成功了吗",cid)
        val context = ModelContextBuilder.build(ContextBudget(turns,turn,JSONArray()).rows(),turn.id)
        assertFalse(context.toString().contains("确认添加"))
        assertEquals(1,(0 until context.length()).count { "本机执行结果" in context.get(it).toString() })
        assertFalse(context.toString().contains("request_id"))
        assertFalse(context.toString().contains("【本机执行结果】"))
        assertTrue(context.toString().contains("已执行"))
        assertFalse(context.toString().contains("tool_call_id"))
        assertEquals(listOf("跑步"),saved())
    }

    @Test fun staleBoundDraftNeverRedirectsToAnotherCard() = scenario {
        val a = newDraft("加班")
        val ref = DraftReference(a,"title",rows(a).single().id)
        val cid = a.conversationId
        proposals.revise(a,rows(a).single(),mapOf("title" to "开会"))
        val before = events(a)
        rejected { ConversationIntake(turns,proposals).start("喝茶",cid,"test","url",params,ref) }
        assertEquals(before,events(a))
        assertEquals("开会",fields(a).getString("title"))
    }

    @Test fun tinyBudgetKeepsToolPairsOrStopsBeforeModel() = scenario {
        val turn = start("现在的请求",config=JSONObject(params).put("max",2300).toString())
        val budget = ContextBudget(turns,turn,JSONArray())
        val history = JSONArray().put(assistant("长".repeat(3000)))
            .put(JSONObject().put("role","user").put("content","现在的请求"))
            .put(assistant("").put("tool_calls",JSONArray().put(JSONObject().put("id","a"))))
            .put(JSONObject().put("role","tool").put("tool_call_id","a")
                .put("content",JSONObject().put("items",JSONArray().put("量".repeat(5000))).toString()))
        val result = requireNotNull(budget.request(history))
        assertEquals(3,result.length())
        assertEquals("现在的请求",result.getJSONObject(0).getString("content"))
        assertEquals("a",result.getJSONObject(1).getJSONArray("tool_calls").getJSONObject(0).getString("id"))
        assertEquals("a",result.getJSONObject(2).getString("tool_call_id"))
        history.getJSONObject(1).put("content","必要".repeat(2000))
        assertNull(budget.request(history))
    }
}
