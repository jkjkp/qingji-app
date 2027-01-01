package cn.jkp.qingji.data.ledger

import cn.jkp.qingji.domain.ledger.ForeignMoney
import cn.jkp.qingji.domain.ledger.containsDecimal
import cn.jkp.qingji.domain.ledger.foreignCode
import cn.jkp.qingji.domain.ledger.foreignUnits
import cn.jkp.qingji.domain.ledger.fxInputs
import cn.jkp.qingji.domain.ledger.money
import cn.jkp.qingji.domain.ledger.originalValue
import cn.jkp.qingji.domain.ledger.parseAmountFen
import java.time.LocalDateTime
import org.json.JSONObject

private val conversionKeys = setOf("exchangeRate","actualCny","rateDate","quoteDay","fxProvider","fetchedAt","fxPending")

internal fun JSONObject.copyFx(fx: ForeignMoney) {
    val data = fx.json()
    (fxInputs + conversionKeys).forEach { key ->
        remove(key)
        if (data.has(key)) put(key, data.get(key))
    }
    put("amount", money(fx.fen))
}

/** 在事务外只预取必要的报价。后续仍须复核来源、草稿版本、发生日期。 */
internal suspend fun ExchangeRates.prepareFx(args: JSONObject, before: JSONObject?, fallback: Long) {
    val code = args.opt("currency") as? String ?: before?.opt("currency") as? String ?: return
    if (args.has("exchangeRate") || args.has("actualCny") || args.has("amount")) return
    if (!args.has("currency") && before?.optString("fxProvider") in setOf("manual","actual")) return
    val date = (args.opt("occurred") as? String)?.let { LocalDateTime.parse(it).toLocalDate() }
        ?: localDay(before?.optLong("timestamp",fallback) ?: fallback)
    val reprice = before != null && args.has("occurred") &&
        (before.optBoolean("fxPending") || before.optString("fxProvider") == "Frankfurter" &&
            localDay(before.getLong("timestamp")) != date)
    if (args.has("currency") || args.has("originalAmount") || reprice) {
        try {
            lookup(code,date)
        } catch (_: QuoteUnavailable) {
            // 保留可编辑的原价草稿。手动换算、重试和最终确认都在原卡完成。
        }
    }
}

internal fun ExchangeRates.resolveFx(data: JSONObject, old: JSONObject?, keys: Set<String>) {
    if (!data.has("currency")) {
        require(fxInputs.none(data::has)) { "请补充原币种。" }
        parseAmountFen(data.getString("amount"))
        return
    }
    if (keys.isEmpty()) {
        if (data.optBoolean("fxPending")) {
            originalValue(data.getString("currency"),data.getString("originalAmount"))
            require(!data.has("amount"))
            return
        }
        requireNotNull(ForeignMoney.from(data)).verify(parseAmountFen(data.getString("amount")))
        return
    }
    val code = foreignCode(data.getString("currency"))
    val original = data.getString("originalAmount")
    val day = localDay(data.getLong("timestamp"))
    val previous = old?.takeUnless { it.optBoolean("fxPending") }?.let(ForeignMoney::from)
    require(keys.count { it in setOf("exchangeRate","actualCny","amount") } <= 1) { "汇率和实际扣款只能填写一项。" }
    val fx = when {
        "amount" in keys || "actualCny" in keys -> {
            require(previous != null || "actualCny" in keys) { "外币原价传 originalAmount，实际扣款传 actualCny。" }
            ForeignMoney(code,original,"actual",actual=data.getString(if ("amount" in keys) "amount" else "actualCny"))
        }
        "exchangeRate" in keys -> ForeignMoney(code,original,"manual",rate=data.getString("exchangeRate"))
        previous != null && "currency" !in keys && !previous.automatic -> previous.copy(original = original)
        previous != null && "currency" !in keys && "originalAmount" !in keys &&
            ("occurred" !in keys || previous.requested == day) -> previous
        else -> cached(code,day)?.convert(original)
    }
    if (fx == null) {
        originalValue(code,original)
        conversionKeys.forEach { data.remove(it) }
        data.remove("amount")
        data.put("currency",code).put("fxPending",true)
    } else data.copyFx(fx)
    if ((old == null || !old.has("currency")) && (data.optString("note").replace(" ","") in listOf(original+code, code+original) ||
        (foreignUnits(data.optString("note")) == setOf(code) &&
         data.optString("note").containsDecimal(original) && data.optString("note").trim().matches(
             Regex("""[0-9. ]+(美元|美金|日元|港币|欧元|英镑)"""))))) data.remove("note")
}
