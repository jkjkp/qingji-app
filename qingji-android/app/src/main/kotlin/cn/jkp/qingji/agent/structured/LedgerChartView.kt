package cn.jkp.qingji.agent.structured

import cn.jkp.qingji.domain.structured.CatalogCell
import cn.jkp.qingji.domain.structured.CatalogView
import cn.jkp.qingji.domain.structured.ChartStyle
import cn.jkp.qingji.domain.structured.MAX_VIEW_ROWS
import cn.jkp.qingji.domain.structured.ViewKind
import org.json.JSONObject

/** 工具自带图表和 render_message 共用同一份目录转换，兼容旧版无 source 的记录。 */
internal fun JSONObject.chartView(): CatalogView? {
    val points = optJSONArray("points") ?: return null
    if (points.length() !in 1..MAX_VIEW_ROWS) return null
    val alias = optString("source", "categories")
    val categories = alias == "categories" || alias == "category_rank"
    val style = ChartStyle.entries.firstOrNull { it.wire == optString("type") } ?: ChartStyle.Bar
    val share = (0 until points.length()).all { points.optJSONObject(it)?.opt("share") is Number }
    val rows = (0 until points.length()).map { index ->
        val point = points.optJSONObject(index) ?: return null
        val name = point.opt("label") as? String ?: return null
        val value = point.opt("value") as? Number ?: return null
        buildList {
            add(CatalogCell.Text(name))
            add(CatalogCell.Amount(value.toLong()))
            if (share) add(CatalogCell.Amount(point.getLong("share")))
        }
    }
    return CatalogView(
        alias = alias,
        label = optString("label").ifBlank { "分类支出" },
        allows = setOf(ViewKind.Table, ViewKind.Chart),
        columns = if (share) listOf("name","amount","share") else listOf("name","amount"),
        styles = setOf(style),
        rows = rows,
        labels = mapOf("name" to if (categories) "分类" else "日期", "amount" to "金额") +
            if (share) mapOf("share" to "占比") else emptyMap(),
        formats = mapOf("amount" to "fen") + if (share) mapOf("share" to "basis_points") else emptyMap(),
    )
}
