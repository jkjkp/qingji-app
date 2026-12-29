package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.data.conversation.DraftConflict
import cn.jkp.qingji.data.conversation.PendingDraft
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionTurn
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/** 只接受对入口已选版本的一次补丁。读取和管理由本地操作处理，无业务提交工具。 */
internal class DraftTurn(
    private val turns: TurnRepository, private val drafts: ProposalRepository,
    private val model: Model, private val offline: Boolean,
) {
    private fun definitions(draft: PendingDraft): JSONArray {
        val fields = when (draft.rows.single().targetType) {
            "task" -> "title note startDate startTime dueDate dueTime startReminder dueReminder reminderPlan repeatRule"
            "entry" -> "title note amount category type occurred refund"
            "idea" -> "title content tags occurred"
            else -> "name"
        }
        val options=JSONObject()
        for (key in fields.split(' ')) options.put(key,if (key=="reminderPlan") cn.jkp.qingji.agent.tools.reminderSchema() else JSONObject().put("type",
            if (key.endsWith("Reminder") || key=="refund") "boolean" else "string"))
        val patch=JSONObject().put("type","object").put("properties",options).put("additionalProperties",false)
        val properties=JSONObject().put("patch",patch)
        for ((name,value) in listOf("id" to draft.card.id,"revision" to draft.card.revision))
            properties.put(name,JSONObject().put("type","integer").put("enum",JSONArray().put(value)))
        val schema=JSONObject().put("type","object").put("properties",properties).put("additionalProperties",false)
            .put("required",JSONArray(listOf("id","revision","patch")))
        val fn=JSONObject().put("name","update_draft").put("parameters",schema)
            .put("description","仅修改当前助手消息里待确认的内容。只传明确变动的字段，清空传空字符串，金额单位元。不能确认保存。")
        return JSONArray().put(JSONObject().put("type","function").put("function",fn))
    }

    suspend fun run(turn: SessionTurn, rows: List<SessionMessage>): SessionTurn {
        suspend fun finish(text: String) = turns.checkpoint(turn,"terminal",listOf(assistant(text)))
        suspend fun pause(text: String) = turns.checkpoint(turn,"waiting_user",error=text)
        val draft = turn.boundDraft(drafts.pendingDrafts(turn.conversationId))
            ?: return finish("这条回复已更新，请重新核对。")
        if (draft.rows.size!=1) return finish("有多项等你确认，你想改的是哪一项？")
        val source = rows.singleOrNull { it.turnId==turn.id && it.role=="user" && it.kind=="message" }
            ?: return finish("原始修改请求不可用，请重新核对。")
        if (offline || JSONObject(turn.params!!).optString("support")=="none")
            return pause("这次调整需要联网并使用支持工具的模型。原话和之前的内容都已保留。")
        val tools = definitions(draft)
        val history = ModelContextBuilder.build(rows,turn.id).focusedOn(draft)
        val request = ContextBudget(turns,turn,tools).request(history)
            ?: return finish("对话太长，这次内容未变。你想改的是哪一项？")
        val reply = withTimeoutOrNull(180000L) { model.reply(turn,request,tools) }
        if (reply !is Completion.Success) return pause("还没改好。你的原话和之前的内容都已保留。")
        val call = reply.calls.singleOrNull()
        if (reply.finishReason!="tool_calls" || call?.name!="update_draft" || call.id.isBlank())
            return finish("我没弄清要怎么改。你想把哪一项改成什么？")
        val result = try {
            val reader=JSONTokener(call.arguments)
            val args=reader.nextValue() as? JSONObject ?: throw JSONException("object")
            val card=draft.card
            val id = args.opt("id")
            require(reader.nextClean()==0.toChar() && args.length()==3 && (id is Long || id is Int) &&
                args.getLong("id")==card.id && args.opt("revision")==card.revision)
            val patch=args.getJSONObject("patch")
            val fields=patch.keys().asSequence().associateWith { key ->
                val value=patch.get(key)
                if (key=="reminderPlan") return@associateWith cn.jkp.qingji.agent.tools.reminderToolValue(value)
                require(if (key.endsWith("Reminder") || key=="refund") value is Boolean else value is String)
                if (value=="") require(Regex("清空|删除|取消|去掉|不要").containsMatchIn(source.content.orEmpty()))
                value.toString()
            }
            val input = source.content.orEmpty()
            val stated = fields.filter { (key,value) ->
                val label=cn.jkp.qingji.data.conversation.draftLabel(key)
                label in input && (value in input && value.isNotBlank() ||
                    value.isEmpty() && Regex("清空|删除|取消|去掉").containsMatchIn(input))
            }.mapValues { "user" }
            val updated=drafts.patchDraft(card,fields,source.id,turn,stated)
            JSONObject().put("status","updated").put("revision",updated.revision).put("saved",false)
        } catch (_: JSONException) { return finish("这次没改成，内容未变。你想把哪一项改成什么？") }
        catch (e: DraftConflict) { return finish(e.message.orEmpty()) }
        catch (e: IllegalArgumentException) {
            return finish("内容未变。" + (e.message?.takeIf { it.any { c -> c in '一'..'鿿' } }
                ?: "请核对目标、版本和修改字段。"))
        }
        val fact=JSONObject().put("role","tool").put("tool_call_id",call.id).put("content",result.toString())
        return turns.checkpoint(turn,"terminal",listOf(reply.message().put("content",""),fact))
    }
}
