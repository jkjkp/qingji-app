package cn.jkp.qingji.agent.tools

import cn.jkp.qingji.data.ledger.ExchangeRates
import cn.jkp.qingji.domain.ledger.foreignCode
import cn.jkp.qingji.domain.ledger.money
import cn.jkp.qingji.domain.ledger.originalValue
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject

internal class ExchangeRateTool(private val rates: ExchangeRates) : Tool {
    override val label = "get_exchange_rate"
    override val description = "只读外币兑人民币参考汇率。base 为 ISO 代码，quote 仅 CNY，date 为 YYYY-MM-DD，默认今天。amount 原币十进制字符串，传入后返回本地折算值。"
    override val schema = JSONObject().put("type","object").put("additionalProperties",false)
        .put("required",JSONArray(listOf("base"))).put("properties",JSONObject().apply {
            for (key in listOf("base","date","amount","quote")) put(key,JSONObject().put("type","string"))
            getJSONObject("quote").put("enum",JSONArray(listOf("CNY")))
        })

    override fun validate(args: JSONObject) {
        require(args.keys().asSequence().all { it in setOf("base","quote","date","amount") && args.get(it) is String })
        val base = foreignCode(args.getString("base"))
        require(args.optString("quote","CNY") == "CNY")
        if (args.has("date")) LocalDate.parse(args.getString("date"))
        if (args.has("amount")) originalValue(base,args.getString("amount"))
    }

    override suspend fun execute(args: JSONObject): JSONObject = try {
        val day = if (args.has("date")) LocalDate.parse(args.getString("date")) else rates.today()
        val result = rates.lookup(args.getString("base"),day)
        JSONObject().put("base",result.base).put("quote","CNY").put("rate",result.rate)
            .put("rateDate",result.date.toString()).put("provider","Frankfurter").put("rateType","reference")
            .apply {
                if (args.has("amount")) {
                    val fx = result.convert(args.getString("amount"))
                    put("originalAmount",fx.original).put("amountCny",money(fx.fen))
                }
            }
    } catch (e: IllegalArgumentException) {
        JSONObject().put("error",e.message ?: "请核对金额与币种。").put("code","rate_unavailable")
    }
}
