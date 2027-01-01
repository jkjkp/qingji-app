package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.data.ledger.ExchangeRates
import cn.jkp.qingji.domain.ledger.ForeignMoney
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ForeignLedgerTest : ConversationLoopFixture() {
    private fun expense(vararg fields: Pair<String,Any>) = call("propose_entry","type" to "expense",
        "category" to "餐饮","title" to "订阅","currency" to "USD","originalAmount" to "68.8",*fields)

    /** 仅手动指定参数时访问固定历史报价。独立于用户设置和业务库。 */
    @Test fun optInHistoricalQuote() = scenario {
        org.junit.Assume.assumeTrue(androidx.test.platform.app.InstrumentationRegistry.getArguments()
            .getString("publicFx") == "true")
        val tool = cn.jkp.qingji.agent.tools.ExchangeRateTool(ExchangeRates(clock))
        val args = JSONObject().put("base","USD").put("date","2025-01-03").put("amount","68.80")
        tool.validate(args)
        val result = tool.execute(args)
        assertFalse(result.toString(),result.has("error"))
        assertEquals("2025-01-03",result.getString("rateDate"))
        assertTrue(result.getString("amountCny").toBigDecimal().signum()>0)
    }

    @Test fun paidAnswerSkipsOptionalDateAndUsesTheOriginalPrice() = scenario {
        val start = input("GPT订阅 68.8美元")
        val first = respond(start, calls(call("ask_user","question" to "这笔已经扣款吗？",
            "options" to org.json.JSONArray(listOf("已经扣款，记一笔账","打算订阅，记成待办")))))
        val t = interactions.questions.answer(card(first),"option_1","fixture",start.endpoint,config())
        var hits = 0
        db.exchangeRates = ExchangeRates(clock) { _,_ ->
            hits++
            """{"date":"2026-12-26","base":"USD","quote":"CNY","rate":7.15}"""
        }
        var checks = 0
        val review = Model { _, history, _ ->
            assertTrue("实际扣款" in history.getJSONObject(0).getString("content"))
            if (++checks == 1) say("""{"result":"reconsider"}""") else say("""{"result":"supported"}""")
        }
        var attempts = 0
        val model = Model { _,_,available ->
            if (++attempts == 1) calls(call("ask_user","question" to "今天扣的吗？"))
            else {
                assertEquals(2,attempts)
                assertFalse("ask_user" in available.functionNames())
                calls(expense())
            }
        }
        val end = TurnLoop(turns,tools,model,writes,clock,answerReview=review).run(t.conversationId,t.id)
        assertTrue(end.detachedDraft)
        assertEquals(1,hits)
        assertEquals("491.92",fields(t).getString("amount"))
        assertEquals(t.createTime,fields(t).getLong("timestamp"))
        assertTrue(entries().isEmpty())
    }

    @Test fun dollarInputCannotReachYuanAutoPathOrInventRate() = scenario {
        strict = false
        val t = input("记支出 68.8 美元")
        respond(t,calls(entry("68.8","explicit" to true)),say("请补充币种。")) { i,h,_ ->
            if (i==1) assertTrue(lastResult(h).has("error"))
        }
        assertTrue(rows(t).isEmpty())
        val second = input("记订阅 68.8 美元")
        respond(second,calls(expense("exchangeRate" to "7.2")),say("请补充实际扣款。")) { i,h,_ ->
            if (i==1) assertTrue(lastResult(h).has("error"))
        }
        assertTrue(rows(second).isEmpty())
        assertTrue(entries().isEmpty())
    }

    @Test fun answeringExpenseQuestionRetainsCurrencyEvidenceEvenIfModelOmitsIt() = scenario {
        val t = input("订阅升级 68.8 美元")
        val question = respond(t,calls(call("ask_user","question" to "已付款吗？",
            "options" to org.json.JSONArray(listOf("记支出","还没有")))))
        val answer = interactions.questions.answer(card(question),"option_1","fixture",t.endpoint,config())
        respond(answer,calls(entry("68.8")),say("需要先换算人民币。")) { i,h,_ ->
            if (i==1) assertTrue(lastResult(h).has("error"))
        }
        assertTrue(rows(answer).isEmpty())
        assertTrue(entries().isEmpty())
    }

    @Test fun automaticQuoteIsFrozenAndRequiresConfirmationThenUndo() = scenario {
        strict = false
        var hits = 0
        db.exchangeRates = ExchangeRates(clock) { code,day ->
            hits++
            assertEquals("USD",code)
            assertEquals("2026-12-25",day.toString())
            """{"date":"2026-12-24","base":"USD","quote":"CNY","rate":7.2034}"""
        }
        val t = posted(input("记昨天订阅支出 68.8 美元"),expense("occurred" to "2026-12-25T10:30","explicit" to true))
        assertEquals("495.59", fields(t).getString("amount"))
        assertTrue(card(t).definition.contains("Frankfurter"))
        assertTrue(entries().isEmpty())
        now += 7_200_000
        submitNew(t)
        assertEquals(1,hits)
        val saved = entries().single()
        assertEquals(49559L,saved.amountFen)
        assertEquals("USD 68.80",ForeignMoney.decode(saved.fxSnapshot!!).originalText)
        undo(rows(t).single())
        assertTrue(entries().isEmpty())
    }

    @Test fun firstQuoteFailureCanRetryWithoutAnotherMessage() = scenario {
        var hits = 0
        db.exchangeRates = ExchangeRates(clock) { _,_ ->
            if (++hits == 1) throw java.io.IOException("offline")
            """{"date":"2026-12-26","base":"USD","quote":"CNY","rate":7.15}"""
        }
        val t = posted(input("记订阅支出 68.8 美元"),expense())
        val first = card(t)
        assertTrue(fields(t).getBoolean("fxPending"))
        writes.revise(first,rows(t).single(),mapOf("retryRate" to "true"))
        assertEquals(2,hits)
        assertEquals(first.id,card(t).id)
        assertEquals("491.92",fields(t).getString("amount"))
        assertFalse(fields(t).has("fxPending"))
        assertTrue(entries().isEmpty())
    }

    @Test fun changingDayRepricesAndUnavailableQuoteStaysEditable() = scenario {
        var hits = 0
        db.exchangeRates = ExchangeRates(clock) { _,day ->
            hits++
            when (day?.toString()) {
                null -> """{"date":"2026-12-26","base":"USD","quote":"CNY","rate":7.15}"""
                "2026-12-25" -> """{"date":"2026-12-25","base":"USD","quote":"CNY","rate":7.2}"""
                else -> throw java.io.IOException("offline")
            }
        }
        val t = posted(input("记订阅支出 68.8 美元"),expense())
        val first = card(t)
        val row = rows(t).single()
        writes.revise(first,row,mapOf("occurred" to "2026-12-25T10:30"))
        assertEquals("495.36", fields(t).getString("amount"))
        assertEquals(first.id,card(t).id)
        assertEquals(first.revision+1,card(t).revision)
        writes.revise(card(t),rows(t).single(),mapOf("occurred" to "2026-12-23T10:30"))
        assertTrue(fields(t).getBoolean("fxPending"))
        assertFalse(fields(t).has("amount"))
        assertFalse(fields(t).has("exchangeRate"))
        assertTrue(card(t).definition.contains("暂未获取"))
        val blocked = runCatching { writes.resolve(t.conversationId,requireNotNull(first.batchId),setOf(row.id)) }
        assertTrue(blocked.exceptionOrNull()?.message.orEmpty(),blocked.isFailure)
        assertTrue(entries().isEmpty())
        writes.revise(card(t),rows(t).single(),mapOf("actualCny" to "498"))
        writes.revise(card(t),rows(t).single(),mapOf("originalAmount" to "68.9"))
        assertEquals(3,hits)
        assertEquals("498",fields(t).getString("actualCny"))
        assertFalse(fields(t).has("fxPending"))
        submitNew(t)
        assertEquals(49800L,entries().single().amountFen)
    }

    @Test fun explicitRateSurvivesEditAfterSaving() = scenario {
        val t = posted(input("订阅 68.8 美元，按7.15记账"),expense("exchangeRate" to "7.15"))
        submitNew(t)
        val saved = entries().single()
        val next = input("这笔订阅标题改为年度订阅",t.conversationId)
        val change = edit(saved.id, "expectedVersion" to saved.updateTime,"title" to "年度订阅",kind="entry")
        val result = respond(next,calls(call("query_ledger","scope" to "all")),calls(change))
        submitNew(result)
        assertEquals("年度订阅", entries().single().title)
        assertEquals(saved.fxSnapshot,entries().single().fxSnapshot)
        assertEquals(saved.amountFen,entries().single().amountFen)
    }

    @Test fun actualDebitRevisesOriginalCardWithoutNetwork() = scenario {
        val t = posted(input("订阅 68.8 美元，按7.15记账"),expense("exchangeRate" to "7.15"))
        assertEquals("491.92",fields(t).getString("amount"))
        val change = input("实际扣了498元",t.conversationId)
        respond(change,calls(patch(t,JSONObject().put("actualCny","498"))))
        assertEquals("498.00",fields(t).getString("amount"))
        assertFalse(fields(t).has("exchangeRate"))
        submitNew(t)
        val row = entries().single()
        assertEquals(49800L,row.amountFen)
        assertEquals("actual",ForeignMoney.decode(row.fxSnapshot!!).provider)
    }
}
