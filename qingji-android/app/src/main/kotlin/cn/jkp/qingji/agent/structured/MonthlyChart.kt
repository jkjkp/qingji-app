package cn.jkp.qingji.agent.structured

import cn.jkp.qingji.domain.structured.CatalogCell
import cn.jkp.qingji.domain.structured.CatalogView
import cn.jkp.qingji.domain.structured.ChartStyle
import cn.jkp.qingji.domain.structured.MAX_VIEW_ROWS
import cn.jkp.qingji.domain.structured.ViewKind
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeParseException
import org.json.JSONObject

/** 月初至指定日期的全口径收支。分页只影响明细，工具返回的总额始终覆盖完整查询。 */
internal fun JSONObject.ledgerPeriod(): String? {
    if (has("error") || optString("coverage") !in setOf("", "complete", "summary", "page")) return null
    if (opt("income_fen") !is Number || opt("expense_fen") !is Number || opt("count") !is Number) return null
    val query = optJSONObject("query") ?: return null
    val allowed = setOf("start", "end", "want", "type", "refund_only", "sort", "chart")
    if (query.keys().asSequence().any { it !in allowed } || query.optString("want","total") != "total" ||
        !query.optString("type","all").equals("all",ignoreCase = true) || query.optBoolean("refund_only")) return null
    val end = try { LocalDate.parse(query.optString("end")) } catch (_: DateTimeParseException) { return null }
    val month = YearMonth.from(end)
    if (query.optString("start") != month.atDay(1).toString()) return null
    return if (end == month.atEndOfMonth()) month.toString() else "$month（截至$end）"
}

internal fun Map<String, JSONObject>.monthlyChart(): CatalogView? {
    if (values.none { it.optLong("count") > 0 }) return null
    val requested = values.firstNotNullOfOrNull { it.optJSONObject("query")?.opt("chart") as? String }
    val grouped = requested == "grouped" || size > 1 && requested != "bar"
    if (size > MAX_VIEW_ROWS / (if (grouped) 1 else 2)) return null
    val rows = if (grouped) entries.map { (period, result) ->
        listOf(CatalogCell.Text(period), CatalogCell.Amount(result.getLong("expense_fen")),
            CatalogCell.Amount(result.getLong("income_fen")))
    } else entries.flatMap { (period, result) ->
        val prefix = if (size == 1) "" else "$period "
        listOf(
            listOf(CatalogCell.Text(prefix + "收入"), CatalogCell.Amount(result.getLong("income_fen"))),
            listOf(CatalogCell.Text(prefix + "支出"), CatalogCell.Amount(result.getLong("expense_fen"))),
        )
    }
    return CatalogView(
        alias = "cash_flow",
        label = if (size == 1) keys.single() + " 收支" else "各月收支对比",
        allows = setOf(ViewKind.Chart, ViewKind.Table),
        columns = if (grouped) listOf("name", "expense", "income") else listOf("name", "amount"),
        styles = setOf(if (grouped) ChartStyle.Grouped else ChartStyle.Bar),
        rows = rows,
        labels = if (grouped) mapOf("name" to "月份", "expense" to "支出", "income" to "收入")
            else mapOf("name" to "项目", "amount" to "金额"),
        formats = if (grouped) mapOf("expense" to "fen", "income" to "fen") else mapOf("amount" to "fen"),
    )
}
