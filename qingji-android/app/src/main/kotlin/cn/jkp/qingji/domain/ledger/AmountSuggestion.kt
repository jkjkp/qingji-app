package cn.jkp.qingji.domain.ledger

import java.math.RoundingMode

/** 只供用户点选。正式入账仍必须通过 parseAmountFen，不能在这里静默修正。 */
internal fun suggestedYuan(raw: String): String? {
    if (raw.length > 36 || !raw.matches(Regex("""[0-9]+\.[0-9]{3,}"""))) return null
    val value = raw.toBigDecimal().setScale(2,RoundingMode.HALF_UP).toPlainString()
    return runCatching { money(parseAmountFen(value)) }.getOrNull()
}
