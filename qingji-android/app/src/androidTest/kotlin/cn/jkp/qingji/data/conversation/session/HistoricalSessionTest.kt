package cn.jkp.qingji.data.conversation.session

import cn.jkp.qingji.agent.loop.Model
import cn.jkp.qingji.agent.loop.TurnLoop
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.writeTools
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.domain.interaction.CURRENT_PROTOCOL
import cn.jkp.qingji.data.conversation.prepareRun
import cn.jkp.qingji.data.conversation.turnInputs
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** a6f9bcc 的事务写入器生成的合成文件。只复制到独立测试目录，不用新写入器冒充旧文件。 */
class HistoricalSessionTest : DraftFixture() {
    private suspend fun decide(label: String, title: String) {
        val cid = load(label)
        val card = cards.pending(cid).single()
        assertEquals(title,fields(card).getString("title"))
        assertTrue(saved().isEmpty())
        val ids = rows(card).map { it.id }.toSet()
        coordinator.confirm(card,ids)
        db.sessions.store.trimCache()
        coordinator.recover()
        coordinator.confirm(card,ids)
        assertEquals(listOf(title),saved())
        assertEquals("done",rows(card).single().status)
    }

    @Test fun untagged() = scenario { decide("untagged","取图书") }
    @Test fun firstFormat() = scenario { decide("first","带雨伞") }
    @Test fun detached() = scenario { decide("pending","买牛奶") }

    @Test fun savedReceiptDoesNotRecreateBusinessRow() = scenario {
        val cid = load("saved")
        repeat(2) {
            coordinator.recover()
            val row = proposals.committed(cid).first().single()
            assertEquals("done",row.status)
            assertEquals("交报告",JSONObject(row.payload).getJSONObject("saved").getString("title"))
            assertTrue(saved().isEmpty())
            db.sessions.store.trimCache()
        }
    }

    @Test fun oldQuestionUsesActualAnswerOnce() = scenario {
        val cid = load("question")
        val card = cards.pending(cid).single()
        coordinator.respond(cid,card.id,"记账")
        val answer = current(card).responseMessageId!!
        resume(cid,"记账",answer)
        assertEquals(1,events(card).count { it.role=="user" && it.content=="选择：记账" })
    }

    @Test fun oldCardDoesNotBlockNewInputOrReceiveItsDecision() = scenario {
        val cid = load("untagged")
        val original = cards.pending(cid).single()
        val other = newDraft("买报纸",cid)
        val first = current(original)
        assertFalse(first.blocking)
        assertEquals(original.revision,first.revision)
        assertEquals(original.definition,first.definition)
        assertEquals("pending",first.decisionStatus)
        val engine = TurnLoop(turns,ToolRegistry(writeTools()),Model { _,_,_ ->
            error("已确认的操作只能生成本地回执")
        },proposals,clock)
        suspend fun submit(card: SessionInteraction) {
            val result = coordinator.confirm(card,rows(card).map { it.id }.toSet())
            assertTrue(result.toString(),result is cn.jkp.qingji.agent.interaction.InteractionOutcome.Continue)
            assertEquals("terminal",engine.run(cid,card.turnId!!).status)
        }
        submit(other)
        assertEquals(listOf("买报纸"),saved())
        submit(first)
        assertEquals(setOf("买报纸","取图书"),saved().toSet())
    }

    @Test fun oldQuestionRemainsAnswerableAfterAnotherTurn() = scenario {
        val cid = load("question")
        val original = cards.pending(cid).single()
        val other = newDraft("约会议",cid)
        db.sessions.store.trimCache()
        assertFalse(current(original).blocking)
        assertEquals("pending",current(original).decisionStatus)
        coordinator.respond(cid,original.id,"记账")
        val answer = current(original).responseMessageId!!
        val next = turns.resumeAt(cid,answer,"fixture","https://example.invalid",params)
        assertEquals(answer,db.sessions.files.read(cid).turnInputs(next).single().id)
        assertFalse(JSONObject(next.params!!).getBoolean("autoEligible"))
        assertEquals(1,events(original).count { it.toolCallId=="legacy" })
        assertEquals(other,current(other))
        assertTrue(saved().isEmpty())
    }

    @Test fun missingHistoricalReferenceStopsWithoutReplay() = scenario {
        val cid = load("running")
        val original = db.sessions.files.read(cid).turns.values.single()
        val invalid = original.copy(params=JSONObject(original.params!!).put("draftTarget",JSONObject().put("id",99)).toString())
        db.sessions.change(cid,clock) { record(invalid) }
        val stopped = turns.prepareRun(invalid)
        assertTrue(stopped.abortRequested)
        assertEquals("terminal",stopped.status)
        assertTrue(saved().isEmpty())
        assertTrue(turns.messages(cid).first().any { it.content=="记录想法看海" })
    }

    @Test fun interruptedRequestDoesNotInheritWriteAuthority() = scenario {
        val cid = load("running")
        resume(cid,"记录想法看海",turns.messages(cid).first().single { it.role=="user" }.id)
    }

    private suspend fun resume(cid: String,text: String,id: Long) {
        val old = db.sessions.files.read(cid).turns.values.single()
        val ready = turns.prepareRun(old)
        assertEquals(old.id,ready.id)
        assertEquals(old.createTime,ready.createTime)
        val options = JSONObject(ready.params!!)
        assertEquals(CURRENT_PROTOCOL,options.getInt("draftProtocol"))
        assertFalse(options.getBoolean("autoEligible"))
        assertEquals(id,db.sessions.files.read(cid).turnInputs(ready).single().id)
        assertEquals(ready,turns.prepareRun(ready))
        var called = 0
        val engine = TurnLoop(turns,ToolRegistry(writeTools()),Model { _,history,_ ->
            called++
            assertTrue(text in history.toString())
            assertFalse("tool_call_id" in history.toString())
            Completion.Success("已收到",emptyList(),"stop")
        },proposals,clock)
        repeat(2) {
            assertEquals("terminal",engine.run(cid,old.id).status)
            db.sessions.store.trimCache()
        }
        assertEquals(1,called)
        assertTrue(saved().isEmpty())
    }

    @Test fun newRequestsUseOneProtocolAndRejectUnknownFormats() = scenario {
        for (raw in listOf("{}","""{"draftProtocol":1}""","""{"draftProtocol":2}""",params)) {
            val turn = start("查询",config=raw)
            assertEquals(CURRENT_PROTOCOL,JSONObject(turn.params!!).getInt("draftProtocol"))
        }
        for (value in listOf("99","0","null","2.5","\"3\"")) {
            rejected { start("查询",config="""{"draftProtocol":$value}""") }
        }
    }
}
