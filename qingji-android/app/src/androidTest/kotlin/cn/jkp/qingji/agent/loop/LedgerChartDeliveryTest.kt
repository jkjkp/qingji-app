package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.structured.RenderOutcome
import cn.jkp.qingji.agent.structured.StructuredTurnSupport
import cn.jkp.qingji.agent.structured.StructuredSnapshots
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.domain.structured.ChartStyle
import cn.jkp.qingji.domain.structured.chartPoints
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LedgerChartDeliveryTest : ConversationLoopFixture() {
    private suspend fun expense(date: String, amount: String) {
        val food = categories().first { it.name == "餐饮" }.id
        ledger.save(null, LedgerInput("expense", false, amount, food, "晚饭", millis(date + "T17:00")))
    }

    private fun total(month: String, last: String) = call("query_ledger",
        "start" to "$month-01", "end" to "$month-$last", "want" to "total")

    private fun chart(style: String = "bar") = calls(ToolCall("r1","render_message",
        """{"version":1,"blocks":[{"type":"chart","source":"cash_flow","style":"$style"}]}"""))

    @Test fun followUpUsesOnlyPriorScopeAndReviewSeesTheChartActuallyDelivered() = scenario {
        expense("2026-12-02", "25.35")
        val first = input("2026年12月收支")
        respond(first, calls(total("2026-12","31")), say("这段时间有一笔支出。"))
        expense("2026-12-03", "0.01")
        val turn = input("统计图呢",first.conversationId)
        var steps = 0
        var checks = 0
        val unfulfilled = "现在补上，一图看本月、上月收支。"
        val model = Model { _,history,_ ->
            when (steps++) {
                0 -> {
                    val facts = metadata(history).getJSONArray("history").toString()
                    assertTrue(facts.contains("\"ledgerPeriod\":\"2026-12\""))
                    assertFalse(facts.contains("2535") || facts.contains("expense_fen") || facts.contains("晚饭"))
                    calls(total("2026-12","31"))
                }
                1 -> say(unfulfilled)
                2 -> chart()
                else -> error("不应追加请求")
            }
        }
        val verifier = Model { _,history,_ ->
            val payload = JSONObject(history.getJSONObject(1).getString("content"))
            val charts = payload.getJSONArray("charts")
            if (checks++ == 0) {
                assertEquals(unfulfilled,payload.getString("answer"))
                assertEquals(0,charts.length())
                say("""{"result":"unsupported"}""")
            } else {
                assertEquals(1,charts.length())
                assertTrue(charts.getString(0).contains("2026-12"))
                say("""{"result":"supported"}""")
            }
        }
        TurnLoop(turns,tools,model,writes,clock,answerReview=verifier).run(turn.conversationId,turn.id)
        assertEquals(2,checks)
        assertTrue(messages(turn).none { it.content == unfulfilled })
        val snapshot = StructuredSnapshots.parse(messages(turn).single { it.kind=="display" }.payload)!!
        val points = chartPoints(snapshot.catalog!!.views.getValue("cash_flow"),ChartStyle.Bar)!!
        assertEquals(listOf(0L,2536L),points.map { it.value })
        assertTrue(rows(turn).isEmpty())
    }

    @Test fun requestedComparisonPreservesBothMonthsAcrossSnapshotReload() = scenario {
        expense("2026-11-19","47.20")
        expense("2026-12-19","19.19")
        val turn = input("11月和12月收支对比图")
        respond(turn,calls(total("2026-12","31"),total("2026-11","30")),chart("grouped"))
        db.sessions.store.trimCache()
        val snapshot = StructuredSnapshots.parse(messages(turn).single { it.kind=="display" }.payload)!!
        val points = chartPoints(snapshot.catalog!!.views.getValue("cash_flow"),ChartStyle.Grouped)!!
        assertEquals(listOf(4720L,1919L),points.map { it.value })
        assertEquals(listOf(0L,0L),points.map { it.income })
        assertEquals(listOf("2026-11","2026-12"),points.map { it.label })
    }

    @Test fun emptyMonthAndTwoUnsupportedPromisesLeaveNoAnswerOrWrite() = scenario {
        val turn = input("12月收支图")
        var steps = 0
        var checks = 0
        val model = Model { _,_,available ->
            if (steps++ == 0) calls(total("2026-12","31")) else {
                assertFalse(available.toString().contains("cash_flow"))
                say("图已展示。")
            }
        }
        val verifier = Model { _,history,_ ->
            val payload = JSONObject(history.getJSONObject(1).getString("content"))
            assertEquals(0,payload.getJSONArray("charts").length())
            checks++
            say("""{"result":"unsupported"}""")
        }
        val end = TurnLoop(turns,tools,model,writes,clock,answerReview=verifier).run(turn.conversationId,turn.id)
        assertEquals("waiting_user",end.status)
        assertEquals(2,checks)
        assertEquals(3,steps)
        assertFalse(messages(turn).any { it.kind=="display" || it.content=="图已展示。" })
        assertTrue(rows(turn).isEmpty())
    }

    @Test fun defaultCategoryChartIsCountedOnlyWhenItWillRemainVisible() = scenario {
        expense("2026-12-08","8.00")
        val turn = input("12月分类支出")
        val query = call("query_ledger","start" to "2026-12-01","end" to "2026-12-31","want" to "category_share")
        respond(turn,calls(query),say("见分类图。")) { index,history,_ ->
            if (index == 1) {
                val catalog = StructuredTurnSupport.catalog(history)
                assertEquals(listOf("分类净支出"),say("见分类图。").reviewText(history,null,catalog)!!.charts)
                val text = calls(ToolCall("t","render_message",
                    """{"version":1,"blocks":[{"type":"heading","level":2,"title":"摘要"}]}"""))
                val display = text.presentation(catalog)
                assertTrue(display is RenderOutcome.Ready)
                assertTrue(text.reviewText(history,display,catalog)!!.charts.isEmpty())
            }
        }
    }
}
