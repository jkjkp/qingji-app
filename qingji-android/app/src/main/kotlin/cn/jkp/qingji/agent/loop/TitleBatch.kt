package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** 只摘取可独立使用的短事项，不根据类别、时间、金额或店名猜用途。 */
internal fun titleSuggestion(note: String): String? {
    val head = note.substringBefore('，').substringBefore(',').substringBefore('（').substringBefore('(')
        .substringBefore('\n').trim()
    if (head.length !in 2..16 || head.none(Char::isLetter) ||
        Regex("""[?？。！!：:/@￥¥]|\d{5}|\d+(?:元|块)|不确定|不记得|未知|不详|待补|^(?:和|与|跟|给|在|由|帮)""").containsMatchIn(head)) return null
    val parts=head.split(Regex("""\s+"""))
    if (parts.size==2 && parts.all { word -> word.all { it.code in 0x4E00..0x9FFF } })
        return parts.first().takeIf { it.length in 2..6 }
    return head.takeIf { parts.size<=2 }
}

internal suspend fun buildTitleBatch(
    turn: SessionTurn, proposals: ProposalRepository, tools: ToolRegistry,
    answer: JSONObject, scope: JSONObject, items: JSONArray,
): SessionTurn? {
    val expected = mutableMapOf<Long, JSONObject>()
    var manual = 0
    val calls = List(items.length()) { index ->
        val item = items.getJSONObject(index)
        val id = item.getLong("id")
        if (expected.put(id,item)!=null || !item.getBoolean("missing_title")) return null
        val title = titleSuggestion(item.opt("note") as? String ?: "").orEmpty()
        if (title.isEmpty()) manual++
        val args = JSONObject().put("kind","entry").put("id",id).put("title",title)
        ToolCall(UUID.randomUUID().toString(),"propose_edit",args.toString())
    }
    val drafts = calls.map { call ->
        val result = tools.prepare(call).run()
        if (!result.has("draft")) return null
        JSONObject().put("role","tool").put("tool_call_id",call.id).put("content",result.toString())
    }
    val header = Completion.Success("",calls,"tool_calls").message()
        .put("titleReview",answer.getJSONObject("titleReview"))
        .put("content",answer.getString("content") + "从备注提取了 ${calls.size-manual} 条建议，尚未修改。")
    return proposals.place(turn,calls.map { it.input() },listOf(header)+drafts,
        review = scope, candidates = expected)
}
