package cn.jkp.qingji.ui.chat

import cn.jkp.qingji.data.conversation.summarize
import android.graphics.Bitmap
import cn.jkp.qingji.agent.loop.Model
import cn.jkp.qingji.agent.loop.TurnLoop
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.readTools
import cn.jkp.qingji.agent.tools.writeTools
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.data.search.SearchRepository
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.AppContainer
import cn.jkp.qingji.LocalAppContainer
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.domain.interaction.proposalSummary
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import java.io.File

/** 合成会话。截图只放到隔离应用的缓存目录。 */
class ConversationVisualTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(ctx, QingjiDatabase::class.java).build()
    private val app = AppContainer(ctx, databaseFactory = { db })
    private val repo = TurnRepository(db)
    private var cid: String? = null

    @After fun close() {
        runBlocking { cid?.let { repo.deleteSession(it) } }
        db.close()
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        File(ctx.cacheDir, "dialog-$name.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun message(role: String, text: String) = JSONObject().put("role",role).put("content",text)

    private fun show(question: String, messages: List<JSONObject>, dark: Boolean = false) {
        val id = runBlocking {
            val turn = repo.start(question,"test","https://example.invalid","{}")
            repo.checkpoint(turn,"terminal",messages)
            turn.conversationId
        }
        screen(id,dark)
    }

    private fun screen(id: String,dark: Boolean=false) {
        cid = id
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides app) {
                QingjiTheme(darkTheme = dark) {
                    Surface(Modifier.fillMaxSize()) {
                        StoredChatScreen(Modifier.fillMaxSize(), id, detailHost = { _, _ -> })
                    }
                }
            }
        }
        compose.waitUntil(6000) { compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun references() {
        val names = listOf("电费","晚饭","午饭","车票","打印")
        val records = listOf(1,2,3,4,5,1).map { n ->
            val result = JSONObject().put("refs",JSONArray().put(JSONObject().put("kind","LEDGER").put("id",n)))
                .put("items",JSONArray().put(JSONObject().put("title",names[n-1])))
            message("tool", result.toString())
        }
        show("列出最近的开销", records + message("assistant", "最近有电费、晚饭、午饭、车票和打印。"))
        compose.waitUntil(5000) { compose.onAllNodesWithText("最近有电费",substring=true).fetchSemanticsNodes().isNotEmpty() }
        shot("references")
        compose.onAllNodesWithTag("observation-ref-toggle").assertCountEquals(1)
        compose.onNodeWithText("5 条相关账目").performClick()
        compose.waitForIdle()
        names.forEach { compose.onNodeWithText(it).assertExists() }
        compose.onNodeWithText("电费").assertHasClickAction()

    }

    @Test fun reading() {
        show("查看出行计划", List(30) { message("assistant", "行程安排 ${it+1}　出发前检查车票和随身物品，提前到达车站。") }, true)
        compose.waitUntil(5000) { compose.onAllNodesWithText("行程安排 30", substring=true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(8)
        compose.onNode(hasScrollToIndexAction()).performTouchInput {
            swipeUp(startY = centerY, endY = centerY - 65f, durationMillis = 600)
        }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("回到最新").assertIsDisplayed()
        shot("reading")
    }

    @Test fun paused() {
        val id=runBlocking {
            val t=repo.start("查一查账目","test","https://example.invalid","{}")
            val tools=cn.jkp.qingji.agent.tools.ToolRegistry(cn.jkp.qingji.agent.tools.readTools(
                app.tasks,app.ledger,cn.jkp.qingji.data.search.SearchRepository(db)))
            val m=cn.jkp.qingji.agent.loop.Model { turn,_,_ ->
                val call=cn.jkp.qingji.agent.transport.ToolCall("q${turn.roundCount}","query_ledger",
                    """{"start":"2026-10-05","end":"2026-10-06"}""")
                cn.jkp.qingji.agent.transport.Completion.Success("",listOf(call),"tool_calls")
            }
            val r=cn.jkp.qingji.agent.loop.TurnLoop(repo,tools,m).run(t.conversationId,t.id)
            Assert.assertEquals("waiting_user",r.status)
            t.conversationId
        }
        screen(id)
        compose.waitUntil(6000) { compose.onAllNodesWithText("继续本轮").fetchSemanticsNodes().isNotEmpty() }
        shot("pause")
        compose.onNodeWithText("查看进度").performClick()
        compose.onNodeWithText("本轮进度").assertIsDisplayed()
        compose.onNodeWithText("关闭").performClick()
        compose.onNodeWithText("结束本轮").performClick()
        compose.waitUntil(6000) { compose.onAllNodesWithText("本次处理已结束",substring=true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("继续本轮").assertDoesNotExist()
        decision("结束本轮")
    }

    @Test fun compactedOriginal() {
        val id=runBlocking {
            val t=repo.start("检查标题","test","https://example.invalid","{}")
            repo.checkpoint(t,"terminal",List(41) { message("tool","{}") }+message("assistant","已完成本次检查。"))
            val end=repo.lastSeq(t.conversationId)
            repo.summarize(t.conversationId,end,end,"旧摘要不能代替原文")
            t.conversationId
        }
        screen(id)
        compose.waitUntil(6000) { compose.onAllNodesWithText("已完成本次检查。").fetchSemanticsNodes().isNotEmpty() }
        val original=hasText("检查标题") and hasAnyAncestor(hasScrollToIndexAction())
        compose.waitUntil(6000) { compose.onAllNodes(original).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(original).assertIsDisplayed()
        compose.onNodeWithText("已到对话起点").assertIsDisplayed()
        compose.onNodeWithContentDescription("正在加载更早消息").assertDoesNotExist()
        shot("history")
    }

    private fun waitForText(text: String) {
        compose.waitUntil("等待 $text", 9000) {
            compose.onAllNodesWithText(text,substring=true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun localReviewToPreviewEditConfirmAndUndo() {
        val ledger=app.ledger
        val (first, second, id)=runBlocking {
            val category=ledger.addCategory("出行")
            suspend fun item(note: String)=ledger.save(null,
                LedgerInput("expense",false,"12.50",category,note,1750000000039L,""))
            val first=item("车票，短途出行")
            val second=item("")
            val turn=repo.start("检查所有账目有没有缺标题","test","https://example.invalid",
                """{"localReview":{"query":{"scope":"all"}}}""")
            val tools=ToolRegistry(readTools(app.tasks,ledger,SearchRepository(db))+writeTools())
            TurnLoop(repo,tools,Model { _,_,_-> error("不应请求模型") },app.proposals,offline=true)
                .run(turn.conversationId,turn.id)
            Triple(first,second,turn.conversationId)
        }
        screen(id)
        waitForText("查看本页 2 笔缺标题账目")
        shot("review")
        compose.onNodeWithText("预览补齐").assertIsEnabled().performClick()
        // 隔离环境未配置模型。保留真实按钮产生的查询范围，以固定响应继续同一回合。
        compose.waitUntil(9000) { runBlocking { repo.latest(id).first()?.status=="waiting_user" } }
        runBlocking {
            val pending = requireNotNull(repo.latest(id).first())
            Assert.assertEquals("all",JSONObject(pending.params!!).getJSONObject("titlePreview").getString("scope"))
            val tools = ToolRegistry(readTools(app.tasks,ledger,SearchRepository(db))+writeTools())
            val calls = listOf(first to "车票",second to "").map { (key,title) ->
                val version = requireNotNull(ledger.findEntry(key)).updateTime
                ToolCall("edit-$key","propose_edit",JSONObject().put("kind","entry").put("id",key)
                    .put("expectedVersion",version).put("title",title).toString())
            }
            val model = Model { _,_,_ -> Completion.Success("",calls,"tool_calls") }
            val result = TurnLoop(repo,tools,model,app.proposals).run(id,pending.id)
            Assert.assertTrue(result.toString(), result.detachedDraft)
        }
        waitForText("确认补齐 1 笔")
        compose.onNodeWithText("待补充 1 笔",substring=true).assertExists()
        val inCard=hasAnyAncestor(hasTestTag("proposal-card"))
        compose.onNode(inCard and isOff()).performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextReplacement("地铁")
        compose.onNodeWithText("保存修改").performClick()
        waitForText("地铁")
        compose.onNodeWithText("待补充 1 笔",substring=true).assertDoesNotExist()
        compose.onNode(inCard and isOff()).performClick()
        compose.onNodeWithText("确认补齐 2 笔").performScrollTo().assertIsEnabled()
        shot("preview")
        compose.onNodeWithText("确认补齐 2 笔").performClick()
        waitForText("已补齐 2 笔")
        decision("确认补齐 2 笔")
        compose.onNodeWithText("收起明细").assertExists()
        compose.onNodeWithText("撤销").performScrollTo().performClick()
        waitForText("已撤销标题补齐")
        decision("撤销刚才的操作")
        compose.waitUntil(9000) { compose.onAllNodesWithText("有 2 笔缺标题",substring=true)
            .fetchSemanticsNodes().isNotEmpty() && runBlocking { ledger.findEntry(second)?.title.isNullOrBlank() } }
        runBlocking {
            Assert.assertEquals("车票，短途出行",ledger.findEntry(first)?.note)
            Assert.assertTrue(ledger.findEntry(first)?.title.isNullOrBlank())
            Assert.assertTrue(ledger.findEntry(second)?.title.isNullOrBlank())
        }
        waitForText("撤销前的结果")
        shot("undone")
        runBlocking {
            val users = repo.messages(id).first().filter { it.role == "user" }
            Assert.assertEquals("撤销刚才的操作", users.last().content)
            Assert.assertEquals(1, users.count { it.content == "确认补齐 2 笔" })
        }
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("收起明细"))
        compose.onNodeWithText("收起明细").performClick()
        compose.onNodeWithText("展开本批 2 笔 ›").performClick()
        compose.onNodeWithText("收起明细").assertExists()
    }

    private fun decision(text: String) {
        compose.onNode(hasTestTag("chat-user-message") and hasText(text)).assertHasNoClickAction()
    }

    @Test fun savedEntryHistory() = history(false)
    @Test fun editedEntryHistory() = history(true)

    private fun history(edit: Boolean) {
        val id = runBlocking {
            val category = app.ledger.addCategory("餐饮")
            val entry = app.ledger.save(null, LedgerInput("expense", false, "13.00", category,
                "罗妈砂锅", 1798110000000L, "晚饭 罗妈砂锅"))
            val version = requireNotNull(app.ledger.findEntry(entry)).updateTime
            val call = if (edit) ToolCall("e", "propose_edit",
                """{"kind":"entry","id":$entry,"expectedVersion":$version,"title":"晚饭"}""")
                else ToolCall("a", "propose_entry", """{"type":"expense","amount":"35","category":"餐饮","title":"午饭"}""")
            val turn = repo.start(if (edit) "把这笔账的标题改为晚饭" else "记一笔午饭 35 元", "test", "https://example.invalid", "{}")
            val tools = ToolRegistry(readTools(app.tasks,app.ledger,SearchRepository(db)) + writeTools())
            val steps = buildList {
                if (edit) add(ToolCall("q","query_ledger","""{"scope":"all"}"""))
                add(call)
            }.iterator()
            val model = Model { _,_,_ -> Completion.Success("", listOf(steps.next()), "tool_calls") }
            val cid = turn.conversationId
            val waiting = TurnLoop(repo, tools, model, app.proposals).run(cid, turn.id)
            Assert.assertEquals("waiting_user", waiting.status)
            val item = app.proposals.ofTurn(cid, turn.id).single()
            app.proposals.resolve(cid, requireNotNull(item.batchId), setOf(item.id))
            TurnLoop(repo, tools, Model { _,_,_ -> error("不要额外请求模型") }, app.proposals, offline = true)
                .run(cid,turn.id)
            cid
        }
        screen(id)
        waitForText("查看账目")
        val text = if (edit) "确认修改" else "确认记账"
        decision(text)
        compose.onAllNodesWithText(text).assertCountEquals(1)
        compose.onNodeWithTag("proposal-card").assertExists()
        compose.onNodeWithText(if (edit) "已修改" else "已保存").assertExists()
        compose.onNodeWithText("编辑").assertDoesNotExist()
        shot(if (edit) "edit-history" else "add-history")
    }

    @Test fun edit() = card(false)
    @Test fun narrow() = card(true)

    private fun card(narrow: Boolean) {
        val old = JSONObject("""{"note":"宿舍电费","type":"expense","refund":false,"amount":"10.00","timestamp":1797787335039,"category":"居住"}""")
        val payload = JSONObject().put("before",old).put("after",JSONObject(old.toString()).put("title","宿舍电费"))
        val summary = proposalSummary(payload.toString(),"propose_edit","entry")
        compose.setContent {
            QingjiTheme(darkTheme = narrow) {
                Surface(Modifier.fillMaxSize()) {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, if (narrow) 1.5f else 1f)) {
                        Box(Modifier.wrapContentSize(androidx.compose.ui.Alignment.TopCenter)
                            .widthIn(max = if (narrow) 320.dp else 460.dp).padding(16.dp)) {
                            ProposalSurface(listOf(ProposalItem(7, summary, "propose_edit", "entry")),
                                selected = setOf(7L), edit = {})
                        }
                    }
                }
            }
        }
        shot(if (narrow) "narrow" else "edit")
    }
}
