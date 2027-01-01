package cn.jkp.qingji.domain.structured

import java.math.BigDecimal

/**
 * 目录快照到展示文本的纯函数。数值只来自目录中的 SQL 结果，
 * 这里不重新查询、不估算、不做汇率或增长率换算。
 */
data class DisplayColumn(val key: String, val label: String, val numeric: Boolean = false)

data class DisplayTable(val columns: List<DisplayColumn>, val rows: List<List<String>>)

data class DisplayMetric(val label: String, val valueText: String)

data class DisplayPoint(
    val label: String, val value: Long, val text: String, val shareBp: Long? = null,
    val income: Long? = null,
)

fun formatFen(fen: Long): String {
    val plain = BigDecimal.valueOf(fen, 2).abs().toPlainString()
    val split = plain.split('.')
    val grouped = split[0].reversed().chunked(3).joinToString(",").reversed()
    val body = if (split.size > 1) "$grouped.${split[1]}" else grouped
    return (if (fen < 0) "−¥" else "¥") + body
}

/** 基点转百分比：7500 → 75%，1234 → 12.34%，0 基期显示 0% 而不是报错。 */
fun formatBasisPoints(basisPoints: Long): String {
    val percent = BigDecimal.valueOf(basisPoints, 2).abs().stripTrailingZeros().toPlainString()
    return (if (basisPoints < 0) "−" else "") + percent + "%"
}

fun formatValue(value: Long, unit: String?): String = when (unit) {
    "fen" -> formatFen(value)
    "basis_points" -> formatBasisPoints(value)
    else -> value.toString()
}

fun formatCell(cell: CatalogCell, unit: String?): String = when (cell) {
    is CatalogCell.Text -> cell.text
    is CatalogCell.Amount -> formatValue(cell.fen, unit ?: "fen")
}

fun metricView(view: CatalogView): DisplayMetric? {
    if (ViewKind.Metric !in view.allows) return null
    val value = view.value ?: return null
    val unit = view.unit ?: return null
    return DisplayMetric(view.label, formatValue(value, unit))
}

/** 只展示被请求且属于视图的列；越权或过期列直接丢弃，不读取对应数据。 */
fun tableView(view: CatalogView, requested: List<String>): DisplayTable? {
    if (ViewKind.Table !in view.allows) return null
    val keys = requested.filter { it in view.columns }.distinct()
    if (keys.isEmpty()) return null
    val columns = keys.map { key ->
        val format = view.formats[key] ?: view.unit
        DisplayColumn(key, view.labels[key] ?: key, format == "fen" || format == "basis_points")
    }
    val rows = view.rows.map { row ->
        keys.mapIndexed { index, key ->
            val cell = row.getOrNull(view.columns.indexOf(key)) ?: return@mapIndexed ""
            formatCell(cell, view.formats[key] ?: view.unit)
        }
    }
    return DisplayTable(columns, rows)
}

/**
 * 图表取第一段文字作标签、第一个金额列作数值；占比只在目录提供基点列时透传，
 * 不在界面重算。饼图遇到负值或合计为零时返回 null，由界面退回表格。
 */
fun chartPoints(view: CatalogView, style: ChartStyle): List<DisplayPoint>? {
    if (ViewKind.Chart !in view.allows || style !in view.styles) return null
    if (view.rows.isEmpty()) return null
    val shareIndex = view.columns.indexOfFirst { view.formats[it] == "basis_points" }.takeIf { it >= 0 }
    val points = view.rows.map { row ->
        val label = row.filterIsInstance<CatalogCell.Text>().firstOrNull()?.text ?: return null
        if (style == ChartStyle.Grouped) {
            fun amount(key: String) = (row.getOrNull(view.columns.indexOf(key)) as? CatalogCell.Amount)?.fen
            val expense = amount("expense") ?: return null
            val income = amount("income") ?: return null
            return@map DisplayPoint(label, expense, "支出 " + formatFen(expense) + "，收入 " + formatFen(income), income = income)
        }
        val value = row.filterIsInstance<CatalogCell.Amount>().firstOrNull()?.fen ?: return null
        val share = shareIndex?.let { index -> (row.getOrNull(index) as? CatalogCell.Amount)?.fen }
        DisplayPoint(label, value, formatFen(value), share)
    }
    if (style == ChartStyle.Pie && (points.any { it.value < 0 } || points.sumOf { it.value } <= 0)) return null
    return points
}

fun recordList(view: CatalogView): List<CatalogRecord>? =
    if (ViewKind.RecordList in view.allows) view.records else null

fun referenceRecord(view: CatalogView): CatalogRecord? =
    if (ViewKind.Reference in view.allows) view.records.firstOrNull() else null
