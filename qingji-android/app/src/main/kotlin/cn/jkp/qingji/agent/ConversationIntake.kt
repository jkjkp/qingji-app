package cn.jkp.qingji.agent

import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.json.JSONObject

data class DraftReference(val card: SessionInteraction, val field: String?=null, val itemId: Long?=null)

internal class ConversationIntake(private val turns: TurnRepository) {
    suspend fun start(
        raw: String, cid: String?, model: String, endpoint: String, params: String, ref: DraftReference?=null,
    ): SessionTurn {
        val options = JSONObject(params)
        require(ref==null || ref.card.conversationId==cid) { "引用不属于当前会话" }
        ref?.let {
            options.put("draftTarget",JSONObject().put("id",it.card.id).put("messageId",it.card.messageId)
                .put("batch",it.card.batchId).put("revision",it.card.revision)
                .put("field",it.field).put("item",it.itemId))
        }
        return turns.start(raw,model,endpoint,options.toString(),cid)
    }
}
