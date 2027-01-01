package cn.jkp.qingji.ui.chat

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.AppContainer
import cn.jkp.qingji.LocalAppContainer
import cn.jkp.qingji.RecordDetailHost
import cn.jkp.qingji.agent.agentTurnParams
import cn.jkp.qingji.agent.loop.Model
import cn.jkp.qingji.agent.loop.TurnLoop
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.taskReadTool
import cn.jkp.qingji.agent.tools.writeTools
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.task.TaskRepository
import cn.jkp.qingji.domain.time.TimeProvider
import cn.jkp.qingji.ui.navigation.RecordTarget
import cn.jkp.qingji.ui.theme.QingjiTheme
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** 上一笔修改的回执只关联原待办。下一个请求未执行时不能复制该链接。 */
class HistoricalLinkTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(ctx.cacheDir, UUID.randomUUID().toString())
    private val db = Room.inMemoryDatabaseBuilder(ctx, QingjiDatabase::class.java).build()
        .also { it.sessionDirectory = dir }
    private val clock = TimeProvider {
        LocalDateTime.parse("2026-12-26T21:13").atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }
    private val app = AppContainer(ctx, databaseFactory = { db })
    private val tasks = TaskRepository(db, clock)
    private val repo = TurnRepository(db, clock)
    private val proposals = ProposalRepository(db, clock)
    private val tools = ToolRegistry(writeTools() + taskReadTool(tasks, clock, ZoneId.systemDefault()))

    @After fun cleanup() {
        db.close()
        if (dir.exists()) check(dir.deleteRecursively())
    }

    private suspend fun previous(id: Long): String {
        val params = agentTurnParams("test", 65536, "full")
        val turn = repo.start("请把带杯子的截止改到明天上午9点", "test", "https://example.invalid", params)
        val cid = turn.conversationId
        val version = requireNotNull(tasks.findActive(id)).updateTime
        val query = ToolCall("query","query_tasks","{}")
        val edit = ToolCall("edit", "propose_edit",
            """{"kind":"task","id":$id,"expectedVersion":$version,"dueDate":"2026-12-27","dueTime":"09:00","dueReminder":true}""")
        val steps = listOf(query,edit).iterator()
        TurnLoop(repo, tools, Model { _, _, _ ->
            Completion.Success("", listOf(steps.next()), "tool_calls")
        }, proposals, clock).run(cid, turn.id)
        val item = proposals.ofTurn(cid, turn.id).single()
        proposals.resolve(cid, requireNotNull(item.batchId), setOf(item.id))
        val local = TurnLoop(repo, tools, Model { _, _, _ -> error("回执不得发起模型请求") },
            proposals, clock, offline = true)
        local.run(cid, turn.id)
        assertEquals("09:00", tasks.findActive(id)?.dueTime)
        val request = repo.start("明天去yonex取拍子，下午三点穿好，三点后再去",
            "test", "https://example.invalid", params, cid)
        TurnLoop(repo,tools,Model { _,_,_ ->
            Completion.Success("准备几点去取拍子？",emptyList(),"stop")
        },proposals,clock).run(cid,request.id)
        val rows = repo.messages(cid).first()
        val links = mapMessages(rows, app.agentRuntime.interactions.observeConversation(cid).first(), emptyMap())
            .forReading(rows).flatMap { it.blocks }.filterIsInstance<ChatBlock.Text>().mapNotNull { it.link?.id }
        assertEquals(listOf(id), links)
        return cid
    }

    @Test fun secondRequestDoesNotInheritThePreviousTaskLink() {
        val id = runBlocking { tasks.create("带杯子", "") }
        val cid = runBlocking { previous(id) }
        var opened: Long? = null
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides app) {
                QingjiTheme(darkTheme = false) {
                    StoredChatScreen(Modifier.fillMaxSize(), cid, detailHost = { target, close ->
                        SideEffect { opened = (target as? RecordTarget.Task)?.id }
                        RecordDetailHost(target, onClose = close)
                    })
                }
            }
        }
        val question = compose.onNodeWithText("准备几点去取拍子？",substring=true)
        compose.waitUntil(6000) { question.isDisplayed() }
        compose.onAllNodesWithText("查看待办").assertCountEquals(1)
        compose.onNodeWithText("查看待办").performClick()
        compose.waitUntil(6000) { compose.onNodeWithText("编辑待办").isDisplayed() }
        compose.runOnIdle { assertEquals(id, opened) }
        compose.onNodeWithText("带杯子").assertIsDisplayed()
        assertEquals(1, runBlocking { tasks.observeTasks().first().size })
    }
}
