package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.data.conversation.session.SessionMessage
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 模型上下文只允许协议字段：界面上的确认与回执不能污染工具调用序列。 */
@RunWith(AndroidJUnit4::class)
class ModelContextBuilderTest {
    private fun row(id: Long, turn: Long, role: String, kind: String, payload: String) = SessionMessage(
        id = id, conversationId = "00000000-0000-4000-8000-000000000001", turnId = turn, seq = id, role = role, kind = kind,
        status = "complete", payload = payload, createTime = id, updateTime = id,
    )

    @Test fun interactionResponseNeverReachesModel() {
        val rows = listOf(
            row(1, 1, "user", "message", """{"role":"user","content":"记一笔午饭 35"}"""),
            row(2, 1, "assistant", "tool_call",
                """{"role":"assistant","content":"确认一下","tool_calls":[{"id":"c1","type":"function","function":{"name":"propose_entry","arguments":"{}"}}]}"""),
            row(3, 1, "user", "interaction_response", """{"role":"user","content":"确认记账"}"""),
            row(4, 1, "tool", "tool_call", """{"role":"tool","tool_call_id":"c1","content":"{\"ok\":true}"}"""),
        )
        val history = ModelContextBuilder.build(rows, 1)
        assertEquals(3, history.length())
        assertTrue((0 until history.length()).none { history.get(it).toString().contains("确认记账") })
        assertEquals("assistant", history.getJSONObject(1).getString("role"))
        assertEquals("tool", history.getJSONObject(2).getString("role"))
    }

    @Test fun executionResultAlsoStaysLocal() {
        val rows = listOf(row(1, 1, "assistant", "execution_result", """{"role":"assistant","content":"已保存"}"""))
        assertEquals(0, ModelContextBuilder.build(rows, 1).length())
    }

    @Test fun otherTurnsKeepOnlyConversationMessages() {
        val rows = listOf(
            row(1, 1, "user", "message", """{"role":"user","content":"上一轮"}"""),
            row(2, 1, "assistant", "tool_call", """{"role":"assistant","tool_calls":[]}"""),
            row(3, 1, "tool", "tool_call", """{"role":"tool","tool_call_id":"c1","content":"x"}"""),
            row(4, 2, "user", "message", """{"role":"user","content":"这一轮"}"""),
        )
        val history = ModelContextBuilder.build(rows, 2)
        assertEquals("上一轮只保留普通消息，工具中间态不带入", 2, history.length())
        assertEquals("这一轮", history.getJSONObject(1).getString("content"))
    }

    @Test fun sanitizeDropsUnknownFields() {
        val raw = JSONObject().put("role", "assistant").put("content", "好")
            .put("blocks", org.json.JSONArray().put("x")).put("draft", "{}")
        val clean = ModelContextBuilder.sanitize(raw)
        assertEquals(setOf("role", "content"), clean.keys().asSequence().toSet())
        assertFalse(clean.has("blocks"))
    }
}
