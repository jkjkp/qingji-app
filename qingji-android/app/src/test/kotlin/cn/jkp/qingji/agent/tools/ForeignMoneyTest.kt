package cn.jkp.qingji.agent.tools

import cn.jkp.qingji.data.ledger.ExchangeRates
import cn.jkp.qingji.domain.ledger.*
import cn.jkp.qingji.domain.time.TimeProvider
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ForeignMoneyTest {
    private val clock = TimeProvider { LocalDate.parse("2026-12-31").atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() }

    @Test fun decimalConversionAndValidation() {
        assertEquals(49192L,ForeignMoney("USD","68.80","manual","7.15").fen)
        assertEquals(101L,ForeignMoney("USD","1","manual","1.005").fen)
        assertEquals(48200L,ForeignMoney("JPY","10000","manual","0.0482").fen)
        assertEquals(49836L,ForeignMoney("USD","68.80","actual",actual="498.36").fen)
        for (bad in listOf("0","-1","NaN","1e8","9999999999999999999999")) {
            assertTrue(runCatching { ForeignMoney("USD","1","manual",bad) }.isFailure)
        }
        assertTrue(runCatching { ForeignMoney("JPY","1.3","manual","1") }.isFailure)
        assertTrue(runCatching { ForeignMoney("USD","68.8","manual","7.15").verify(6880) }.isFailure)
    }

    @Test fun builtInReadToolCachesAndComputesLocally() = runBlocking {
        var count = 0
        val tool = ExchangeRateTool(ExchangeRates(clock) { base,date ->
            count++
            assertEquals("USD",base)
            assertEquals("2025-01-03",date.toString())
            """{"date":"2025-01-03","base":"USD","quote":"CNY","rate":7.3013}"""
        })
        val args = JSONObject().put("base","USD").put("date","2025-01-03").put("amount","68.8")
        tool.validate(args)
        repeat(2) { assertEquals("502.33",tool.execute(args).getString("amountCny")) }
        assertEquals(1,count)
    }

    @Test fun monetaryEvidenceSeparatesCurrenciesWithoutTreatingUnrelatedWordsAsCodes() {
        assertEquals(setOf("USD","JPY"),foreignUnits("午饭 1080 日元，订阅 68.80usd"))
        assertTrue(foreignUnits("All in one 会员").isEmpty())
        assertTrue("午餐18元、订阅68.8美元".statesYuan("18.00"))
        assertFalse("午餐18元、订阅68.8美元".statesYuan("68.8"))
        assertFalse("68.8美元折合人民币".statesYuan("68.8"))
        assertEquals(setOf("USD"),"原价 68.80 USD，扣款498元".foreignAmountUnits("68.8"))
        assertTrue("原价 68.80 USD，扣款498元".foreignAmountUnits("498").isEmpty())
        val patch = JSONObject().put("currency","USD").put("originalAmount","68.80").put("amount","75")
        assertTrue(runCatching { cn.jkp.qingji.data.conversation.checkMoneySource(
            patch,setOf("amount"),"更正，是75美元") }.isFailure)
    }

    @Test fun invalidQuotesAndOutageFailClosed() = runBlocking {
        for (raw in listOf("", "{}", """{"date":"2026-12-31","base":"CNY","quote":"USD","rate":7.2}""",
            """{"date":"2027-01-01","base":"USD","quote":"CNY","rate":7.2}""")) {
            val rates = ExchangeRates(clock) { _,_ -> if (raw.isEmpty()) throw java.io.IOException() else raw }
            assertTrue(runCatching { rates.lookup("USD") }.isFailure)
            assertNull(rates.cached("USD",rates.today()))
        }
    }
}
