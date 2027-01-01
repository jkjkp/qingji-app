package cn.jkp.qingji.agent.tools

import org.json.JSONObject
import org.junit.Test

class ExchangeToolTest {
    @Test(expected = IllegalArgumentException::class)
    fun foreignNoteCannotBeUsedToRelabelDollarsAsYuan() {
        val entry = writeTools().single { it.label == "propose_entry" }
        entry.validate(JSONObject().put("amount","68.8").put("note","68.8美元")
            .put("category","订阅").put("type","expense"))
    }
}
