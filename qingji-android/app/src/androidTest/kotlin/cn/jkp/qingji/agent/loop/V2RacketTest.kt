package cn.jkp.qingji.agent.loop

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.agent.legacyV2Params
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.taskReadTool
import cn.jkp.qingji.agent.tools.writeTools
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.InteractionRepository
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.task.TaskRepository
import cn.jkp.qingji.domain.time.TimeProvider
import cn.jkp.qingji.ui.chat.ChatBlock
import cn.jkp.qingji.ui.chat.forReading
import cn.jkp.qingji.ui.chat.mapMessages
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** 同一条业务链分开观察模型参数、提案、用户看到的消息顺序与提交值。 */
class V2RacketTest {
    private val db = Room.inMemoryDatabaseBuilder(
        InstrumentationRegistry.getInstrumentation().targetContext, QingjiDatabase::class.java
    ).build()
    private val zone = ZoneId.systemDefault()
    private val clock = TimeProvider { LocalDateTime.parse("2026-12-26T21:13").atZone(zone).toInstant().toEpochMilli() }
    private val turns = TurnRepository(db,clock)
    private val proposals = ProposalRepository(db,clock)
    private val interactions = InteractionRepository(db,clock)
    private val tasks = TaskRepository(db,clock)
    private val registry = ToolRegistry(writeTools()+taskReadTool(tasks,clock,zone))
    private val params = legacyV2Params("test",65536L,"full")
    private val request = "明天去yonex取拍子，下午三点穿好，三点后再去"
    private val correction = "开始时间是3点，截止到7点"
    private val badTime = """{"title":"去yonex取拍子","note":"下午三点穿好，三点后再去","dueDate":"2026-12-27","dueTime":"15:30"}"""
    private var calls = 0

    @After fun close() = db.close()

    private suspend fun reply(text: String, args: String, cid: String? = null, tool: String = "propose_task"): SessionTurn {
        val turn = turns.start(text,"test","https://example.invalid",params,cid)
        val model = Model { _,_,_ ->
            check(++calls < 10)
            Completion.Success("",listOf(ToolCall("req$calls",tool,args)),"tool_calls")
        }
        return TurnLoop(turns,registry,model,proposals,clock).run(turn.conversationId,turn.id)
    }

    private suspend fun row(t: SessionTurn) = proposals.ofTurn(t.conversationId,t.id).single()
    private suspend fun draft(t: SessionTurn) = JSONObject(row(t).payload).getJSONObject("after")
    private suspend fun confirm(t: SessionTurn) {
        val item = row(t)
        val next = proposals.resolve(t.conversationId,item.batchId!!,setOf(item.id))
        if (next.status=="running") TurnLoop(turns,registry,Model { _,_,_ -> error("本地回执") },
            proposals,clock,offline=true).run(t.conversationId,t.id)
    }

    private suspend fun previous(): String {
        val first = reply("明天带杯子","""{"title":"带杯子","dueDate":"2026-12-27"}""")
        confirm(first)
        val cid = first.conversationId
        val id = tasks.observeTasks().first().single().id
        val edit = reply("请把带杯子的截止改到明天上午9点",
            """{"kind":"task","id":$id,"dueDate":"2026-12-27","dueTime":"09:00","dueReminder":true}""",
            cid,"propose_edit")
        confirm(edit)
        assertEquals("09:00",tasks.observeTasks().first().single().dueTime)
        return cid
    }

    @Test fun separateErrandNeverTargetsPreviousRecord() = runBlocking {
        val cid = previous()
        val before = calls
        val t = reply(request,"""{"title":"去yonex取拍子","startDate":"2026-12-27","startTime":"15:00"}""",cid)
        val last = turns.messages(cid).first().last()
        val description = "calls=${calls-before}, reply=${last.content}, link=${JSONObject(last.payload!!).optLong("recordLink")}"
        assertEquals(description,1,calls-before)
        assertNull(row(t).targetId)
        assertEquals("15:00",draft(t).getString("startTime"))
        assertEquals(1,tasks.observeTasks().first().size)
    }

    @Test fun rejectedPatchAndQuestionNeverMoveTheCard() = runBlocking {
        val t = reply(request,badTime)
        val cid = t.conversationId
        val card = interactions.pending(cid).single()
        val before = turns.messages(cid).first()
        proposals.followUp(t,correction)
        proposals.followUp(t,"？")
        val rows = turns.messages(cid).first()
        val shown = mapMessages(rows,interactions.observeConversation(cid).first(),
            mapOf(card.batchId!! to listOf(row(t)))).forReading(rows)
        val original = shown.single { m -> m.blocks.any { it is ChatBlock.Proposal } }
        assertEquals(card.messageId,original.id)
        assertTrue("original=${original.id}, shown=${shown.map {it.id}}, raw=${rows.map {it.id}}",
            shown.indexOf(original)<shown.indexOfFirst { it.id>before.last().id })
        assertTrue(tasks.observeTasks().first().isEmpty())
    }

    @Test fun correctBothBoundariesAtomically() = runBlocking {
        val t = reply(request,badTime)
        val cid = t.conversationId
        val before = draft(t)
        proposals.followUp(t,correction)
        val after = draft(t)
        val reply = turns.messages(cid).first().last().content
        assertEquals("before=$before, after=$after, reply=$reply","15:00",after.optString("startTime"))
        assertEquals("19:00",after.getString("dueTime"))
        assertEquals("2026-12-27",after.getString("startDate"))
        assertEquals(after.getString("startDate"),after.getString("dueDate"))
        assertEquals(before.getString("note"),after.getString("note"))
        assertTrue(tasks.observeTasks().first().isEmpty())
        confirm(t)
        val saved = tasks.observeTasks().first().single()
        assertEquals("15:00",saved.startTime)
        assertEquals("19:00",saved.dueTime)
    }
}
