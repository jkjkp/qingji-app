package cn.jkp.qingji.ui.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.structured.CatalogRecord
import cn.jkp.qingji.domain.structured.CatalogView
import cn.jkp.qingji.domain.structured.ChartStyle
import cn.jkp.qingji.agent.structured.ModelBlock
import cn.jkp.qingji.agent.structured.StructuredTurnSupport
import org.json.JSONArray
import org.json.JSONObject
import cn.jkp.qingji.agent.structured.ParseResult
import cn.jkp.qingji.agent.structured.RenderCatalog
import cn.jkp.qingji.domain.structured.ViewKind
import cn.jkp.qingji.ui.theme.QingjiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** R5：目录驱动的指标、数据表、图表、记录列表与引用（T08–T10）。 */
class StructuredDataBlocksTest {
    @get:Rule val compose = createComposeRule()

    @Test fun t08MetricTableAndChartMatchCatalogSnapshot() {
        show(
            listOf(
                ModelBlock.Metric("total"),
                ModelBlock.Metric("large"),
                ModelBlock.Metric("zero"),
                ModelBlock.Metric("week"),
                ModelBlock.ViewTable("categories", listOf("name", "amount", "share")),
                ModelBlock.ViewTable("negative", listOf("name", "amount")),
                ModelBlock.Chart("categories", ChartStyle.Bar),
            ),
        )
        compose.onNodeWithText("本月支出").assertExists()
        compose.onNodeWithText("¥100.00").assertExists()
        compose.onNodeWithText("¥1,234,567.89").assertExists()
        compose.onNodeWithText("¥0.00").assertExists()
        compose.onNodeWithText("近 7 天支出").assertExists()
        compose.onAllNodesWithText("分类").assertCountEquals(2)
        compose.onAllNodesWithText("¥75.00").assertCountEquals(3)
        compose.onAllNodesWithText("75%").assertCountEquals(2)
        compose.onNodeWithText("退款").assertExists()
        compose.onNodeWithText("−¥25.00").assertExists()
        compose.onNodeWithTag("structured-chart").assertExists()
        compose.onAllNodesWithText("¥25.00").assertCountEquals(2)
        compose.onAllNodesWithText("25%").assertCountEquals(2)
    }

    @Test fun monthlyIncomeAndExpenseUseLocalValuesAndOneChart() {
        val result = """{"query":{"start":"2026-12-01","end":"2026-12-31"},"count":2,
            "income_fen":1863900,"expense_fen":740770,"net_fen":1123130}"""
        val history = JSONArray().put(JSONObject().put("role","tool").put("content",result))
        show(listOf(ModelBlock.Chart("cash_flow", ChartStyle.Bar)), catalog = StructuredTurnSupport.catalog(history)!!)
        compose.onNodeWithTag("structured-chart").assertIsDisplayed()
        for (label in listOf("2026-12 收支", "收入", "¥18,639.00", "支出", "¥7,407.70")) {
            compose.onNodeWithText(label).assertIsDisplayed()
        }
    }

    @Test fun groupedComparisonUsesLedgerLegendAndStepReadout() {
        val history = JSONArray()
        for (month in listOf("01","03")) {
            val result = """{"query":{"start":"2026-$month-01","end":"2026-$month-31"},"count":2,
                "income_fen":1000,"expense_fen":${if(month=="01") 2580 else 700},"net_fen":${if(month=="01") -1580 else 300}}"""
            history.put(JSONObject().put("role","tool").put("content",result))
        }
        show(listOf(ModelBlock.Chart("cash_flow", ChartStyle.Grouped)), catalog = StructuredTurnSupport.catalog(history)!!)
        compose.onNodeWithTag("trendChart").assertIsDisplayed()
        compose.onNodeWithText("支出 ¥25.80").assertIsDisplayed()
        compose.onNodeWithText("收入 ¥10.00").assertIsDisplayed()
        compose.onNodeWithContentDescription("下一时段").performClick()
        compose.onNodeWithText("2026-03").assertIsDisplayed()
        compose.onNodeWithText("支出 ¥7.00").assertIsDisplayed()
    }

    @Test fun balanceCrossesZeroAndCanBeInspected() {
        val catalog = catalog("""{"scope":"demo","views":{"balance":{"label":"每日结余","allows":["chart"],
            "styles":["diverging"],"columns":["name","amount"],"formats":{"amount":"fen"},
            "rows":[["2026-10-01",-2500],["2026-10-02",0],["2026-10-03",1250]]}}}""")
        show(listOf(ModelBlock.Chart("balance",ChartStyle.Diverging)), catalog = catalog)
        compose.onNodeWithText("负结余").assertExists()
        compose.onNodeWithText("结余 −¥25.00").assertExists()
        compose.onNodeWithContentDescription("下一时段").performClick()
        compose.onNodeWithText("结余 ¥0.00").assertExists()
        compose.onNodeWithContentDescription("下一时段").performClick()
        compose.onNodeWithText("结余 +¥12.50").assertExists()
    }

    @Test fun incomeTrendUsesLedgerReadoutWithEmptyDaysAndExactCents() {
        val rows = listOf(12000,0,54030,21050,6532,46850,32041).mapIndexed { i, value ->
            JSONObject().put("label","2026-12-0" + (i+1)).put("value",value)
        }
        val spec = JSONObject().put("source","income_trend").put("type","line")
            .put("label","每日收入").put("points",JSONArray(rows))
        val raw = JSONObject().put("content",JSONObject().put("chart_spec",spec).toString())
        compose.setContent { QingjiTheme(darkTheme = true) { Surface { Observation(raw.toString()) { _,_ -> } } } }
        compose.onNodeWithTag("trendChart").assertIsDisplayed()
        compose.onNodeWithText("收入 ¥540.30").assertIsDisplayed()
        compose.onNodeWithContentDescription("上一时段").performClick()
        compose.onNodeWithText("收入 ¥0.00").assertIsDisplayed()
    }

    @Test fun t09StaleAliasAndUnauthorizedColumnLeakNothing() {
        show(
            listOf(
                ModelBlock.ViewTable("categories", listOf("name", "memo")),
                ModelBlock.Reference("gone"),
            ),
        )
        compose.onNodeWithText("餐饮").assertExists()
        compose.onAllNodesWithText("memo").assertCountEquals(0)
        compose.onAllNodesWithTag("structured-reference-missing").assertCountEquals(0)
        compose.onAllNodesWithTag("structured-reference").assertCountEquals(0)
    }

    @Test fun t09TwoScopedCatalogsDoNotMixValues() {
        val other = catalog(
            """{"scope":"other","views":{"categories":{"label":"分类支出","allows":["table"],
                "columns":["name","amount"],"labels":{"name":"分类","amount":"支出"},
                "formats":{"amount":"fen"},"rows":[["咖啡",9000]]}}}""",
        )
        compose.setContent {
            QingjiTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                        StructuredMessageView(
                            listOf(ModelBlock.ViewTable("categories", listOf("name", "amount"))),
                            catalog = CATALOG,
                        )
                        StructuredMessageView(
                            listOf(ModelBlock.ViewTable("categories", listOf("name", "amount"))),
                            catalog = other,
                        )
                    }
                }
            }
        }
        compose.onNodeWithText("餐饮").assertExists()
        compose.onNodeWithText("咖啡").assertExists()
        compose.onNodeWithText("¥75.00").assertExists()
        compose.onNodeWithText("¥90.00").assertExists()
        compose.onAllNodesWithText("¥90.00").assertCountEquals(1)
    }

    @Test fun t10EmptyAndInvalidChartsFallBackSafely() {
        show(
            listOf(
                ModelBlock.Chart("empty", ChartStyle.Bar),
                ModelBlock.Chart("negative", ChartStyle.Pie),
                ModelBlock.Reference("expired"),
                ModelBlock.RecordList("no_tasks"),
            ),
        )
        compose.onNodeWithText("暂无数据").assertExists()
        // 负数饼图退回表格而不是画出错误扇形。
        compose.onAllNodesWithTag("structured-chart").assertCountEquals(0)
        compose.onNodeWithText("退款").assertExists()
        compose.onNodeWithText("引用已失效").assertExists()
        compose.onNodeWithText("暂无记录").assertExists()
    }

    @Test fun recordListAndReferenceOpenRealTargets() {
        var opened: Pair<String, Long>? = null
        show(
            listOf(
                ModelBlock.RecordList("tasks"),
                ModelBlock.Reference("entry"),
            ),
            onOpen = { kind, id -> opened = kind to id },
        )
        compose.onNodeWithText("开会").assertExists()
        compose.onNodeWithText("早餐").assertExists()
        compose.onNodeWithText("开会").performClick()
        assertEquals("TODO" to 7L, opened)
        compose.onNodeWithText("早餐").performClick()
        assertEquals("LEDGER" to 9L, opened)
    }

    @Test fun pieChartUsesProvidedSharesWithoutRecomputing() {
        show(listOf(ModelBlock.Chart("pie_only", ChartStyle.Pie)))
        compose.onNodeWithTag("structured-pie").assertExists()
        // 占比取目录的基点列，界面不重新相除。
        compose.onAllNodesWithText("60%").assertCountEquals(1)
        compose.onAllNodesWithText("40%").assertCountEquals(1)
        compose.onNodeWithText("¥60.00").assertExists()
        compose.onNodeWithText("¥40.00").assertExists()
    }

    @Test fun sameSourceChartAndTableShareOneCard() {
        show(listOf(ModelBlock.Chart("categories", ChartStyle.Bar),
            ModelBlock.ViewTable("categories", listOf("name", "amount"))))
        compose.onAllNodesWithTag("structured-data-card").assertCountEquals(1)
        compose.onAllNodesWithTag("structured-table").assertCountEquals(0)
        compose.onNodeWithText("查看表格").performClick()
        compose.onNodeWithTag("structured-table").assertExists()
        compose.onNodeWithTag("structured-copy-table").assertExists()
        compose.onNodeWithText("查看图表").performClick()
        compose.onNodeWithTag("structured-chart").assertExists()
    }

    @Test fun recordListShowsThreeThenExpandsInPlace() {
        val catalog = RenderCatalog(
            scope = "demo",
            views = mapOf(
                "entries" to CatalogView(
                    alias = "entries", label = "账目", allows = setOf(ViewKind.RecordList),
                    records = (1..10).map { CatalogRecord(it.toLong(), "LEDGER", "账目 $it", "餐饮 · ¥$it.00") },
                ),
            ),
        )
        show(listOf(ModelBlock.RecordList("entries")), catalog = catalog)
        compose.onAllNodesWithText("账目 ", substring = true).assertCountEquals(3)
        compose.onNodeWithText("展开全部 10 条").performClick()
        compose.onAllNodesWithText("账目 ", substring = true).assertCountEquals(10)
        compose.onNodeWithText("收起").performClick()
        compose.onAllNodesWithText("账目 ", substring = true).assertCountEquals(3)
    }

    private fun show(
        blocks: List<ModelBlock>,
        onOpen: ((String, Long) -> Unit)? = null,
        catalog: RenderCatalog = CATALOG,
    ) {
        compose.setContent {
            QingjiTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                        StructuredMessageView(blocks, catalog = catalog, onOpen = onOpen)
                    }
                }
            }
        }
    }

    private fun catalog(json: String): RenderCatalog = parsedCatalog(json)

    private companion object {
        private fun catalog(json: String): RenderCatalog = parsedCatalog(json)

        val CATALOG = catalog(
            """{"scope":"demo","values":{"summary":"本月支出 100 元。"},
            "views":{
              "total":{"label":"本月支出","allows":["metric"],"unit":"fen","value":10000},
              "large":{"label":"大额支出","allows":["metric"],"unit":"fen","value":123456789},
              "zero":{"label":"零支出","allows":["metric"],"unit":"fen","value":0},
              "week":{"label":"近 7 天支出","allows":["metric"],"unit":"fen","value":5000},
              "categories":{"label":"分类支出","allows":["table","chart"],"styles":["bar","pie"],
                "columns":["name","amount","share"],
                "labels":{"name":"分类","amount":"支出","share":"占比"},
                "formats":{"amount":"fen","share":"basis_points"},
                "rows":[["餐饮",7500,7500],["交通",2500,2500]]},
              "negative":{"label":"退款后","allows":["table","chart"],"styles":["pie"],
                "columns":["name","amount"],"labels":{"name":"分类","amount":"金额"},
                "formats":{"amount":"fen"},"rows":[["餐饮",7500],["退款",-2500]]},
              "empty":{"label":"空图","allows":["chart"],"styles":["bar"],
                "columns":["name","amount"],"formats":{"amount":"fen"},"rows":[]},
              "pie_only":{"label":"占比","allows":["chart"],"styles":["pie"],
                "columns":["name","amount","share"],
                "labels":{"name":"项目","amount":"金额","share":"占比"},
                "formats":{"amount":"fen","share":"basis_points"},
                "rows":[["餐饮",6000,6000],["面试",4000,4000]]},
              "tasks":{"label":"今日待办","allows":["record_list"],
                "records":[{"id":7,"kind":"TODO","title":"开会","subtitle":"今天 15:00"}]},
              "entry":{"label":"单条账目","allows":["reference"],
                "records":[{"id":9,"kind":"LEDGER","title":"早餐","subtitle":"12 月 13 日 08:00"}]},
              "expired":{"label":"失效引用","allows":["reference"],"records":[]},
              "no_tasks":{"label":"没有待办","allows":["record_list"],"records":[]}
            },
            "suggestions":["对比上月同期","查看餐饮明细"]}""",
        )
    }
}

private fun parsedCatalog(json: String): RenderCatalog {
    val result = RenderCatalog.parse(json)
    check(result is ParseResult.Valid) { "目录不合法：$result" }
    return result.value
}
