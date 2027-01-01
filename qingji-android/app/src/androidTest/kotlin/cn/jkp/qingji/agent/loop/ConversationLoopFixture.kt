package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.ConversationIntake
import cn.jkp.qingji.agent.agentTurnParams
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionTurn
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

abstract class ConversationLoopFixture : ActionFixture() {
    @org.junit.Before fun seedLedger() = scenario {
        ledger.addCategory("餐饮")
    }

    protected fun config(support: String="full") = agentTurnParams("fixture",65536L,support)
    protected suspend fun input(text: String, cid: String?=null, config: String=config()) =
        ConversationIntake(turns).start(text,cid,"fixture","https://example.invalid",config)
    protected suspend fun messages(turn: SessionTurn) = turns.messages(turn.conversationId).first().filter { it.turnId==turn.id }
    protected suspend fun source(turn: SessionTurn) = messages(turn).single { it.role=="user" }.id
    protected fun origins(id: Long,vararg keys: String) = JSONObject().apply {
        keys.forEach { put(it,JSONObject().put("source","user").put("messageId",id)) }
    }
    protected fun calls(vararg tools: ToolCall) = Completion.Success("",tools.toList(),"tool_calls")
    protected fun say(text: String) = Completion.Success(text,emptyList(),"stop")
    protected fun metadata(history: JSONArray) = JSONObject(history.getJSONObject(0).getString("content"))
    protected fun lastResult(history: JSONArray) = JSONObject(history.getJSONObject(history.length()-1).getString("content"))
    protected suspend fun respond(turn: SessionTurn, vararg steps: Completion, observe: (Int,JSONArray,JSONArray)->Unit={_,_,_->}): SessionTurn {
        var n=0
        val model = Model { _,history,available ->
            check(n<steps.size) { "发生额外请求，末次结果 ${history.getJSONObject(history.length()-1)}" }
            observe(n,history,available)
            steps[n++]
        }
        val end = TurnLoop(turns,tools,model,writes,clock).run(turn.conversationId,turn.id)
        assertEquals("模型调用数",steps.size,n)
        return end
    }
    protected suspend fun rows(turn: SessionTurn) = writes.ofTurn(turn.conversationId,turn.id)
    protected suspend fun fields(turn: SessionTurn, index: Int=0) = JSONObject(rows(turn)[index].payload).getJSONObject("after")
    protected suspend fun card(turn: SessionTurn) = interactions.byTurn(turn.conversationId,turn.id).single()
    protected fun link(card: SessionInteraction, status: String="answered") = JSONObject()
        .put("interactionId",card.id).put("revision",card.revision).put("status",status)
    protected suspend fun patch(turn: SessionTurn,set: JSONObject,index: Int=0,vararg args: Pair<String,Any>): ToolCall {
        val card=card(turn)
        return call("update_proposal","interactionId" to card.id,"revision" to card.revision,
            "proposalId" to rows(turn)[index].id,"set" to set,*args)
    }
    protected suspend fun posted(turn: SessionTurn,vararg actions: ToolCall): SessionTurn {
        val result = respond(turn,calls(*actions))
        assertTrue(result.detachedDraft)
        assertEquals(actions.size,rows(turn).size)
        return result
    }
    protected suspend fun submitNew(turn: SessionTurn, selected: Set<Long>? = null) {
        val selection = selected ?: rows(turn).map { it.id }.toSet()
        val group = requireNotNull(card(turn).batchId)
        writes.resolve(turn.conversationId,group,selection)
        db.sessions.store.trimCache()
        assertEquals(selection.size,rows(turn).count { it.status=="done" })
    }
}
