package cn.jkp.qingji.agent

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** 默认回合必须带 structured=true；回退只需改回该参数。 */
class AgentParamsTest {
    @Test fun defaultTurnEnablesStructuredDisplay() {
        val params = JSONObject(agentTurnParams("deepseek", 65536L, "full"))
        assertEquals(true, params.optBoolean("structured"))
        assertEquals("deepseek", params.getString("provider"))
        assertEquals(65536, params.getInt("max"))
        assertEquals("full", params.getString("support"))
    }

    @Test fun missingContextUsesDefaultLimit() {
        assertEquals(65536, JSONObject(agentTurnParams("deepseek", null, "none")).getInt("max"))
    }
}
