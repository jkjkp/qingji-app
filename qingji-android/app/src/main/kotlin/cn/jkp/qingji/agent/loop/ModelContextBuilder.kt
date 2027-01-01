package cn.jkp.qingji.agent.loop

import org.json.JSONObject

internal object ModelContextBuilder {
    private val protocol = setOf("role", "content", "tool_calls", "tool_call_id", "name")
    /** 只保留协议字段，界面附加的字段不能泄漏到请求体里。 */
    fun sanitize(message: JSONObject): JSONObject = JSONObject().apply {
        message.keys().asSequence().filter { it in protocol }.forEach { put(it, message.get(it)) }
    }
}
