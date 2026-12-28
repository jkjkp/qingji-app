package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** 仅把与单项操作相符的短问句交给确认卡。工具附带的成功断言、额外问题和组件标记均不展示。 */
internal fun Completion.Success.confirmationQuestion(): String? {
    val target = when (calls.singleOrNull()?.name) {
        "propose_task" -> "(?:添加|新建|创建)这条待办"
        "propose_idea" -> "(?:保存|记录|添加)这条想法"
        "propose_entry" -> "(?:记下|记录|添加)这笔(?:账|账目)"
        "propose_edit" -> "(?:确认修改|保存修改|应用这些修改)"
        "propose_delete" -> "删除这条记录"
        else -> return null
    }
    return text.trim().takeIf { it.length<=30 && Regex("(?:要|需要|确认要)(?:我|我帮你)?$target(?:吗|么)[?？]").matches(it) }
}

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
