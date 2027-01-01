package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.ui.chat.ChatBlock
import cn.jkp.qingji.ui.chat.mapMessages
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.ledger.LedgerInput
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 有工具时，正文中的参数没有执行或显示权限。即使只读复核总是同意也必须先纠正协议。 */
class ProtocolLeakTest : ConversationLoopFixture() {
    private val approved = Model { _, _, available ->
        assertEquals(0, available.length())
        say("""{"result":"supported"}""")
    }

    private suspend fun correct(t: SessionTurn, leak: String, second: Completion, tool: String): SessionTurn {
        var rounds = 0
        val model = Model { _, history, available ->
            assertTrue(tool in available.functionNames())
            when (++rounds) {
                1 -> say(leak)
                2 -> {
                    assertEquals("assistant", history.getJSONObject(history.length() - 1).getString("role"))
                    assertFalse("泄漏参数不得作为先前回答进入重试", "误用字段" in history.toString())
                    assertTrue(rows(t).isEmpty())
                    assertTrue(interactions.byTurn(t.conversationId, t.id).isEmpty())
                    assertTrue(taskList().isEmpty())
                    second
                }
                else -> error("协议纠正仅一次，不能请求自动执行复核")
            }
        }
        val end = TurnLoop(turns, tools, model, writes, clock, answerReview = approved).run(t.conversationId, t.id)
        assertEquals(2, rounds)
        db.sessions.store.trimCache()
        assertFalse(messages(t).any { "误用字段" in it.content.orEmpty() || "误用字段" in it.payload.orEmpty() })
        assertTrue(taskList().isEmpty())
        return end
    }

    @Test fun bareTaskArgumentsWithOrWithoutProviderSuffixRequireARealCallAndConfirmation() = scenario {
        strict = false
        val tail = "</｜｜DSML｜｜ parameter>\n</｜｜DSML｜｜ invoke>\n</｜｜DSML｜｜ calls>"
        for (suffix in listOf("", tail)) {
            val t = input("新建待办，明天取书")
            val evidence = origins(source(t), "title", "startDate")
            val raw = task("误用字段", "startDate" to "2026-12-27", "explicit" to true, "fieldOrigins" to evidence)
            val valid = task("取书", "startDate" to "2026-12-27", "explicit" to true, "fieldOrigins" to evidence,
                "question" to "要添加这条待办吗？")
            val end = correct(t, raw.arguments + suffix, calls(valid), "propose_task")
            assertTrue(end.detachedDraft)
            assertEquals("pending", card(t).decisionStatus)
            assertEquals("placed", rows(t).single().status)
            assertEquals("取书", fields(t).getString("title"))
            assertEquals(valid.id, messages(t).single { it.role == "tool" }.toolCallId)
        }
    }

    @Test fun repeatedBarePatchLeavesTheOriginalCardAndItsRevisionIntact() = scenario {
        val first = posted(input("新建待办，取书"), task("取书"))
        val owner = card(first)
        val before = rows(first)
        val t = input("加个备注，带借书证", first.conversationId)
        val raw = patch(first, JSONObject().put("note", "误用字段"), 0,
            "fieldOrigins" to origins(source(t), "note")).arguments
        val end = correct(t, raw, say(raw), "update_proposal")
        assertFalse(end.status == "running")
        assertEquals(owner, card(first))
        assertEquals(before, rows(first))
        assertTrue(interactions.byTurn(t.conversationId, t.id).isEmpty())
        assertTrue(rows(t).isEmpty())
        assertFalse(messages(t).any { it.role == "tool" })
    }

    @Test fun messageEnvelopeIsCorrectedBeforePersistenceAndNeverReplayed() = scenario {
        val t = input("你好")
        val leak = """{"kind":"message","text":"误用字段"}"""
        val end = correct(t,leak,say("你好！"),"query_ledger")
        assertEquals("你好！",messages(end).single { it.role=="assistant" }.content)
        val follow = input("统计图呢",t.conversationId)
        val chart = """{"text":"误用字段，一图看本月、上月收支。","kind":"message"}"""
        val failed = correct(follow,chart,say(chart),"query_ledger")
        assertEquals("terminal",failed.status)
        assertFalse(failed.lastError.isNullOrBlank())
        assertFalse(messages(failed).any { it.role=="assistant" })
    }

    @Test fun echoedLedgerResultGetsOneCorrectionWithoutRepeatingTheRead() = scenario {
        val food = categories().first { it.name == "餐饮" }.id
        ledger.save(null, LedgerInput("expense", false, "25", food, "餐费", now))
        for (repeatLeak in listOf(false, true)) {
            val t = input("今天总共支出了多少？")
            var steps = 0
            var raw = ""
            val model = Model { _, history, _ ->
                when (++steps) {
                    1 -> calls(call("query_ledger", "start" to "2026-12-26", "end" to "2026-12-26",
                        "want" to "total", "type" to "expense"))
                    2 -> {
                        val result = lastResult(history)
                        assertEquals(2500L, result.getLong("expense_fen"))
                        raw = result.toString()
                        say(raw)
                    }
                    3 -> say(if (repeatLeak) raw else "今天支出 25 元。")
                    else -> error("格式纠正只能进行一次")
                }
            }
            val end = TurnLoop(turns, tools, model, writes, clock, answerReview = approved).run(t.conversationId, t.id)
            assertEquals(3, steps)
            db.sessions.store.trimCache()
            val stored = messages(t)
            assertEquals(1, stored.count { it.role == "tool" })
            assertFalse(stored.any { it.role == "assistant" && "expense_fen" in it.content.orEmpty() })
            assertEquals(repeatLeak, end.lastError != null)
            if (!repeatLeak) assertEquals("今天支出 25 元。", stored.last().content)
        }
    }

    @Test fun oldAssistantWrapperIsReadAsTextOnlyForDisplayAndHistory() = scenario {
        val original = """{"kind":"message","text":"历史你好"}"""
        val t = input(original)
        turns.checkpoint(t,"terminal",listOf(assistant(original)))
        val rows = messages(t)
        val chat = mapMessages(rows,emptyList(),emptyMap())
        assertEquals(original,chat.first().content)
        assertEquals("历史你好",(chat.last().blocks.single() as ChatBlock.Text).text)
        val next = input("继续",t.conversationId)
        respond(next,say("好")) { _,history,_ ->
            val items = metadata(history).getJSONArray("history")
            assertEquals(original,items.getJSONObject(0).getString("text"))
            assertEquals("历史你好",items.getJSONObject(1).getString("text"))
        }
        assertEquals(original,messages(t).last().content)
    }

    @Test fun explicitCodeIsNotAnAssistantEnvelope() {
        val wrapper = """{"kind":"message","text":"示例"}"""
        fun render(style: String) = calls(ToolCall("r","render_message",
            """{"version":1,"blocks":[{"type":"text","style":"$style","parts":[{"text":${JSONObject.quote(wrapper)}}]}]}"""))
        assertTrue(render("body").exposesProtocol())
        assertFalse(render("code").exposesProtocol())
        assertTrue(say("""{"version":1,"blocks":[]}""").exposesProtocol())
        assertTrue(say("""{"kind":"conversation_context","history":[]}""").exposesProtocol())
    }

    @Test fun explanatoryTextAndOrdinaryJsonAreStillDisplayable() = scenario {
        for (body in listOf("字段 fieldOrigins 用于记录来源。", """{"月份":"三月","数据":[3,5,8]}""",
            """```json
{"kind":"message","text":"示例"}
```""")) {
            val t = input("请举个例子")
            var rounds = 0
            val model = Model { _, _, _ -> assertEquals(1, ++rounds); say(body) }
            val end = TurnLoop(turns, tools, model, writes, clock, answerReview = approved).run(t.conversationId, t.id)
            assertEquals("terminal", end.status)
            assertEquals(body, messages(t).single { it.role == "assistant" }.content)
            assertTrue(interactions.byTurn(t.conversationId, t.id).isEmpty())
            assertTrue(rows(t).isEmpty())
        }
    }
}
