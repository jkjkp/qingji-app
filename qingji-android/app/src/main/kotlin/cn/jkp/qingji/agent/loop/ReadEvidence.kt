package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.domain.ledger.money
import org.json.JSONObject

/** 只使用本次运行中由工具产生的结果。模型、用户和旧摘要都不能传入核实凭据。 */
internal class ReadEvidence(private val tools: ToolRegistry, today: java.time.LocalDate) {
    private val range=LedgerScope(tools,today)
    private val results = linkedMapOf<String,JSONObject>()
    fun add(signature: String, raw: String) {
        if (signature.startsWith("query_") || signature.startsWith("search:")) {
            results[signature] = JSONObject(raw)
        }
    }

    var truncated = false

    /** 截断和末页不能当作全量。工具签名在本地规范化，不采信模型回传的查询范围或版本。 */
    suspend fun check(input: String, answer: String, structured: Boolean): JSONObject? {
        val text = answer.replace(Regex("""[\s*_`]+"""),"")
        val ledger = results.values.lastOrNull { it.has("expense_fen") && it.has("query") }
        val failed = results.values.any { it.has("error") }
        val partial = truncated || results.values.any {
            it.optString("coverage")!="complete" || it.has("result_handle") || it.optBoolean("truncated")
        }
        if (titleClaim.containsMatchIn(text) || titleInquiry(input)) {
            return assistant("尚未核实账目标题，请指定要检查的日期范围或全部历史。")
        }
        if (failed) return assistant("查询未成功，暂时无法核实，请重试。")
        val verify = verification.containsMatchIn(input) || completeness.containsMatchIn(text) ||
            (existence.containsMatchIn(text) && (results.isNotEmpty() || dataRequest.containsMatchIn(input)))
        val titleCheck = "标题" in text && (ledger!=null || dataRequest.containsMatchIn(input)) &&
            !text.endsWith("？") && !text.endsWith("?")
        if (titleCheck) return assistant("这轮查询没有核实标题。请说明要检查的范围。")
        if (results.isEmpty()) {
            if (verify || businessFact.containsMatchIn(text) || (dataRequest.containsMatchIn(input) &&
                !text.endsWith("？") && !text.endsWith("?")))
                return assistant("本轮没有取得核实依据，请重新指定要检查的范围。")
            return null
        }
        if (ledger!=null && (verify || scalarRequest.containsMatchIn(input)) &&
            !range.covers(input,ledger.getJSONObject("query"))) {
            return assistant("实际查询范围与要求不一致，暂时无法核实。请确认日期与筛选条件。")
        }
        val actions=results.keys.map { it.substringBefore(':') }.toSet()
        if ((verify || dataRequest.containsMatchIn(input)) && "query_overview" !in actions && "search" !in actions) {
            val missing=required.any { (domain,name) -> domain.containsMatchIn(input) && name !in actions }
            if (missing) return assistant("本次查询没有覆盖所问的记录，暂时无法核实。")
        }
        // 编辑、删除和恢复均可能发生在生成回复期间。仅同一查询最后一次的快照可以发布。
        for ((signature,before) in results) {
            val action = signature.substringBefore(':')

            val after = try {
                tools.prepare(ToolCall("verify",action,signature.substringAfter(':'))).run()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { return assistant("暂时无法复查记录，请重新查询。") }
            if (after.has("error") || !sameResult(after,before))
                return assistant("查询期间数据已变化，请重新查询。")
        }
        if (ledger==null && results.size==1 && actions.single() in setOf("query_tasks","query_ideas","search")) {
            val data=results.values.single()
            val total=data.optLong("count",-1)
            val countQuestion=genericCount.containsMatchIn(input)
            val counts=genericQuantity.findAll(text).map { it.groupValues[1].toLongOrNull() }
            if (partial && (verify || countQuestion || counts.any())) {
                val lower=data.optLong("count_at_least",0)
                val found=if (lower>0) "至少匹配 $lower 条。" else ""
                return assistant(found+"仅取得部分结果，尚未核实全部记录。")
            }
            if (total>=0 && (verify || countQuestion || counts.any { it!=total }))
                return assistant(if (total==0L) "本次查询范围内没有匹配的记录。" else "本次条件匹配 $total 条记录。")
        }
        if (verify && partial) return assistant(if (ledger!=null)
            "找到 ${ledger.getLong("count")} 笔账目，尚未核实全部明细。"
            else "已取得部分结果，尚未核实全部记录。")
        if (ledger!=null && (verify || scalarRequest.containsMatchIn(input) || !supportedNumbers(text,ledger) || ledger.getLong("count")==0L ||
                (!structured && partial && quantity.containsMatchIn(text)))) {
            val scope=ledger.getJSONObject("query")
            val range=if (scope.has("scope")) "全部历史" else "${scope.optString("start")} 至 ${scope.optString("end")}"
            return assistant("$range · 匹配 ${ledger.getLong("count")} 笔，支出 ${money(ledger.getLong("expense_fen"))} 元，" +
                "收入 ${money(ledger.getLong("income_fen"))} 元，结余 ${money(ledger.getLong("net_fen"))} 元。")
        }
        if (ledger==null && results.size==1 && results.values.single().optLong("count",-1)==0L)
            return assistant("本次查询范围内没有匹配的记录。")
        if (verify && results.size==1) {
            val data=results.values.single()
            if (data.has("count")) return assistant("本次条件匹配 ${data.getLong("count")} 条记录。")
        }
        if (verify) return assistant("已取得查询结果，但目前的依据不足以核实全部条件。")
        return null
    }

    // 重放参数按键名排序，参数回显的成员次序可能不同。数组顺序和缺失字段仍有业务意义。
    private fun sameResult(a: Any, b: Any): Boolean = when {
        a is JSONObject && b is JSONObject -> a.length()==b.length() && a.keys().asSequence().all {
            b.has(it) && sameResult(a.get(it),b.get(it))
        }
        a is org.json.JSONArray && b is org.json.JSONArray ->
            a.length()==b.length() && (0 until a.length()).all { sameResult(a.get(it),b.get(it)) }
        a is Number && b is Number -> a.toString()==b.toString()
        else -> a==b
    }

    private fun supportedNumbers(text: String,data: JSONObject): Boolean {
        if (quantity.findAll(text).any { it.groupValues[1].toLongOrNull()!=data.getLong("count") }) return false
        val fields=mapOf("支出" to "expense_fen","收入" to "income_fen","结余" to "net_fen")
        val values=fields.values.mapTo(hashSetOf()) { data.getLong(it) }
        for (match in labelledAmount.findAll(text)) {
            val field=fields.getValue(match.groupValues[1])
            val value=match.groupValues[2].replace(",","")
            if (runCatching { value.toBigDecimal().movePointRight(2).longValueExact() }.getOrNull()!=data.getLong(field))
                return false
        }
        val items=data.getJSONArray("items")
        repeat(items.length()) { values.add(items.getJSONObject(it).getLong("amount_fen")) }
        data.optJSONObject("chart_spec")?.optJSONArray("points")?.let { points ->
            repeat(points.length()) { values.add(points.getJSONObject(it).getLong("value")) }
        }
        return amount.findAll(text).all { match ->
            val raw=match.value.trim('元','¥','￥').replace(",","")
            runCatching { raw.toBigDecimal().movePointRight(2).longValueExact() in values }.getOrDefault(false)
        }
    }

    private companion object {
        val required = mapOf(Regex("账目|账单|消费|支出|收入|结余") to "query_ledger",
            Regex("待办|日程") to "query_tasks",Regex("想法|灵感") to "query_ideas")
        val existence = Regex("没(?:有|找到|查到|发现)|为空|不存在|无匹配|全部都有|一条也没")
        val genericQuantity=Regex("""(\d+)(?:条|项|个待办|个想法)""")
        val genericCount=Regex("(?:多少|有几)(?:项|条|个|待办|想法)")
        val titleClaim = Regex("都(?:已经|已)?有标题|(?:没有|未发现|没有发现|不存在|没有找到)(?:空|缺|未填).*标题|标题(?:都|全部|均|已全部).{0,6}(?:填|有|存在|完整|齐全)")
        val dataRequest = Regex("(?:查|统计|核对|核实|列出|汇总|有几|多少).*(?:账目|消费|账单|支出|收入|待办|想法)|(?:支出|收入|开销|消费|花了|待办|想法).*(?:多少|几[项笔条])")
        val completeness = Regex("逐[条笔一项]|(?:全部|都|均已).{0,12}(?:检查|核对|都有|存在|完整)|没有遗漏|都已核实|没有找到|未查到|不存在|没有任何")
        val verification = Regex("(?:核对|核实|检查).*(?:账目|记录|待办|想法|遗漏)|(?:账目|记录|待办|想法).*(?:核实|核对|有遗漏)")
        val businessFact = Regex("(查[到出]|支出|收入|消费|结余|账目|待办|想法|共计|总计).{0,12}\\d+[.\\d]*(?:元|笔|条|项)|\\d+笔账")
        val scalarRequest = Regex("总支出|总收入|总计多少|支出多少|花了多少|总共花|收入多少|结余多少|多少笔账")
        val labelledAmount = Regex("""(支出|收入|结余)(?:合计|共计|总计|总额|共|为|是|了)?[：:¥￥]*(-?\d[\d,]*(?:\.\d+)?)元""")
        val amount = Regex("""[¥￥]-?\d[\d,]*(?:\.\d+)?|-?\d[\d,]*(?:\.\d+)?元""")
        val quantity = Regex("""(\d+)笔""")
    }
}
