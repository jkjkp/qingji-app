package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.domain.ledger.suggestedYuan
import org.junit.Assert.*
import org.junit.Test

class IndependentCardsRulesTest {
    @Test fun suggestionsNeverRoundIntoAnInvalidAmount() {
        assertEquals("58.64",suggestedYuan("58.642"))
        assertEquals("58.65",suggestedYuan("58.645"))
        assertEquals("0.01",suggestedYuan("0.005"))
        for (bad in listOf("0.001","-1.999","58.64","92233720368547758.075","1e9","1".repeat(300)))
            assertNull(suggestedYuan(bad))
    }

    @Test fun rejectedArgumentsAreNotReadFailures() {
        for ((code,label) in mapOf("invalid_amount" to "小数","stale_target" to "重新核对",
            "invalid_arguments" to "参数","read_failed" to "查询未成功")) {
            val progress = TurnProgress(listOf(rejected(code,"x").toString()))
            assertTrue(label in progress.pause(false,emptyList()))
            assertTrue("时间" in progress.pause(true,emptyList()))
        }
    }
}
