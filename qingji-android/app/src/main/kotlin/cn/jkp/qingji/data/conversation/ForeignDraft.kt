package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.data.conversation.session.SessionState
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.domain.ledger.ForeignMoney
import cn.jkp.qingji.domain.ledger.containsDecimal
import cn.jkp.qingji.domain.ledger.foreignAmountUnits
import cn.jkp.qingji.domain.ledger.foreignCode
import cn.jkp.qingji.domain.ledger.foreignUnits
import cn.jkp.qingji.domain.ledger.fxInputs
import cn.jkp.qingji.domain.ledger.parseAmountFen
import cn.jkp.qingji.domain.ledger.statesYuan
import org.json.JSONObject

/** 引用原问题的原话，防止点「记支出」后，模型只传无单位的数字。 */
internal fun SessionState.moneyEvidence(
    turn: SessionTurn, facts: JSONObject?, questionId: Long? = null,
): String {
    val inputs = turnInputs(turn)
    val ids = inputs.mapTo(mutableSetOf()) { it.id }
    for (key in fxInputs + "amount") facts?.optJSONObject(key)?.optLong("messageId")?.let { ids.add(it) }
    val questions = inputs.mapNotNull { it.interactionId }.toMutableSet()
    questionId?.let { questions.add(it) }
    interactions.values.filter { it.responseMessageId in ids }.forEach { questions.add(it.id) }
    for (id in questions) {
        val question = interactions[id] ?: continue
        val basis = JSONObject(question.definition).optJSONArray("basisMessageIds")
        if (basis != null && basis.length() > 0) {
            repeat(basis.length()) { ids.add(basis.getLong(it)) }
        } else turns[question.turnId]?.let { prior -> turnInputs(prior).forEach { ids.add(it.id) } }
    }
    val sources = ids.mapNotNull { messages[it]?.takeIf { row -> row.role == "user" } }
    return bodies.read(sources).joinToString("\n") { it.content.orEmpty() }
}

internal fun checkMoneySource(data: JSONObject, keys: Set<String>, text: String) {
    if (keys.none { it == "amount" || it in fxInputs }) return
    val units = foreignUnits(text)
    if (!data.has("currency")) {
        require((units.isEmpty() || text.statesYuan(data.optString("amount"))) &&
            foreignUnits(data.optString("note")).isEmpty()) {
            "原话含外币。请传 currency 和 originalAmount，不可直接当作人民币。"
        }
        return
    }
    if ("currency" in keys || "originalAmount" in keys) {
        val code = foreignCode(data.getString("currency"))
        require("currency" !in keys || code in units) { "请核实原币种。" }
        if ("originalAmount" in keys) {
            val original = data.getString("originalAmount")
            val bound = text.foreignAmountUnits(original)
            require(text.containsDecimal(original) && (bound.isEmpty() || code in bound ||
                "?" in bound && code in units)) { "请核对原币金额和对应币种。" }
        }
    }
    for (key in listOf("exchangeRate","actualCny","amount")) {
        if (key !in keys) continue
        val number = data.getString(key)
        require(text.containsDecimal(number)) { "只可使用用户明确提供的汇率或实际人民币金额，自动折算时请省略这些字段。" }
        if (units.isNotEmpty() && (text.foreignAmountUnits(number).isNotEmpty() ||
                data.optString("originalAmount").toBigDecimalOrNull()?.compareTo(number.toBigDecimal()) == 0)) {
            require(key != "exchangeRate" && text.statesYuan(number)) { "外币原价不能充当汇率或实际人民币扣款。" }
        }
    }
}

internal fun SessionState.checkEntryAmounts(chosen: List<SessionProposal>) {
    for (row in chosen.filter { it.targetType == "entry" && it.tool != "propose_delete" }) {
        val payload = JSONObject(row.payload)
        val after = payload.getJSONObject("after")
        require(!after.optBoolean("fxPending")) { "尚未换算，请在确认卡重试或填写汇率、实际人民币金额。" }
        val fx = ForeignMoney.from(after)
        if (fx != null) {
            fx.verify(parseAmountFen(after.getString("amount")))
        } else if (row.tool == "propose_entry") {
            val source = requireNotNull(turns[row.turnId])
            checkMoneySource(after,setOf("amount"),moneyEvidence(source,payload.optJSONObject("operationOrigins")))
        }
    }
}
