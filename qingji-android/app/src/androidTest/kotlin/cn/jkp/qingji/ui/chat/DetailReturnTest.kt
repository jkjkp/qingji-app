package cn.jkp.qingji.ui.chat

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import cn.jkp.qingji.awaitUndo
import cn.jkp.qingji.confirmDeletion
import cn.jkp.qingji.domain.DeleteKind
import cn.jkp.qingji.ui.components.deletion.LocalFeedbackHosted
import cn.jkp.qingji.ui.components.deletion.DeleteNotices
import androidx.compose.runtime.CompositionLocalProvider
import androidx.room.Room
import cn.jkp.qingji.AppContainer
import cn.jkp.qingji.LocalAppContainer
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.data.idea.IdeaInput
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.RecordDetailHost
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.data.task.TaskRepository
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.assertEquals

/** 隔离数据库预置三种业务记录，避免依赖或改动测试设备里已有的数据。 */
class DetailReturnTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(ctx, QingjiDatabase::class.java).build()
    private val app = AppContainer(ctx, databaseFactory = { db })
    @Before fun seed() {
        runBlocking {
            val now = app.timeProvider.nowMillis()
            app.tasks.create("待办样本", "")
            val category = app.ledger.addCategory("餐饮")
            app.ledger.save(null, LedgerInput("expense", false, "25", category, "午餐", now))
            app.ideas.save(null, IdeaInput("想法样本", now, emptySet(), emptyList()))
        }
    }
    private fun open(cid: String) {
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides app, LocalFeedbackHosted provides true) {
                QingjiTheme(darkTheme = false) {
                    Box(Modifier.fillMaxSize()) {
                        StoredChatScreen(Modifier.fillMaxSize(), cid, detailHost = { target, onClose ->
                            RecordDetailHost(target, onClose = onClose)
                        })
                        DeleteNotices(onlyKinds = setOf(DeleteKind.Idea, DeleteKind.Ledger))
                    }
                }
            }
        }
    }
    private val repo by lazy { TurnRepository(db) }
    private val created = mutableListOf<String>()

    @After fun cleanup() = runBlocking { created.forEach { repo.deleteSession(it) }; db.close() }

    private suspend fun populate(title: String, kind: String, id: Long, linkAt: Int = 28): String {
        val turn = repo.start(title, "test", "https://example.invalid", "{}")
        created.add(turn.conversationId)
        val result = JSONObject().put("refs", JSONArray().put(JSONObject().put("kind",kind).put("id",id)))
            .put("items",JSONArray().put(JSONObject().put("title","打开$kind")))
        repo.checkpoint(turn,"terminal",List(48) {
            when {
                it == linkAt -> JSONObject().put("role","tool").put("content",result.toString())
                // 纯查询回合仅在回答提及标题时展示单条记录引用；夹具需保留这一提及。
                it == 46 && linkAt != 46 -> JSONObject().put("role","assistant").put("content","第 $it 条消息，打开$kind")
                else -> JSONObject().put("role","assistant").put("content","第 $it 条消息")
            }
        })
        return turn.conversationId
    }

    private fun await(text: String) {
        compose.waitUntil(5000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
    }

    /** 单条记录引用默认折叠为一行，先展开再取记录 chip。 */
    private fun expandRef() {
        await("1 条相关记录")
        compose.onAllNodesWithText("1 条相关记录").onFirst().performClick()
        compose.waitForIdle()
    }

    private fun append(cid: String) = runBlocking {
        val turn = repo.start("详情期间新增", "test", "https://example.invalid", "{}", cid)
        repo.checkpoint(turn, "terminal", listOf(JSONObject().put("role", "assistant").put("content", "新增回复")))
    }

    private fun checkRoute(kind: String, editor: String) {
        val cid = runBlocking {
            val id = when (kind) {
                "TODO" -> TaskRepository(db).observeTasks().first().first().id
                "LEDGER" -> LedgerRepository(db).observeEntries(0,Long.MAX_VALUE).first().first().id
                else -> db.ideas().observeActive().first().first().id
            }
            populate("定位测试$kind",kind,id)
        }
        open(cid)
        await("第 47 条消息")
        val list = compose.onNode(hasScrollToIndexAction())
        // 滚动到中段保留下方内容，列表未到底部，「回到最新」才应出现。
        list.performScrollToIndex(10)
        list.performTouchInput { swipeUp(startY = centerY, endY = centerY - 65f, durationMillis = 600) }
        compose.waitForIdle()
        expandRef()
        val label = "打开$kind"
        val link = compose.onNodeWithText(label)
        val before = link.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        link.performClick()
        await(editor)
        if (kind == "IDEA") append(cid)
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        expandRef()
        await(label)
        assertEquals(before, link.assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithContentDescription("回到最新").assertIsDisplayed().performClick()
        await(if (kind == "IDEA") "新增回复" else "第 47 条消息")
        compose.onNodeWithContentDescription("回到最新").assertDoesNotExist()
    }

    @Test fun bottomFollowsNewMessageWhenReturning() {
        val cid = runBlocking {
            populate("回底测试", "TODO", TaskRepository(db).observeTasks().first().first().id, linkAt = 47)
        }
        open(cid)
        expandRef()
        await("打开TODO")
        compose.onNodeWithText("打开TODO").performClick()
        await("编辑待办")
        append(cid)
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        await("新增回复")
        compose.onNodeWithText("新增回复").assertIsDisplayed()
        compose.onNodeWithContentDescription("回到最新").assertDoesNotExist()
    }

    @Test fun switchingSessionsKeepsEarlierPageAndOffset() {
        val cid = runBlocking {
            val id = TaskRepository(db).observeTasks().first().first().id
            populate("定位会话乙", "TODO", id)
            populate("定位会话甲", "TODO", id)
        }
        open(cid)
        await("第 47 条消息")
        val list = compose.onNode(hasScrollToIndexAction())
        list.performScrollToIndex(0)
        compose.waitUntil(5000) {
            compose.onAllNodesWithContentDescription("正在加载更早消息").fetchSemanticsNodes().isEmpty()
        }
        list.performScrollToIndex(2)
        val target = compose.onNodeWithText("第 3 条消息")
        val before = target.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        for (name in listOf("定位会话乙", "定位会话甲")) {
            compose.onNodeWithContentDescription("选择对话").performClick()
            await(name)
            compose.onNodeWithText(name).performClick()
            await(if (name.endsWith("乙")) "第 47 条消息" else "第 3 条消息")
        }
        assertEquals(before, target.assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
    }

    @Test fun ideaDeletionCanBeCancelledAndUndoneFromChat() {
        val id = runBlocking { db.ideas().observeActive().first().first().id }
        open(runBlocking { populate("删除测试", "IDEA", id, linkAt = 47) })
        expandRef()
        await("打开IDEA")
        compose.onNodeWithText("打开IDEA").performClick()
        await("保存")
        compose.onNodeWithContentDescription("删除想法").performClick()
        await("删除这条想法？")
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithContentDescription("删除想法").performClick()
        compose.confirmDeletion()
        compose.awaitUndo()
        assertEquals(null, runBlocking { app.ideas.findWithTags(id) })
        compose.onNodeWithText("撤销").performClick()
        compose.waitUntil(5000) { runBlocking { app.ideas.findWithTags(id) != null } }
    }

    @Test fun ledgerDeletionCanBeCancelledAndUndoneFromChat() {
        val id = runBlocking { app.ledger.observeEntries(0, Long.MAX_VALUE).first().first().id }
        open(runBlocking { populate("删除测试", "LEDGER", id, linkAt = 47) })
        expandRef()
        await("打开LEDGER")
        compose.onNodeWithText("打开LEDGER").performClick()
        await("编辑账目")
        compose.onNodeWithContentDescription("删除账目").performClick()
        await("删除这笔账目？")
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithContentDescription("删除账目").performClick()
        compose.confirmDeletion()
        compose.awaitUndo()
        assertEquals(null, runBlocking { app.ledger.findEntry(id) })
        compose.onNodeWithText("撤销").performClick()
        compose.waitUntil(5000) { runBlocking { app.ledger.findEntry(id) != null } }
    }

    @Test fun task() = checkRoute("TODO","编辑待办")
    @Test fun ledger() = checkRoute("LEDGER","编辑账目")
    @Test fun idea() = checkRoute("IDEA","保存")
}
