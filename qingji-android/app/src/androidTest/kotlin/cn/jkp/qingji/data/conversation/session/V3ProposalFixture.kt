package cn.jkp.qingji.data.conversation.session

import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.ToolCallInput
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

/** 只替换模型输出，调用真实提案、回执与业务事务。 */
abstract class V3ProposalFixture : V2DraftFixture() {
    protected var requireConfirmation = false
    protected val writer = ProposalRepository(db,clock) { requireConfirmation }
    protected val settings get() = JSONObject(params).put("draftProtocol",3)
    private var next = 0

    protected suspend fun input(text: String, cid: String? = null, target: JSONObject? = null) =
        start(text,cid,settings.put("draftTarget",target).toString())

    protected suspend fun source(turn: SessionTurn) = turns.messages(turn.conversationId).first().single {
        it.role=="user" && it.turnId==turn.id
    }.id

    protected fun origin(id: Long, vararg fields: String) = JSONObject().apply {
        for (key in fields) put(key,JSONObject().put("source","user").put("messageId",id))
    }

    protected fun tool(name: String, fields: JSONObject) = ToolCallInput("call-${++next}",name,fields.toString())

    protected fun owner(vararg calls: ToolCallInput) = JSONObject().put("role","assistant").put("content","")
        .put("tool_calls",JSONArray(calls.map {
            JSONObject().put("id",it.id).put("type","function").put("function",
                JSONObject().put("name",it.name).put("arguments",it.arguments))
        }))

    protected fun batch(vararg calls: ToolCallInput) = listOf(owner(*calls)) + calls.map {
        JSONObject().put("role","tool").put("tool_call_id",it.id)
            .put("content",JSONObject().put("draft",JSONObject(it.arguments)).toString())
    }

    protected suspend fun task(turn: SessionTurn, title: String, sourceId: Long = -1) = tool("propose_task",
        JSONObject().put("title",title).put("explicit",true)
            .put("fieldOrigins",origin(if (sourceId<0) source(turn) else sourceId,"title")))

    protected suspend fun pending(turn: SessionTurn, vararg calls: ToolCallInput): SessionInteraction {
        val saved = requireNotNull(writer.place(turn,calls.toList(),batch(*calls)))
        check(saved.detachedDraft && JSONObject(saved.params!!).getInt("draftProtocol")==3)
        return cards.byTurn(turn.conversationId,turn.id).single()
    }

    protected suspend fun proposed(title: String, cid: String? = null): SessionInteraction {
        val turn = input(title,cid)
        return pending(turn,task(turn,title))
    }

    protected fun identity(card: SessionInteraction) = JSONObject().put("interactionId",card.id)
        .put("revision",card.revision)

    protected suspend fun edit(card: SessionInteraction, vararg pairs: Pair<String,String>) =
        identity(card).put("proposalId",rows(card).single().id).put("set",JSONObject(pairs.toMap()))

    protected suspend fun revise(turn: SessionTurn, args: JSONObject, name: String = "update_proposal"): SessionTurn {
        val call = tool(name,args)
        return writer.changeProposal(turn,call,args,owner(call))
    }

    protected fun reference(card: SessionInteraction, field: String? = null) =
        JSONObject().put("id",card.id).put("messageId",card.messageId).put("revision",card.revision)
            .put("batch",card.batchId).put("field",field)
}
