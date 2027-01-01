package cn.jkp.qingji.agent.structured

import cn.jkp.qingji.domain.structured.ChartStyle
import cn.jkp.qingji.domain.structured.chartPoints
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MonthlyChartTest {
    private fun total(end: String, income: Long, expense: Long) = JSONObject()
        .put("query",JSONObject().put("start",end.dropLast(2)+"01").put("end",end).put("want","total"))
        .put("count",if (income==0L && expense==0L) 0 else 2).put("income_fen",income)
        .put("expense_fen",expense).put("net_fen",income-expense)

    private fun catalog(vararg results: JSONObject) = StructuredTurnSupport.catalog(JSONArray(results.map {
        JSONObject().put("role","tool").put("content",it.toString())
    }))

    @Test fun fullMonthAndPartialMonthAreOrderedAndPagesDoNotDuplicateAmounts() {
        val dec = total("2026-12-31",1863900,740770)
        val jan = total("2027-01-05",0,0)
        val single = catalog(dec)!!.views.getValue("cash_flow")
        assertTrue(single.label.contains("2026-12"))
        assertEquals(listOf(1863900L,740770L),chartPoints(single,ChartStyle.Bar)!!.map { it.value })
        val both = catalog(jan,dec,dec)!!
        val view = both.views.getValue("cash_flow")
        assertEquals(setOf(ChartStyle.Grouped),view.styles)
        val points = chartPoints(view,ChartStyle.Grouped)!!
        assertEquals(listOf(740770L,0L),points.map { it.value })
        assertEquals(listOf(1863900L,0L),points.map { it.income })
        assertTrue(points.first().label.contains("2026-12"))
        assertTrue(points.last().label.contains("2027-01-05"))
        assertFalse(both.views.containsKey("income"))
        assertFalse(both.values.containsKey("summary"))
        assertFalse(both.promptJson().toString().contains("1863900"))
    }

    @Test fun explicitHorizontalComparisonKeepsBothAmountsAndIncompatibleStyleUsesDefault() {
        val dec = total("2026-12-31",100,50)
        val jan = total("2027-01-31",200,170)
        dec.getJSONObject("query").put("chart","bar")
        val view = catalog(dec,jan)!!.views.getValue("cash_flow")
        assertEquals(listOf(100L,50L,200L,170L),chartPoints(view, ChartStyle.Bar)!!.map { it.value })
        dec.getJSONObject("query").put("chart","pie")
        assertEquals(setOf(ChartStyle.Grouped),catalog(dec,jan)!!.views.getValue("cash_flow").styles)
    }

    @Test fun emptyFilteredAndStaleReadsCannotSupplyMonthlyTotals() {
        val dec = total("2026-12-31",100,50)
        val filtered = total("2026-12-31",100,50).apply { getJSONObject("query").put("category","交通") }
        for (result in listOf(total("2027-01-31",0,0), filtered, total("2026-12-31",0,20).put("coverage","stale"))) {
            assertNull(catalog(result)?.views?.get("cash_flow"))
        }
        assertNull(catalog(dec,JSONObject().put("status","done")))
    }
}
