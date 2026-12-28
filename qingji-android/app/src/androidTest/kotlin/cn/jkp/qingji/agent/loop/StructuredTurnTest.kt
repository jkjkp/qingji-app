package cn.jkp.qingji.agent.loop

import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.jkp.qingji.agent.structured.DisplayBlock
import cn.jkp.qingji.agent.structured.ModelBlock
import cn.jkp.qingji.agent.structured.StructuredSnapshots
import cn.jkp.qingji.agent.structured.TextStyle
import cn.jkp.qingji.domain.structured.ViewKind
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.ui.chat.ChatBlock
import cn.jkp.qingji.ui.chat.mapMessages
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** R8：回合内查询结果生成目录、render_message 收尾，以及与业务工具混用的边界（T17）。 */
@RunWith(AndroidJUnit4::class)
class StructuredTurnTest : StructuredTurnFixture() {
    @Test fun t17QueriesThenDisplayBindsRealValues() = runBlocking {
        val engine = start()
        val model = Model { _, _, _ ->
            when (engine.turn().roundCount) {
                0 -> Completion.Success("", listOf(
                    ToolCall("q1", "query_ledger",
                        """{"start":"$today","end":"$today","want":"category_share"}"""),
                    ToolCall("q2", "query_tasks", "{}"),
                ), "tool_calls")
                else -> Completion.Success("", listOf(ToolCall("r1", "render_message", DISPLAY)), "tool_calls")
            }
        }
        val row = engine.run(model)
        assertEquals("terminal", row.status)
        assertEquals(1, displays.size)
        val catalog = requireNotNull(catalogs.single())
        assertEquals("支出 ¥100.00，收入 ¥0.00，共 2 笔。", catalog.values["summary"])
        assertEquals("最大一笔支出是「早餐」（餐饮），金额 ¥75.00。", catalog.values["top_expense"])
        assertEquals("支出前2：1. 早餐 ¥75.00；2. 地铁 ¥25.00。", catalog.values["top3_expenses"])
        assertEquals(
            listOf(7500L, 2500L),
            catalog.views.getValue("top_expenses").rows.map { (it[2] as cn.jkp.qingji.domain.structured.CatalogCell.Amount).fen },
        )
        assertEquals(
            listOf(7500L, 2500L),
            catalog.views.getValue("categories").rows.map { (it[1] as cn.jkp.qingji.domain.structured.CatalogCell.Amount).fen },
        )
        val blocks = displays.single().blocks.mapNotNull { (it as? DisplayBlock.Model)?.block }
        assertEquals(
            listOf(ModelBlock.Text::class, ModelBlock.Metric::class, ModelBlock.ViewTable::class),
            blocks.map { it::class },
        )
        assertEquals(2, (blocks[2] as ModelBlock.ViewTable).columns.size)
        // 回答不再列出明细记录，只保留指标、表格与文字，避免重复铺开。
        assertTrue("目录不再提供记录列表", catalog.viewsFor(ViewKind.RecordList).isEmpty())

        // 工具调用与结果按顺序配对，展示回执在最后，不再多跑一轮。
        val rows = engine.messages()
        val calls = rows.filter { it.role == "assistant" }.flatMap { row ->
            runCatching { JSONObject(row.payload ?: "{}").getJSONArray("tool_calls") }.getOrNull()?.let { array ->
                (0 until array.length()).map { array.getJSONObject(it).getString("id") }
            }.orEmpty()
        }
        val results = rows.filter { it.role == "tool" }.mapNotNull { it.toolCallId }
        assertEquals(listOf("q1", "q2", "r1"), calls)
        assertEquals(listOf("q1", "q2", "r1"), results)
        val receipt = rows.last { it.role == "tool" }
        assertTrue(receipt.payload!!.contains("displayed"))
        assertEquals(0, rows.count { it.role == "tool" && it.payload.orEmpty().contains("error") })
    }

    @Test fun t17MixedDisplayAndBusinessCallsAreRejectedWithoutWrites() = runBlocking {
        val engine = start()
        val model = Model { _, _, _ ->
            Completion.Success("", listOf(
                ToolCall("b1", "propose_entry", """{"type":"expense","amount":"35","category":"餐饮"}"""),
                ToolCall("r1", "render_message", DISPLAY),
            ), "tool_calls")
        }
        val row = engine.run(model)
        assertEquals("terminal", row.status)
        assertTrue(displays.isEmpty())
        assertTrue("混用时不执行任何业务工具", ledger.observeEntries(0, Long.MAX_VALUE).first().size == 2)
        assertTrue(interactions.pending(engine.cid()).isEmpty())
        val results = engine.messages().filter { it.role == "tool" }
        assertEquals(2, results.size)
        assertTrue(results.all { it.payload.orEmpty().contains("error") })
    }

    @Test fun t17BusinessBlocksWithoutCatalogAreRejected() = runBlocking {
        val engine = start()
        val row = engine.run(Model { _, _, _ ->
            Completion.Success("", listOf(ToolCall("r1", "render_message", DISPLAY)), "tool_calls")
        })
        assertEquals("terminal", row.status)
        assertTrue(displays.isEmpty())
        // 单展示调用校验失败会回填错误回执重试一次，两次都拒绝才是终态。
        val results = engine.messages().filter { it.role == "tool" }
        assertEquals(2, results.size)
        assertTrue(results.all { it.payload.orEmpty().contains("error") })
        assertNotNull(row.lastError)
        assertFalse(row.lastError!!.contains("render_message"))
    }

    /** 模型把完整块对象塞进 parts 且漏括号导致参数不是合法 JSON：回填错误后重试一次即正常展示。 */
    @Test fun displayDecodeFailureRetriesOnceThenRenders() = runBlocking {
        val turn = repo.start("这个放进娱乐，合适吗", "test", "https://example.invalid", params)
        val engine = AgentTurnEngine(turn.conversationId, turn.id)
        var attempts = 0
        val row = engine.run(Model { _, _, _ ->
            if (attempts++ == 0) Completion.Success("", listOf(ToolCall("r1", "render_message", MALFORMED)), "tool_calls")
            else Completion.Success("", listOf(ToolCall("r2", "render_message", PLAIN)), "tool_calls")
        })
        assertEquals("terminal", row.status)
        assertNull(row.lastError)
        assertEquals(1, displays.size)
        assertEquals(2, row.roundCount)
        val results = engine.messages().filter { it.role == "tool" }
        assertEquals(2, results.size)
        assertTrue(results.first().payload.orEmpty().contains("error"))
        assertTrue(results.last().payload.orEmpty().contains("displayed"))
    }

    @Test fun displayDecodeFailureTwiceEndsWithError() = runBlocking {
        val turn = repo.start("这个放进娱乐，合适吗", "test", "https://example.invalid", params)
        val engine = AgentTurnEngine(turn.conversationId, turn.id)
        val row = engine.run(Model { _, _, _ ->
            Completion.Success("", listOf(ToolCall("r1", "render_message", MALFORMED)), "tool_calls")
        })
        assertEquals("terminal", row.status)
        assertEquals("回答未完整生成，请重试", row.lastError)
        assertTrue(displays.isEmpty())
        assertTrue(engine.messages().none { it.kind == "display" })
        assertEquals(2, engine.messages().count { it.role == "tool" })
    }

    /** 没有工具结果的普通解释也走展示工具：只允许自由文字与静态块，代码块按整体渲染。 */
    @Test fun t25PlainDisplayWithoutCatalogRendersCode() = runBlocking {
        val turn = repo.start("用 C 写一个快速排序", "test", "https://example.invalid", params)
        val engine = AgentTurnEngine(turn.conversationId, turn.id)
        val row = engine.run(Model { _, _, _ ->
            Completion.Success("", listOf(ToolCall("r1", "render_message", PLAIN)), "tool_calls")
        })
        assertEquals("terminal", row.status)
        assertNull(row.lastError)
        assertEquals(1, displays.size)
        assertNull("无目录回合不生成数据目录", catalogs.single())
        val blocks = displays.single().blocks.mapNotNull { (it as? DisplayBlock.Model)?.block }
        assertEquals(listOf(ModelBlock.Text::class, ModelBlock.Text::class, ModelBlock.BulletList::class),
            blocks.map { it::class })
        assertEquals(TextStyle.Code, (blocks[1] as ModelBlock.Text).style)

        val display = engine.messages().single { it.kind == "display" }
        val snapshot = requireNotNull(StructuredSnapshots.parse(display.payload))
        assertNull(snapshot.catalog)
        val mapped = mapMessages(
            repo.messages(engine.cid()).first(),
            interactions.observeConversation(engine.cid()).first(),
            emptyMap(),
        )
        val structured = mapped.flatMap { entry -> entry.blocks }.filterIsInstance<ChatBlock.Structured>().single()
        assertNull(structured.catalog)
        assertEquals(TextStyle.Code, (structured.blocks[1] as ModelBlock.Text).style)
    }

    /** 写操作成功后清空写前只读查询生成的过期目录，写后新查的结果仍正常生成目录。 */
    @Test fun catalogDropsStalePreWriteViewsAfterDoneReceipt() {
        val beforeWrite = JSONArray()
            .put(JSONObject().put("role", "tool").put("content",
                """{"items":[{"kind":"TODO","id":1,"title":"买猫粮","section":"明天","due":"2026-12-15"}]}"""))
            .put(JSONObject().put("role", "tool").put("content", """{"status":"done","id":1}"""))
        assertNull(cn.jkp.qingji.agent.structured.StructuredTurnSupport.catalog(beforeWrite))

        beforeWrite.put(JSONObject().put("role", "tool").put("content",
            """{"items":[{"kind":"TODO","id":1,"title":"买猫粮","section":"本周","due":"2026-12-16"}]}"""))
        val refreshed = requireNotNull(cn.jkp.qingji.agent.structured.StructuredTurnSupport.catalog(beforeWrite))
        val row = refreshed.views.getValue("tasks").rows.single()
        assertEquals("2026-12-16", (row[2] as cn.jkp.qingji.domain.structured.CatalogCell.Text).text)
    }
}
