package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.structured.RenderOutcome
import cn.jkp.qingji.agent.structured.StructuredTurnSupport
import cn.jkp.qingji.agent.tools.Prepared
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.domain.ledger.parseAmountFen
import org.json.JSONArray
import org.json.JSONObject

private val unsafe = Regex("""[？?，,；;。\n]|吗|么|呢|谁|几|多少|是否|如果|假如|可能|打算|准备|计划|预算|预计|不要|不记|不用|取消|撤销|删除|修改|改为|改成|上次|刚才|那笔|这笔|之前|有没有|查|退款|还是|或者|并且|再记|还花|分别|两笔|两条""")
private val spent = Regex("""(?:帮我)?(?:记一笔|记账)?[^\d元块]{0,24}?(?:花了|花费了?|支付了|付了|支出|消费了?)\s*(\d+(?:\.\d{1,2})?)\s*(?:元|块钱?)""")
private val taskCommand = Regex("""(?:请|帮我)?(?:添加|新建|新增|创建)(?:一条|一个|个)?待办[：:]?(.{2,48})""")
private val ideaCommand = Regex("""(?:帮我)?(?:记录|保存|记下)(?:一条|一个|个)?想法[：:](.{2,48})""")

// 仅有时段且地点、动作、物品明确时可以先出无时刻的卡；提醒、提问、过去时仍走普通流程。
private val errand = Regex("""(?:今天|明天|后天)?(?:今晚|明晚|今早|明早|早上|上午|中午|下午|傍晚|晚上)(?:回|去|到)[一-鿿]{1,8}(?:拿|带|取|送|还|交|领)[一-鿿]{1,10}""")
private val uncertain = Regex("了|过|没|不|别|提醒|之前|之后|已经|想法|支出|消费|记账|建议|如何|帮我查|或者|和|再|顺路|以及|点|改|问|说|忘")

internal const val REPAIR_WRITE = "missing_write"
internal data class MissedWrite(val name: String, val label: String, val amount: Long? = null, val errand: Boolean = false) {
    fun failure() = assistant("${label}还没有保存。").put("retryWrite",true)

    fun definitions(all: JSONArray): JSONArray {
        for (i in 0 until all.length()) {
            val tool = all.getJSONObject(i)
            if (tool.getJSONObject("function").getString("name")==name) return JSONArray().put(tool)
        }
        return JSONArray()
    }

    /** 补调结果只能生成单张待确认卡，不接受改金额、换工具或批量执行。 */
    fun validated(reply: Completion.Success, tools: ToolRegistry): Completion.Success? {
        val call = reply.calls.singleOrNull()?.takeIf { it.name==name } ?: return null
        if (tools.prepare(call) !is Prepared.Ready) return null
        val args = JSONObject(call.arguments)
        if (amount!=null && (args.optString("type")!="expense" || args.optBoolean("refund") ||
                runCatching { parseAmountFen(args.getString("amount")) }.getOrNull()!=amount)) return null
        return reply.copy(calls=listOf(call.copy(arguments=args.put("explicit",false).toString())))
    }
}

internal fun clearWrite(input: String): MissedWrite? {
    val text = input.trim().trimEnd('。','！','!')
    if (TurnIntent.of(text).errand && cn.jkp.qingji.domain.interaction.conditionalErrand(text)!=null &&
        !compound.containsMatchIn(text)) return MissedWrite("propose_task","这条待办",errand=true)
    if (text.length !in 3..64 || unsafe.containsMatchIn(text) || compound.containsMatchIn(text)) return null
    if (errand.matches(text) && !uncertain.containsMatchIn(text)) return MissedWrite("propose_task","这条待办",errand=true)
    if (taskCommand.matches(text)) return MissedWrite("propose_task","这条待办")
    if (ideaCommand.matches(text)) return MissedWrite("propose_idea","这条想法")
    if (Regex("待办|提醒|想法|明天|后天|将要|未|不|没|已记|说|例如|假设|需要|想买|和|再|又").containsMatchIn(text)) return null
    val value = spent.matchEntire(text)?.groupValues?.get(1) ?: return null
    return runCatching { MissedWrite("propose_entry","这笔支出",parseAmountFen(value)) }.getOrNull()
}

internal fun Completion.Success.onlyDisplay(structured: Boolean): Boolean {
    if (calls.isEmpty()) return !text.trim().startsWith("{") && !text.trimEnd().endsWith("？") && !text.trimEnd().endsWith("?")
    val one = calls.singleOrNull() ?: return false
    return structured && one.name==StructuredTurnSupport.TOOL_NAME &&
        StructuredTurnSupport.decode(one,null) is RenderOutcome.Ready
}
