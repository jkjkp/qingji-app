package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.structured.RenderCatalog
import cn.jkp.qingji.agent.structured.StructuredTurnSupport
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.json.JSONArray
import org.json.JSONObject

private val additions = setOf("propose_task","propose_entry","propose_idea")

/** 展示与操作互斥。模型明确报告漏调时，只能再请求一次单项提案，且必经确认。 */
internal fun renderTool(catalog: RenderCatalog?) = StructuredTurnSupport.tool(catalog).also { tool ->
    tool.getJSONObject("function").getJSONObject("parameters").getJSONObject("properties")
        .put("unfulfilledAdd",JSONObject().put("type","string").put("enum",JSONArray(additions.toList()))
            .put("description","本轮明确要新增一项，但尚无提案时，指明缺少的新增能力。"))
}

internal fun Completion.Success.missedAddition(): String? {
    val call = calls.singleOrNull()?.takeIf { it.name==StructuredTurnSupport.TOOL_NAME } ?: return null
    return runCatching { call.objectArgs().optString("unfulfilledAdd") }.getOrNull()?.takeIf { it in additions }
}

internal suspend fun TurnRepository.canRepair(turn: SessionTurn) = inspectSession(turn.conversationId) { s ->
    s.activeTurn==turn && turn.roundCount==0 && turn.captureId==null && turn.resumeMessageId==null &&
        s.proposals.values.none { it.turnId==turn.id } &&
        s.interactions.values.none { it.turnId==turn.id || it.blocking && it.decisionStatus=="pending" } &&
        s.messages.values.lastOrNull { it.role=="user" }?.let { it.turnId==turn.id && it.actionKey==null }==true &&
        !JSONObject(turn.params!!).has("draftTarget")
}

/** 工具 ID 即使未执行也要闭合。恢复时只展示失败，不能重复消耗一次补调。 */
internal suspend fun TurnRepository.beginRepair(turn: SessionTurn, call: ToolCall?): SessionTurn {
    if (call==null) return checkpoint(turn,"running",signature=REPAIR_WRITE)
    val reason = rejected("missing_proposal","没有生成提案。按原话只调用一次指定的新增工具，等待用户确认。")
    val batch = listOf(Completion.Success("",listOf(call),"tool_calls").message(),call.result(reason))
    return checkpoint(turn,"running",batch,signature=REPAIR_WRITE)
}

internal suspend fun TurnRepository.notSaved(turn: SessionTurn) =
    checkpoint(turn,"terminal",listOf(assistant("没有生成有效提案，尚未保存。").put("retryWrite",true)))

/** 标题预览按钮携带明确范围。数据只由当前查账工具读取，模型只能给缺标题的实际候选提出改动。 */
internal fun JSONArray.titleTools(): JSONArray {
    val narrowed = JSONArray()
    for (i in 0 until length()) {
        val declaration = getJSONObject(i)
        if (declaration.getJSONObject("function").getString("name") in setOf("propose_edit","ask_user"))
            narrowed.put(declaration)
    }
    return narrowed
}

internal suspend fun TurnRepository.titlePage(
    turn: SessionTurn, scope: JSONObject, tools: cn.jkp.qingji.agent.tools.ToolRegistry, versions: ReadVersions,
): SessionTurn {
    val args = JSONObject(scope.toString()).put("want","title_audit")
    val call = ToolCall("title_${turn.id}","query_ledger",args.toString())
    val value = tools.prepare(call).run()
    val complete = value.optString("audit")=="title" && value.optLong("unknown",-1)==0L &&
        value.optLong("count",-1)==value.optLong("checked",-2) && value.optString("version").isNotBlank()
    if (!complete || value.getJSONArray("items").length()==0)
        return TitleReview(this,tools,turn).review(args)
    versions.remember(call.name,value)
    val prompt = Completion.Success("",listOf(call),"tool_calls").message()
    return checkpoint(turn,"running",listOf(prompt,call.result(value)))
}
