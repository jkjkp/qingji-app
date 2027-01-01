package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.tools.Prepared
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import org.json.JSONException
import org.json.JSONObject

internal const val REPAIR_WRITE = "missing_write"

/** 即使替换了归纳适配器，也只能将整批新增候选交给用户审核。 */
internal fun Completion.Success.reviewableCapture(tools: ToolRegistry): Completion.Success? {
    if (finishReason != "tool_calls" || calls.isEmpty()) return null
    val safe = calls.map { call ->
        if (call.name !in setOf("propose_task","propose_entry","propose_idea") ||
            tools.prepare(call) !is Prepared.Ready) return null
        val args = JSONObject(call.arguments)
        if (args.has("id") || args.has("kind")) return null
        call.copy(arguments = args.put("explicit",false).toString())
    }
    return copy(text="",calls=safe)
}

internal fun ToolCall.writes() = name.startsWith("propose_") || name == "complete_task"

/** 同一个响应内工具 ID 必须唯一。已完成的读取在下一轮允许供应商重复使用其局部 ID。 */
internal fun Completion.Success.validProtocol(seen: Map<String,String>, allowQuestionWithAdds: Boolean=false): Boolean {
    if (calls.isEmpty()) return finishReason == "stop"
    if (calls.any { it.id.isBlank() || it.name.isBlank() } || calls.distinctBy { it.id }.size != calls.size) return false
    if (calls.any { it.name == "ask_user" } && calls.size != 1 && !(allowQuestionWithAdds && calls.independentQuestion())) return false
    if (calls.any { it.writes() || it.name == "ask_user" } && finishReason != "tool_calls") return false
    return calls.none { call ->
        val previous = seen[call.id]
        (call.name == "ask_user" && call.signature() in seen.values) ||
            (previous != null && (call.writes() || call.name == "ask_user" ||
                previous.startsWith("propose_") || previous.startsWith("complete_task:") || previous.startsWith("ask_user:")))
    }
}

/** 执行意图相同而显式许可位不同，仍是重复写入。 */
internal fun ToolCall.writeKey(): String = try {
    val args = JSONObject(arguments)
    args.remove("explicit")
    copy(arguments = args.toString()).signature()
} catch (_: JSONException) {
    signature()
}
