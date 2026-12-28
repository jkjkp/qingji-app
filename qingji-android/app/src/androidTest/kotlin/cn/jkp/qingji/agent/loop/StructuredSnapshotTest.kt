package cn.jkp.qingji.agent.loop

import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.jkp.qingji.agent.structured.StructuredSnapshots
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.ui.chat.ChatBlock
import cn.jkp.qingji.ui.chat.mapMessages
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StructuredSnapshotTest : StructuredTurnFixture() {
    @Test fun t19DisplaySnapshotPersistsAndOldMessagesStayReadable() = runBlocking {
        val engine = start()
        engine.run(displayModel(engine))
        val rows = engine.messages()
        val display = rows.single { it.kind == "display" }
        val snapshot = requireNotNull(StructuredSnapshots.parse(display.payload))
        assertEquals("支出 ¥100.00，收入 ¥0.00，共 2 笔。", requireNotNull(snapshot.catalog).values["summary"])
        assertFalse("展示快照不进入模型上下文", ModelContextBuilder.included(display, requireNotNull(display.turnId)))

        // 旧 Markdown 与旧混合问卡仍按原路径渲染；展示行只出现一次，不重复登记。
        db.sessions.change(engine.cid(), cn.jkp.qingji.domain.time.SystemTimeProvider) {
        val seq = state.lastSeq + 1
        insert(SessionMessage(
            conversationId = engine.cid(), turnId = null, seq = seq, role = "assistant", kind = "message",
            status = "complete", content = "**旧回答**", createTime = 1, updateTime = 1,
        ))
        val ask = insert(SessionMessage(
            conversationId = engine.cid(), turnId = null, seq = seq + 1, role = "assistant", kind = "message",
            status = "complete", createTime = 1, updateTime = 1,
            content = """{"type":"ask_user","question":"记入哪一类？","options":[{"id":"a","label":"餐饮"},{"id":"b","label":"交通"}]}""",
        ))
        interactions.registerWidgets(this, state.messages.getValue(ask))
        }
        val mapped = mapMessages(
            repo.messages(engine.cid()).first(),
            interactions.observeConversation(engine.cid()).first(),
            emptyMap(),
        )
        assertEquals(1, mapped.count { entry -> entry.blocks.any { it is ChatBlock.Structured } })
        assertEquals(1, mapped.count { entry -> entry.blocks.any { it is ChatBlock.Text && it.text.contains("旧回答") } })
        assertEquals(1, mapped.count { entry -> entry.blocks.any { it is ChatBlock.Choice } })
    }

    @Test fun t21SnapshotIsStableAndHistoryClearKeepsBusiness() = runBlocking {
        val engine = start()
        engine.run(displayModel(engine))
        val display = engine.messages().single { it.kind == "display" }
        val before = requireNotNull(StructuredSnapshots.parse(display.payload))

        // 业务记录变化后，历史快照仍显示当时的 SQL 结果。
        val item = ledger.observeEntries(0, Long.MAX_VALUE).first().first()
        ledger.save(item.id, LedgerInput("expense", false, "999", item.categoryId, "改后", item.occurredTime))
        assertTrue(ledger.observeTotals(0, Long.MAX_VALUE).first().expense > 10_000)
        val after = requireNotNull(StructuredSnapshots.parse(display.payload))
        assertEquals(before.catalog?.toLocalJson().toString(), after.catalog?.toLocalJson().toString())

        // 清空历史只删对话，业务记录保留。
        val cid = engine.cid()
        repo.clear()
        assertTrue(repo.messages(cid).first().isEmpty())
        assertTrue(ledger.observeEntries(0, Long.MAX_VALUE).first().isNotEmpty())
    }

    @Test fun t20DisplaySnapshotIsWrittenWithTheTurnOnly() = runBlocking {
        val engine = start()
        val row = engine.run(displayModel(engine))
        val before = engine.messages().size
        // 回合已经终态，再带快照 checkpoint 必须整体失败，不能单独留下展示行。
        val failed = runCatching {
            repo.checkpoint(row, "terminal", listOf(JSONObject().put("role", "assistant").put("content", "x")),
                snapshot = JSONObject("""{"version":1}"""))
        }
        assertTrue(failed.isFailure)
        assertEquals(before, engine.messages().size)
        assertEquals(1, engine.messages().count { it.kind == "display" })
    }

    /** 历史展示快照在下一轮投影为纯文本助手回复，不带原始目录或表格明细；长列表不截断，长代码有限长保护。 */
    @Test fun historyDisplayProjectsPlainTextToNextTurnWithoutCatalogJson() = runBlocking {
        val engine = start()
        engine.run(displayModel(engine))
        val rows = engine.messages()
        val nextTurnId = engine.turn().id + 1L
        val built = ModelContextBuilder.build(rows, nextTurnId)
        val assistantEntries = (0 until built.length())
            .map { built.getJSONObject(it) }
            .filter { it.optString("role") == "assistant" }
        assertEquals(1, assistantEntries.size)
        val content = assistantEntries.single().getString("content")
        assertTrue(content.startsWith("【历史回复】"))
        assertTrue(content.contains("支出 ¥100.00，收入 ¥0.00，共 2 笔。"))
        assertFalse("不应把目录原始 JSON 带入上下文", content.contains("categories"))
        assertFalse("不应把原始分值带入上下文", content.contains("7500"))

        val listSnap = StructuredSnapshots.encode(
            """{"version":1,"blocks":[{"type":"list","ordered":true,"items":["一","二","三","四","五"]}]}""",
            null,
        )
        assertEquals("1. 一\n2. 二\n3. 三\n4. 四\n5. 五", StructuredSnapshots.plainText(listSnap))

        val longCode = "a".repeat(50)
        val codeSnap = StructuredSnapshots.encode(
            """{"version":1,"blocks":[{"type":"text","style":"code","parts":[{"text":"$longCode"}]}]}""",
            null,
        )
        assertEquals("a".repeat(20) + "\n…（代码已省略）", StructuredSnapshots.plainText(codeSnap, maxCodeChars = 20))
    }
}
