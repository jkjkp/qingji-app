package cn.jkp.qingji.ui.chat

import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionProposal
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 界面消息视图：一条消息可以同时有文字与卡片，卡片按消息位置渲染而不是全部堆在末尾。 */
@RunWith(AndroidJUnit4::class)
class ChatMessageMapperTest {
    private fun message(id: Long, role: String, kind: String, content: String?, payload: String? = null) =
        SessionMessage(id = id, conversationId = "00000000-0000-4000-8000-000000000001", turnId = 1, seq = id, role = role, kind = kind,
            status = "complete", content = content, payload = payload, createTime = id, updateTime = id)

    private fun proposal(id: Long, message: Long, status: String) = SessionInteraction(
        id = id, conversationId = "00000000-0000-4000-8000-000000000001", turnId = 1, messageId = message, blockId = "p0", type = "proposal",
        blocking = true, decisionStatus = status, executionStatus = "none", revision = 1, batchId = "b1",
        definition = JSONObject().put("operation", "propose_entry").put("items", org.json.JSONArray().put(
            JSONObject().put("proposalId", 9).put("tool", "propose_entry").put("targetType", "entry")
                .put("summary", "新增账目"))).toString(),
        createdTime = 1, updatedTime = 1,
    )

    private fun widget(message: Long, block: String, raw: String) = SessionInteraction(
        id = 100 + message, conversationId = "00000000-0000-4000-8000-000000000001", turnId = 1, messageId = message, blockId = block, type = "choice",
        blocking = true, decisionStatus = "pending", executionStatus = "none", revision = 1,
        definition = JSONObject().put("raw", raw).toString(), createdTime = 1, updatedTime = 1,
    )

    @Test fun pagingReusesOnlyUnchangedIndependentTurns() {
        val tail = message(2, "user", "message", "后页").copy(turnId = 2)
        val first = message(1, "user", "message", "前页")
        val page = MappedChat("a", emptyList()).update(listOf(tail), emptyList(), emptyMap())
        val extended = page.update(listOf(first, tail), emptyList(), emptyMap())
        assertTrue(page.entries.single() === extended.entries.last())
        val shared = page.update(listOf(first.copy(turnId = 2), tail), emptyList(), emptyMap())
        assertFalse(page.entries.single() === shared.entries.last())
        assertEquals(listOf(1L, 2L), shared.entries.map { it.id })
    }

    @Test fun incrementalCardAndAppendMatchCompleteMapping() {
        val row = message(1, "assistant", "message", "确认")
        val other = message(2, "user", "message", "不变").copy(turnId = 2)
        val before = MappedChat("a", emptyList()).update(listOf(row, other),
            listOf(proposal(1, 1, "pending")), emptyMap())
        val rows = listOf(row, other, other.copy(id = 3, seq = 3, turnId = 3))
        val widgets = listOf(proposal(1, 1, "confirmed"))
        val after = before.update(rows, widgets, emptyMap())
        assertEquals(mapMessages(rows, widgets, emptyMap()).forReading(rows), after.entries)
        assertTrue(before.entries[1] === after.entries[1])
        assertFalse(before.entries[0] === after.entries[0])
    }

    @Test fun assistantTextAndCardStayInOrder() {
        val rows = listOf(
            message(1, "user", "message", "昨天购物花了129"),
            message(2, "assistant", "tool_call", "我整理了这笔消费，确认一下吧。"),
        )
        val chat = mapMessages(rows, listOf(proposal(1, 2, "pending")), emptyMap())
        assertEquals(2, chat.size)
        val blocks = chat[1].blocks
        assertEquals(2, blocks.size)
        assertEquals("我整理了这笔消费，确认一下吧。", (blocks[0] as ChatBlock.Text).text)
        assertTrue(blocks[1] is ChatBlock.Proposal)
    }

    @Test fun pendingProposalRendersCardAfterText() {
        val rows = listOf(message(2, "assistant", "tool_call", "确认一下。"))
        val live = SessionProposal(id = 9, conversationId = "00000000-0000-4000-8000-000000000001", turnId = 1, requestId = "r1", tool = "propose_entry",
            targetType = "entry", payload = "{}", status = "placed", batchId = "b1", createTime = 1, updateTime = 1)
        val chat = mapMessages(rows, listOf(proposal(1, 2, "pending")), mapOf("b1" to listOf(live)))
        val blocks = chat.single().blocks
        assertEquals(2, blocks.size)
        assertTrue(blocks[0] is ChatBlock.Text)
        assertTrue(blocks[1] is ChatBlock.Proposal)
        assertEquals(1, (blocks[1] as ChatBlock.Proposal).items.size)
    }

    @Test fun interactionResponseIsUserBubbleAndNotDuplicated() {
        val rows = listOf(
            message(2, "assistant", "tool_call", "确认一下。"),
            message(3, "user", "interaction_response", "确认记账"),
        )
        val chat = mapMessages(rows, listOf(proposal(1, 2, "confirmed")), emptyMap())
        assertEquals(2, chat.size)
        assertTrue(chat[1].user)
        assertEquals("确认记账", chat[1].content)
    }

    @Test fun askUserBecomesChoiceBlockWithoutRawJson() {
        val raw = """{"type":"ask_user","question":"改哪一个？","options":[{"id":"a","label":"10:00 评审"},{"id":"b","label":"15:00 同步"}]}"""
        val rows = listOf(message(5, "assistant", "message", raw))
        val chat = mapMessages(rows, listOf(widget(5, "w0", raw)), emptyMap())
        val block = chat.single().blocks.single()
        assertTrue("问卡不再把原始 JSON 当正文", block is ChatBlock.Choice)
        assertEquals(2, (block as ChatBlock.Choice).widget.options.size)
    }

    @Test fun proseBeforeWidgetJsonIsKeptAndCardStillRenders() {
        val raw = """现有类别只有餐饮、交通、购物等，"零食"类别不存在。要记成哪一类？

{"type":"ask_user","question":"20 元记到哪个类别？","options":[{"id":"a","label":"餐饮"},{"id":"b","label":"购物"}]}"""
        val rows = listOf(message(6, "assistant", "message", raw))
        val chat = mapMessages(rows, listOf(widget(6, "w0", raw)), emptyMap())
        val blocks = chat.single().blocks
        assertEquals(2, blocks.size)
        assertTrue(blocks[0] is ChatBlock.Text)
        assertTrue("正文里的 JSON 不能当普通文字显示", (blocks[0] as ChatBlock.Text).text.startsWith("现有类别只有"))
        assertFalse((blocks[0] as ChatBlock.Text).text.contains("\"options\""))
        assertTrue(blocks[1] is ChatBlock.Choice)
        assertEquals(2, (blocks[1] as ChatBlock.Choice).widget.options.size)
    }

    @Test fun multiRecordFooterLeavesNoGapAndKeepsChart() {
        val content = JSONObject().put("items", org.json.JSONArray()
                .put(JSONObject().put("title", "午餐")).put(JSONObject().put("title", "早餐")))
            .put("refs", org.json.JSONArray()
                .put(JSONObject().put("kind", "LEDGER").put("id", 1))
                .put(JSONObject().put("kind", "LEDGER").put("id", 2)))
            .put("expense_fen", 100).toString()
        fun tool(call: String) = JSONObject().put("role", "tool").put("tool_call_id", call).put("content", content).toString()
        val rows = listOf(
            message(1, "user", "message", "看一下这个月的消费"),
            message(2, "tool", "tool_call", null, tool("c1")),
            message(3, "tool", "tool_call", null, tool("c2")),
        )
        val reading = mapMessages(rows, emptyList(), emptyMap()).forReading(rows)
        assertEquals(listOf(1L), reading.map { it.id })
        val chart = JSONObject(content).put("chart_spec", JSONObject().put("points", org.json.JSONArray()))
        val payload = JSONObject(tool("chart")).put("content", chart.toString()).toString()
        val withChart = listOf(message(4, "tool", "tool_call", null, payload))
        val kept = mapMessages(withChart, emptyList(), emptyMap()).single().blocks.single() as ChatBlock.Observation
        val data = JSONObject(JSONObject(kept.payload).getString("content"))
        assertTrue(data.has("chart_spec"))
        assertFalse(data.has("refs"))
    }

    @Test fun sameRefsInAnotherTurnStillRender() {
        val content = JSONObject().put("items", org.json.JSONArray().put(JSONObject().put("title", "午餐")))
            .put("refs", org.json.JSONArray().put(JSONObject().put("kind", "LEDGER").put("id", 1))).toString()
        fun row(id: Long, turn: Long) = SessionMessage(id = id, conversationId = "00000000-0000-4000-8000-000000000001", turnId = turn, seq = id,
            role = "tool", kind = "tool_call", status = "complete",
            payload = JSONObject().put("role", "tool").put("tool_call_id", "c$id").put("content", content).toString(),
            createTime = id, updateTime = id)
        val observations = mapMessages(listOf(row(1, 1), row(2, 2)), emptyList(), emptyMap())
            .flatMap { it.blocks }.filterIsInstance<ChatBlock.Observation>()
        assertEquals("不同回合的引用各自展示", 2, observations.size)
    }

    @Test fun toolRowRendersObservationOnly() {
        val payload = JSONObject().put("role", "tool").put("tool_call_id", "c1")
            .put("content", JSONObject().put("expense_fen", 3500).toString()).toString()
        val chat = mapMessages(listOf(message(7, "tool", "tool_call", null, payload)), emptyList(), emptyMap())
        assertTrue(chat.single().blocks.single() is ChatBlock.Observation)
    }

    @Test fun displayTurnDropsLegacyChartButKeepsRefs() {
        val content = JSONObject()
            .put("items", org.json.JSONArray().put(JSONObject().put("title", "午餐")))
            .put("refs", org.json.JSONArray().put(JSONObject().put("kind", "LEDGER").put("id", 1)))
            .put("chart_spec", JSONObject().put("type", "bar").put("label", "分类支出")
                .put("points", org.json.JSONArray().put(JSONObject().put("label", "餐饮").put("value", 3500))))
            .toString()
        val tool = JSONObject().put("role", "tool").put("tool_call_id", "c1").put("content", content).toString()
        val rows = listOf(
            message(1, "user", "message", "这个月花在哪儿了"),
            message(2, "tool", "tool_call", null, tool),
            message(3, "assistant", "display", null, """{"version":1,"arguments":"{\"version\":1,\"blocks\":[]}"}"""),
        )
        val observations = mapMessages(rows, emptyList(), emptyMap())
            .flatMap { it.blocks }.filterIsInstance<ChatBlock.Observation>()
        assertEquals(1, observations.size)
        val kept = JSONObject(JSONObject(observations.single().payload).getString("content"))
        assertFalse("已有展示快照时不再重复画旧图表", kept.has("chart_spec"))
        assertEquals(1, kept.getJSONArray("refs").length())
    }

    @Test fun readingLayoutMovesOnlyAdjacentSameTurnSourcesBehindAnswer() {
        val rows = listOf(
            message(1, "tool", "tool_call", null),
            message(2, "assistant", "tool_call", null),
            message(3, "assistant", "display", null),
        )
        val source = ChatBlock.Observation("t1", "{}")
        val answer = ChatBlock.Structured("d3", emptyList())
        val mapped = mapMessages(rows, emptyList(), emptyMap()).map {
            when (it.id) {
                1L -> it.copy(blocks = listOf(source))
                3L -> it.copy(blocks = listOf(answer))
                else -> it
            }
        }
        assertEquals(listOf(answer, source), mapped.forReading(rows).single().blocks)
        assertEquals(2, mapped.forReading(rows.map { if (it.id == 3L) it.copy(turnId = 2) else it }).size)
    }

    @Test fun proposalTurnAndUnmentionedRefHideObservation() {
        val content = JSONObject()
            .put("items", org.json.JSONArray().put(JSONObject().put("title", "参加会议")))
            .put("refs", org.json.JSONArray().put(JSONObject().put("kind", "TODO").put("id", 18)))
            .toString()
        val tool = JSONObject().put("role", "tool").put("tool_call_id", "c1").put("content", content).toString()

        // 1. 含确认卡的写操作回合隐藏写前防重查询的单条引用。
        val writeRows = listOf(
            message(1, "user", "message", "随便添加几件昨天的事儿"),
            message(2, "tool", "tool_call", null, tool),
            message(3, "assistant", "tool_call", null),
        )
        val writeObs = mapMessages(writeRows, listOf(proposal(1, 3, "confirmed")), emptyMap())
            .flatMap { it.blocks }.filterIsInstance<ChatBlock.Observation>()
        assertTrue("写操作回合不展示写前预查记录", writeObs.isEmpty())

        // 2. 纯查询回合若最终回答未提到该标题，同样隐藏；提到则保留。
        val unrelated = listOf(
            message(1, "user", "message", "看看昨天的安排"),
            message(2, "tool", "tool_call", null, tool),
            message(3, "assistant", "display", null,
                """{"version":1,"arguments":"{\"version\":1,\"blocks\":[{\"type\":\"text\",\"style\":\"body\",\"parts\":[{\"text\":\"昨天没有其他安排。\"}]}]}"}"""),
        )
        assertTrue(mapMessages(unrelated, emptyList(), emptyMap()).flatMap { it.blocks }.filterIsInstance<ChatBlock.Observation>().isEmpty())

        val mentioned = listOf(
            message(1, "user", "message", "明天会议是什么时间"),
            message(2, "tool", "tool_call", null, tool),
            message(3, "assistant", "display", null,
                """{"version":1,"arguments":"{\"version\":1,\"blocks\":[{\"type\":\"text\",\"style\":\"body\",\"parts\":[{\"text\":\"「参加会议」目前定在 19:30。\"}]}]}"}"""),
        )
        assertEquals(1, mapMessages(mentioned, emptyList(), emptyMap()).flatMap { it.blocks }.filterIsInstance<ChatBlock.Observation>().size)
    }

    @Test fun onlyVerifiedHistoricalButtonsUseTheActualSelectionCount() {
        val row = proposal(7, 1, "confirmed").copy(responseMessageId = 2,
            definition = """{"items":[{"proposalId":5,"tool":"propose_entry"},{"proposalId":6,"tool":"propose_entry"}]}""")
        val button = message(2, "user", "interaction_response", "确认添加 2 项",
            """{"source":"button","action":"CONFIRM","selected":[5]}""").copy(interactionId=7, replyToMessageId=1)
        assertEquals("确认添加 1 项", button.buttonText(row))
        assertEquals(button.content, button.copy(payload=button.payload!!.replace("button","composer")).buttonText(row))
        assertEquals(button.content, button.copy(payload=button.payload.replace("[5]","[9]")).buttonText(row))
        assertEquals(button.content, button.buttonText(row.copy(responseMessageId=null)))
        assertEquals(button.content, button.buttonText(null))
    }

    @Test fun cardUserDecisionAndReceiptRemainSeparateAcrossPages() {
        val raw=message(1,"assistant","tool_call",null)
        val card=proposal(9,1,"confirmed").copy(executionStatus="succeeded",
            definition="""{"operation":"propose_edit","items":[{"proposalId":5,"targetId":21,"targetType":"entry","tool":"propose_edit","summary":"修改账目"}]}""")
        val button=message(2,"user","interaction_response","确认修改","""{"source":"button","action":"CONFIRM"}""")
            .copy(actionKey="a",interactionId=9,replyToMessageId=1)
        val saved=message(3,"assistant","message","标题已改为「午餐」。",
            """{"sourceTurn":1,"recordType":"entry","recordLink":21}""")
        fun view(vararg records:SessionMessage): List<ChatEntry> {
            val rows=records.toList()
            return mapMessages(rows,listOf(card),emptyMap()).forReading(rows)
        }
        val result=view(raw,button,saved)
        assertEquals(listOf(raw.id,button.id,saved.id),result.map { it.id })
        assertTrue(result.first().blocks.single() is ChatBlock.Proposal)
        assertEquals("确认修改",result[1].content)
        assertTrue(result[1].user)
        assertEquals(21L,(result.last().blocks.single() as ChatBlock.Text).link?.id)
        val other=view(raw,button,saved.copy(payload=saved.payload!!.replace("21","22")))
        assertEquals(22L,(other.last().blocks.single() as ChatBlock.Text).link?.id)
        assertEquals("取消",view(raw,button.copy(content="取消",payload="""{"source":"button","action":"CANCEL"}""")).last().content)
        val window=MappedChat("a",emptyList()).update(listOf(button,saved),listOf(card),emptyMap())
        assertEquals(result,window.update(listOf(raw,button,saved),listOf(card),emptyMap()).entries)
        assertEquals(3,view(raw,button.copy(payload="""{"source":"composer","action":"CONFIRM"}"""),saved).size)
        assertEquals("确认修改",view(button,saved).first().content)
    }

    @Test fun e07AcrossPagesSameNameAndTwoKinds() {
        val answer=message(4,"assistant","message","报销")
        fun ref(id:Long,kind:String)=message(id,"tool","tool_call",null,
            JSONObject().put("content","""{"refs":[{"kind":"$kind","id":5}],"items":[{"title":"报销"}]}""").toString())
        fun items(mapped:MappedChat):Int {
            val only=mapped.entries.single().blocks.filterIsInstance<ChatBlock.Observation>().single()
            return JSONObject(JSONObject(only.payload).getString("content")).getJSONArray("refs").length()
        }
        val pending=listOf(ref(1,"TODO"),ref(2,"LEDGER"),ref(3,"TODO"))
        assertEquals(2,items(MappedChat("a",emptyList()).update(pending,emptyList(),emptyMap())))
        val part=listOf(ref(3,"TODO"),answer)
        val view=MappedChat("a",emptyList()).update(part,emptyList(),emptyMap())
        assertEquals(1,items(view))
        val next=view.update(listOf(ref(1,"TODO"),ref(2,"LEDGER"))+part,emptyList(),emptyMap())
        assertEquals(2,items(next))
    }
}
