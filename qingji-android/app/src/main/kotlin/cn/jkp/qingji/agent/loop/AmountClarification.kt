package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.domain.ledger.containsDecimal
import cn.jkp.qingji.domain.ledger.foreignUnits
import cn.jkp.qingji.domain.ledger.parseAmountFen
import cn.jkp.qingji.domain.ledger.suggestedYuan
import org.json.JSONArray
import org.json.JSONObject

private val excess = Regex("""(?<![\d.\-])\d+\.\d{3,}(?![\d.])""")
private val yuan = Regex("""(?<![\d.])\d+(?:\.\d+)?(?=\s*元)|^\d+\.\d+$""")

/** 只检查模型选定的金额字段和问卡选项。原话提供数值证据，不用本地句式选择操作。 */
internal fun Completion.Success.checkAmounts(request: JSONArray): Completion.Success {
    if (calls.none { it.name in setOf("ask_user","propose_entry","propose_edit","update_proposal") }) return this
    val meta = JSONObject(request.getJSONObject(0).getString("content"))
    val inputs = meta.getJSONArray("currentInputs")
    val source = List(inputs.length()) { request.getJSONObject(it+1).getString("content") }.joinToString("\n")
    if (foreignUnits(source).isNotEmpty()) return this
    val original = excess.findAll(source).map { it.value }.distinct().singleOrNull()
    val suggested = original?.let(::suggestedYuan)
    val mapped = calls.map { call ->
        val args = runCatching { call.objectArgs() }.getOrNull() ?: return@map call
        if (call.name=="ask_user") {
            return@map call.amountOptions(args,source,original,suggested)
        }
        if (calls.size!=1 || original==null || args.has("currency")) return@map call
        val value = when (call.name) {
            "propose_entry","propose_edit" -> args.optString("amount")
            "update_proposal" -> {
                val changes = args.optJSONArray("changes")
                if (changes!=null && changes.length()!=1) return@map call
                (changes?.optJSONObject(0) ?: args).optJSONObject("set")?.optString("amount")
            }
            else -> null
        }
        if (value.isNullOrBlank() || value!=original && source.containsDecimal(value)) return@map call
        val question = JSONObject().put("basisMessageIds",JSONArray(List(inputs.length()) {
            inputs.getJSONObject(it).getLong("messageId")
        }).takeIf { it.length()<=8 })
        if (suggested==null) question.requestAmount() else question.correctAmount(suggested)
        args.optJSONObject("responseTo")?.let { question.put("responseTo",it) }
        call.copy(name="ask_user",arguments=question.toString())
    }
    return if (mapped==calls) this else copy(calls=mapped,text="")
}

private fun JSONObject.requestAmount() {
    remove("options")
    put("question","请提供准确的人民币金额，金额须大于零且最多保留两位小数。")
}

private fun JSONObject.correctAmount(value: String) = put("question","人民币金额最多保留两位小数，要用 $value 元吗？")
    .put("options",JSONArray().put(JSONObject().put("id","rounded").put("label","使用 $value 元")
        .put("value",value)).put(otherAmount()))

private fun otherAmount() = JSONObject().put("id","other_cny").put("action","enter_amount")
    .put("label","其他金额").put("value","other_cny")

private fun ToolCall.amountOptions(args: JSONObject, source: String, raw: String?, rounded: String?): ToolCall {
    val question = args.optString("question")
    if (raw!=null && yuan.findAll(question).any {
        it.value!=rounded && !source.containsDecimal(it.value)
    }) {
        if (rounded==null) args.requestAmount() else args.correctAmount(rounded)
        return copy(arguments=args.toString())
    }
    val options = args.optJSONArray("options") ?: return this
    val result = JSONArray()
    var adjusted = false
    var rejected = false
    for (i in 0 until options.length()) {
        val item = options.optJSONObject(i) ?: options.optString(i).let {
            JSONObject().put("id","option_${i+1}").put("label",it).put("value",it)
        }
        val label = item.optString("label")
        if (item.has("amount")) {
            val amount = item.optString("amount")
            if ((amount!=rounded && !source.containsDecimal(amount)) || runCatching { parseAmountFen(amount) }.isFailure) {
                rejected=true
                continue
            }
            val description = label.takeIf { it.containsDecimal(amount) && yuan.findAll(it).all { m ->
                m.value==amount && runCatching { parseAmountFen(m.value) }.isSuccess
            } } ?: "使用 $amount 元"
            item.put("value",amount).put("label",description).remove("amount")
            adjusted=true
        } else if (!item.has("targets") && item.optString("action")!="enter_amount" &&
            foreignUnits(label).isEmpty()) {
            val texts = listOf(label,item.optString("value"))
            val values = texts.flatMap { text -> yuan.findAll(text).map { it.value }.toList() }
            if (rounded!=null && raw!=null && texts.any { raw in it } &&
                values.all { it==raw || it==rounded || source.containsDecimal(it) }) {
                item.put("label",label.replace(raw,rounded)).put("value",texts[1].replace(raw,rounded))
                adjusted=true
            } else if (values.any { amount -> runCatching { parseAmountFen(amount) }.isFailure ||
                    (raw!=null && amount!=rounded && !source.containsDecimal(amount)) }) {
                rejected=true
                continue
            }
        }
        result.put(item)
    }
    if (!adjusted && !rejected) return this
    if (rejected && rounded!=null) args.correctAmount(rounded)
    else if (rejected) {
        args.requestAmount()
    } else {
        if (rounded!=null) {
            args.put("question",args.optString("question")+" 人民币金额最多保留两位小数。")
            if (result.length()<4 && (0 until result.length()).none {
                result.getJSONObject(it).optString("action")=="enter_amount"
            }) result.put(otherAmount())
        }
        args.put("options",result)
    }
    return copy(arguments=args.toString())
}
