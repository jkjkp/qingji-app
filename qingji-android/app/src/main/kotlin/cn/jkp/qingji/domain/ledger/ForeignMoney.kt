package cn.jkp.qingji.domain.ledger

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.Currency
import java.util.Locale
import org.json.JSONObject

internal val fxInputs = setOf("currency", "originalAmount", "exchangeRate", "actualCny")

internal fun foreignCode(value: String): String {
    val code = value.uppercase(Locale.ROOT)
    require(code.matches(Regex("[A-Z]{3}")) && code != "CNY" &&
        runCatching { Currency.getInstance(code).defaultFractionDigits }.getOrDefault(-1) in 0..4) {
        "请提供有效的外币代码，例如 USD、HKD 或 JPY。"
    }
    return code
}

private fun decimal(text: String, digits: Int): BigDecimal {
    require(text.length in 1..36 && text.matches(Regex("[0-9]+(\\.[0-9]+)?"))) { "请提供有效的十进制金额或汇率。" }
    val value = BigDecimal(text)
    require(value.signum() > 0 && value.stripTrailingZeros().scale() <= digits) { "请核对金额或汇率的小数位和正负号。" }
    return value
}

internal fun originalValue(currency: String, amount: String): BigDecimal {
    val digits = Currency.getInstance(foreignCode(currency)).defaultFractionDigits
    return decimal(amount, digits).setScale(digits)
}

internal fun rateValue(rate: String): BigDecimal = decimal(rate, 16)

/** 只冻结本次采用的折算依据。实际扣款不反推银行汇率。 */
internal data class ForeignMoney(
    val currency: String, val original: String, val provider: String,
    val rate: String? = null, val actual: String? = null,
    val requested: LocalDate? = null, val date: LocalDate? = null, val fetched: Long? = null,
) {
    val automatic get() = provider == "Frankfurter"
    val fen: Long
    init {
        val value = originalValue(currency, original)
        require(currency == foreignCode(currency))
        if (automatic) {
            require(requested != null && date != null && fetched != null &&
                date in requested.minusDays(7)..requested) { "没有匹配该日期的汇率。" }
        } else require(requested == null && date == null && fetched == null)
        fen = if (provider == "actual") {
            require(rate == null && actual != null)
            parseAmountFen(actual)
        } else {
            require((automatic || provider == "manual") && actual == null && rate != null)
            parseAmountFen(value.multiply(rateValue(rate)).setScale(2, RoundingMode.HALF_UP).toPlainString())
        }
    }

    val originalText get() = "$currency ${originalValue(currency, original).toPlainString()}"
    val rateText get() = when {
        automatic -> "$rate · $provider · $date"
        rate != null -> "$rate · 手动"
        else -> "实际扣款"
    }

    fun json(): JSONObject = JSONObject().put("currency",currency).put("originalAmount",original)
        .put("fxProvider",provider).put("exchangeRate",rate).put("actualCny",actual)
        .put("quoteDay",requested?.toString()).put("rateDate",date?.toString()).put("fetchedAt",fetched)

    fun verify(amount: Long): ForeignMoney {
        require(amount == fen) { "人民币金额与外币换算不一致，请重新核对。" }
        return this
    }

    companion object {
        fun from(data: JSONObject): ForeignMoney? {
            if (!data.has("currency")) {
                require((fxInputs + setOf("fxProvider","rateDate","quoteDay","fetchedAt")).none(data::has)) {
                    "请先补全币种和原币金额。"
                }
                return null
            }
            fun text(key: String) = data.opt(key) as? String
            return ForeignMoney(requireNotNull(text("currency")), requireNotNull(text("originalAmount")),
                requireNotNull(text("fxProvider")), text("exchangeRate"), text("actualCny"),
                text("quoteDay")?.let(LocalDate::parse), text("rateDate")?.let(LocalDate::parse),
                (data.opt("fetchedAt") as? Number)?.toLong())
        }

        fun decode(value: String): ForeignMoney = requireNotNull(from(JSONObject(value)))
    }
}

// 只检查已提议记账的金额单位，不据此选择操作或创建账目。
private val currencyNames by lazy {
    val localNames = Currency.getAvailableCurrencies().filter { it.currencyCode != "CNY" && it.defaultFractionDigits >= 0 }
        .associate { it.getDisplayName(Locale.SIMPLIFIED_CHINESE) to it.currencyCode }
    localNames + mapOf(
    "美元" to "USD", "美金" to "USD", "美刀" to "USD", "US$" to "USD", "港元" to "HKD",
    "港币" to "HKD", "HK$" to "HKD", "日元" to "JPY", "日币" to "JPY", "円" to "JPY",
    "欧元" to "EUR", "欧币" to "EUR", "€" to "EUR", "英镑" to "GBP", "£" to "GBP",
    "澳元" to "AUD", "澳币" to "AUD", "加元" to "CAD", "加币" to "CAD",
    "新加坡元" to "SGD", "新币" to "SGD", "新台币" to "TWD", "台币" to "TWD",
    "韩元" to "KRW", "韩币" to "KRW", "₩" to "KRW", "泰铢" to "THB", "越南盾" to "VND",
    "人民币离岸" to "CNH", "CNH" to "CNH", "瑞士法郎" to "CHF", "卢布" to "RUB", "马币" to "MYR", "林吉特" to "MYR", "$" to "?"
    )
}
private val monetaryUnit by lazy {
    val codes = Currency.getAvailableCurrencies().map { it.currencyCode }.filter { it != "CNY" }
    val names = currencyNames.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }
    Regex("$names|(?<![A-Z])(?:${codes.joinToString("|")})(?![A-Z])")
}
internal fun foreignUnits(text: String): Set<String> {
    if (text.isBlank()) return emptySet()
    val normalized = text.uppercase(Locale.ROOT)
    return monetaryUnit.findAll(normalized).filter { token ->
        // ALL、TRY 等也是 ISO 代码。英文单词只在金额相邻时充当币种。
        token.value !in setOf("ALL","TRY","TOP","PEN","CUP","MAD","BAM","GEL","BOB","ANG","SOS","COP","RUB") ||
            normalized.take(token.range.first).trimEnd().lastOrNull()?.isDigit() == true ||
            normalized.drop(token.range.last + 1).trimStart().firstOrNull()?.isDigit() == true
    }.map { currencyNames[it.value] ?: it.value }.toSet()
}

internal fun String.statesYuan(number: String): Boolean {
    val wanted = number.toBigDecimalOrNull() ?: return false
    return Regex("""(?i)(?:人民币|CNY|RMB)\s*(\d+(?:\.\d+)?)|(?<![\d.])(\d+(?:\.\d+)?)\s*(?:人民币|CNY|RMB|元)""")
        .findAll(this).any { match ->
            val raw = match.groupValues.drop(1).first { it.isNotEmpty() }
            raw.length <= 36 && raw.toBigDecimal().compareTo(wanted) == 0
        }
}

/** 同一段话可能同时报原价、实际扣款和汇率，数字相同不能证明单位相同。 */
internal fun String.foreignAmountUnits(number: String): Set<String> {
    val wanted = number.toBigDecimalOrNull() ?: return emptySet()
    val text = uppercase(Locale.ROOT)
    val decimals = Regex("""\d+(?:\.\d+)?""")
    val result = mutableSetOf<String>()
    for (token in monetaryUnit.findAll(text)) {
        val after = text.substring(token.range.last+1).trimStart()
        val before = text.substring(0,token.range.first).trimEnd()
        val suffix = decimals.matchAt(after,0)?.value
        val prefix = Regex("""\d+(?:\.\d+)?$""").find(before)?.value
        if (listOfNotNull(prefix,suffix).any { it.length<=36 && it.toBigDecimal().compareTo(wanted)==0 })
            result += currencyNames[token.value] ?: token.value
    }
    return result
}

internal fun String.containsDecimal(number: String): Boolean {
    val value = number.toBigDecimalOrNull() ?: return false
    return Regex("""\d+(?:\.\d+)?""").findAll(replace(Regex("(?<=\\d)[,，](?=\\d{3}\\b)"),""))
        .any { it.value.length <= 36 && it.value.toBigDecimal().compareTo(value) == 0 }
}
