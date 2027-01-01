package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal fun ToolCall.input() = cn.jkp.qingji.data.conversation.ToolCallInput(id,name,arguments)

internal fun ToolCall.signature(): String {
    val normalized = try {
        val obj = JSONObject(arguments)
        JSONObject().apply { obj.keys().asSequence().sorted().forEach { put(it,obj.get(it)) } }.toString()
    } catch (_: JSONException) { arguments }
    return "$name:$normalized"
}

internal fun Completion.Success.message() = JSONObject().put("role","assistant").put("content", text).apply {
    if (calls.isNotEmpty()) put("tool_calls", JSONArray(calls.map {
        JSONObject().put("id",it.id).put("type","function").put("function",
            JSONObject().put("name",it.name).put("arguments",it.arguments))
    }))
}
