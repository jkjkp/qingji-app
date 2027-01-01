package cn.jkp.qingji.agent.tools

import cn.jkp.qingji.data.ledger.LedgerQuery
import cn.jkp.qingji.data.ledger.LedgerRead
import cn.jkp.qingji.domain.ledger.StatsPeriod
import cn.jkp.qingji.domain.ledger.TrendGrain
import cn.jkp.qingji.domain.ledger.TrendMetric
import cn.jkp.qingji.domain.ledger.TrendRange
import cn.jkp.qingji.domain.ledger.grains
import cn.jkp.qingji.domain.ledger.trendSeries
import cn.jkp.qingji.domain.structured.ChartStyle
import cn.jkp.qingji.domain.structured.MAX_VIEW_ROWS
import java.math.RoundingMode
import java.time.ZoneId
import org.json.JSONArray
import org.json.JSONObject

/** 图型由查询含义和完整结果决定。模型只在用户指定兼容图型时覆盖默认值。 */
internal fun LedgerRead.chartSpec(query: LedgerQuery, args: JSONObject, zone: ZoneId): JSONObject? {
    val requested = args.optString("chart")
    fun spec(source: String, label: String, style: ChartStyle, rows: List<JSONObject>): JSONObject {
        require(rows.size <= MAX_VIEW_ROWS) { "图表数据过多，请缩小范围或改用更粗的时间粒度。" }
        return JSONObject().put("source", source).put("type", style.wire).put("unit", "cent")
            .put("label", label).put("points", JSONArray(rows))
    }
    fun point(name: String, value: Long) = JSONObject().put("label", name).put("value", value)
    if (points.isNotEmpty()) {
        val total = points.sumOf { it.amount }
        val canShare = total > 0 && points.all { it.amount >= 0 }
        val pie = canShare && (requested == "pie" || query.mode == "category_share" && requested != "bar")
        val name = if (query.type == "expense") "分类支出" else "分类净支出"
        return spec(if (query.mode == "category_rank") "category_rank" else "categories", name,
            if (pie) ChartStyle.Pie else ChartStyle.Bar, points.map {
                val row = point(it.name, it.amount)
                if (canShare) row.put("share", it.amount.toBigDecimal().movePointRight(4)
                    .divide(total.toBigDecimal(), 0, RoundingMode.HALF_UP).longValueExact())
                row
            })
    }
    if (samples.isEmpty()) return null
    val metric = when {
        query.mode == "balance" -> TrendMetric.NET
        query.type == "income" -> TrendMetric.INCOME
        else -> TrendMetric.EXPENSE
    }
    val period = query.period?.let { StatsPeriod(epochDate(it.first,zone), epochDate(it.second-1,zone)) }
        ?: StatsPeriod(epochDate(samples.minOf { it.occurredTime },zone), epochDate(samples.maxOf { it.occurredTime },zone))
    val grain = TrendGrain.entries.firstOrNull { it.name.equals(args.optString("grain"),ignoreCase = true) }
        ?: TrendRange.CUSTOM.grains(period.days).first()
    // 先限制跨度，避免极大日期范围在分桶时分配无界列表。
    val unit = when (grain) {
        TrendGrain.DAY -> "日" to 1
        TrendGrain.WEEK -> "周" to 7
        TrendGrain.MONTH -> "月" to 31
    }
    require(period.days <= MAX_VIEW_ROWS.toLong() * unit.second) { "图表范围过大，请缩小时间范围或换用更粗粒度。" }
    val series = trendSeries(samples,period,grain,zone)
    if (metric != TrendMetric.NET && series.buckets.none { it.value(metric) > 0 }) return null
    val style = when {
        metric == TrendMetric.NET && requested != "line" -> ChartStyle.Diverging
        requested == "bar" -> ChartStyle.Bar
        else -> ChartStyle.Line
    }
    val (source, label) = when (metric) {
        TrendMetric.NET -> "balance" to "结余"
        TrendMetric.INCOME -> "income_trend" to "收入"
        else -> "expense_trend" to "支出"
    }
    return spec(source, "每" + unit.first + label, style, series.buckets.map {
        val caption = if (it.start == it.end) it.start.toString() else "${it.start} 至 ${it.end}"
        point(caption, it.value(metric))
    })
}
