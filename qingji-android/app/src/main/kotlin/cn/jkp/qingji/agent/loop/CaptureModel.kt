package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.conversation.isV3
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/** 单次归纳只接受新增草案，不把模型输出当成任意本地命令。 */
class CaptureModel(private val delegate: Model,private val categories: List<String>) : Model {
    override suspend fun reply(turn: SessionTurn, history: JSONArray, tools: JSONArray): Completion {
        if (turn.roundCount != 0) return Completion.Failure("bad_response","归纳只处理独立录入原文")
        val text = (history.length()-1 downTo 0).map { history.getJSONObject(it) }
            .firstOrNull { it.optString("role")=="user" }?.optString("content")?.takeIf { it.isNotBlank() }
            ?: return Completion.Failure("bad_response","缺少归纳原文")
        val prompt = """只做一次录入归纳，返回 JSON 数组，不调用工具。每项为 {"kind":"entry","amount":"35.00","type":"expense","category":"餐饮","title":"午饭","note":"公司食堂"} 或 {"kind":"task","title":"标题","dueDate":"YYYY-MM-DD","dueTime":"HH:mm"} 或 {"kind":"idea","title":"可选标题","content":"原文"}。记账的 title 写收支事项，note 只写店名、地点、同行人等补充信息，缺失则省略，不虚构。想法的 title 为简短标题，缺失则省略。金额为元字符串，收入用 income。缺失时间省略。另报的提醒不写入起止和备注，用 reminderPlan 对象，例如 {"items":[{"anchor":"due","minutes":-30},{"anchor":"fixed","at":"YYYY-MM-DDTHH:mm"}]}。类别仅可用 ${JSONArray(categories)}。查询、编辑或删除请求返回空数组。"""
        val input = if (turn.isV3) {
            val rule = "只处理最后一条用户原话中独立、明确的新录入。发送时间 " + turn.sentAt() +
                "。所附历史只供判断是否依赖前文，不能作为新增内容。若涉及历史、指代、纠错、修改、补充、建议、询问、回答、多条连续输入或不确定，返回 []。"
            JSONArray().put(JSONObject().put("role","system").put("content",rule+prompt)).extend(history)
        } else JSONArray().put(JSONObject().put("role","system").put("content",prompt))
            .put(JSONObject().put("role","user").put("content",text))
        val result = delegate.reply(turn,input,JSONArray())
        if (result !is Completion.Success) return result
        if (result.finishReason != "stop" || result.calls.isNotEmpty())
            return Completion.Failure("bad_response","归纳未完成或包含未授权的工具调用")
        return try {
            val raw = result.text.trim()
            val fenced = raw.startsWith("```json") && raw.endsWith("```")
            val reader = JSONTokener(if (fenced) raw.removePrefix("```json").removeSuffix("```").trim() else raw)
            val items = reader.nextValue() as? JSONArray ?: throw JSONException("array")
            require(reader.nextClean() == 0.toChar() && items.length() > 0)
            val calls = (0 until items.length()).map { index ->
                val item = items.getJSONObject(index)
                val kind = item.remove("kind")
                require(kind in listOf("entry","idea","task"))
                require(!item.has("id") && (kind != "entry" || item.optString("category") in categories))
                item.put("explicit",false)
                ToolCall("capture_$index","propose_$kind",item.toString())
            }
            Completion.Success("",calls,"tool_calls")
        } catch (_: JSONException) { Completion.Failure("bad_response","归纳格式无效") }
        catch (_: IllegalArgumentException) { Completion.Failure("bad_response","无法识别归纳类型") }
    }
}
