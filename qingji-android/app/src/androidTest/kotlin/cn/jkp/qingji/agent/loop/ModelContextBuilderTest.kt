package cn.jkp.qingji.agent.loop

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/** 模型上下文只允许协议字段：界面上的确认与回执不能污染工具调用序列。 */
@RunWith(AndroidJUnit4::class)
class ModelContextBuilderTest {
    @Test fun sanitizeDropsUnknownFields() {
        val raw = JSONObject().put("role", "assistant").put("content", "好")
            .put("blocks", org.json.JSONArray().put("x")).put("draft", "{}")
        val clean = ModelContextBuilder.sanitize(raw)
        assertEquals(setOf("role", "content"), clean.keys().asSequence().toSet())
        assertFalse(clean.has("blocks"))
    }
}
