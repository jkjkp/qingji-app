package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.ConversationIntake
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.taskReadTool
import cn.jkp.qingji.agent.tools.writeTools
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.conversation.session.V2DraftFixture
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** F 组通过实际输入和回合入口检查回复、原卡、业务状态及链接，只有模型和系统提醒状态为替身。 */
class V2FeedbackTest : V2DraftFixture() {
    private val tools = ToolRegistry(writeTools() + taskReadTool(tasks,clock,ZoneId.systemDefault()))
    private val local = Model { _,_,_ -> error("本地反馈不应调用模型") }
    private var delivery = ""
    private suspend fun runTurn(turn: SessionTurn, model: Model = local) =
        TurnLoop(turns,tools,model,proposals,clock,offline=model===local,delivery={ _, record ->
            if (record.optBoolean("startReminder") || record.optBoolean("dueReminder")) delivery else ""
        }).run(turn.conversationId,turn.id)
    private suspend fun send(cid: String?, text: String, model: Model = local): SessionTurn {
        val turn = ConversationIntake(turns,proposals).start(text,cid,"test","https://example.invalid",params)
        return if (turn.status=="running") runTurn(turn,model) else turn
    }
    private suspend fun timed(end: Boolean = false, mute: Boolean = false): SessionInteraction {
        val data = JSONObject().put("title","取球拍").put("startDate","2026-12-29").put("startTime","15:00")
        if (end) data.put("dueDate","2026-12-29").put("dueTime","19:00")
        if (mute) data.put("startReminder",false)
        val text = if (end) "2026-12-29 15:00 到 19:00 取球拍" else "2026-12-29 15:00 后取球拍"
        return place(start(text),ToolCall("time","propose_task",data.toString()))
    }
    private suspend fun ask(a: SessionInteraction, input: String): String {
        val snapshot = current(a)
        val before = rows(a)
        val tasksBefore = tasks.observeTasks().first()
        send(a.conversationId,input)
        val (user,reply) = events(a).takeLast(2)
        assertEquals(input,user.content)
        assertEquals("assistant",reply.role)
        assertEquals(a.messageId,reply.replyToMessageId)
        assertEquals(a.id,reply.interactionId)
        assertEquals(snapshot,current(a))
        assertEquals(before,rows(a))
        assertEquals(tasksBefore,tasks.observeTasks().first())
        assertFalse(JSONObject(reply.payload ?: "{}").has("recordLink"))
        return reply.content.orEmpty()
    }
    private suspend fun challenge(a: SessionInteraction, input: String): String {
        val reply = ask(a,input)
        assertFalse(reply,Regex("请只指定一个时间|尚未保存|还没确认").containsMatchIn(reply))
        return reply
    }

    @Test fun F001_bareQuestionRechecksLowerBound() = scenario {
        val reply = challenge(timed(),"？")
        assertTrue(reply,"15:00" in reply && "截止" in reply && "15:30" !in reply)
    }
    @Test fun F002_foreignTimeNeedsAnExplanation() = scenario {
        val reply = challenge(timed(),"为什么是15:30？")
        assertTrue(reply,"15:00" in reply && Regex("没有|未找到|无法|不是|并非|不在|不确定").containsMatchIn(reply))
    }
    @Test fun F003_rejectedPatchHasContext() = scenario {
        val a = timed(true)
        send(a.conversationId,"开始时间是19:00，截止到15:00")
        val reply = challenge(a,"怎么回事？")
        assertTrue(reply,"15:00" in reply && "19:00" in reply &&
            Regex("没有生效|未生效|未变|未调整|冲突|失败|早于|跨天").containsMatchIn(reply))
    }
    @Test fun F004_challengeThenCorrectBothFields() = scenario {
        val a = timed()
        challenge(a,"这不对")
        send(a.conversationId,"开始时间是3点，截止到7点")
        assertEquals("19:00",fields(a).getString("dueTime"))
        assertEquals(a.revision+1,current(a).revision)
        assertTrue(saved().isEmpty())
    }
    @Test fun F005_manualSourceSurvivesReopen() = scenario {
        val a = timed()
        proposals.revise(a,rows(a).single(),mapOf("startTime" to "16:20"))
        db.sessions.store.trimCache()
        val reply = challenge(a,"为什么是16:20？")
        assertTrue(reply,"16:20" in reply && Regex("手动|手改|编辑|手填").containsMatchIn(reply))
    }
    @Test fun F006_batchDoesNotSilentlySelectFirstItem() = scenario {
        val a = place(start("两件事"),call("接人"),call("送书"))
        assertTrue("2" in challenge(a,"什么意思？"))
    }
    @Test fun F007_noRecordOrDraftToChallenge() = scenario {
        val t = send(null,"?")
        assertEquals("terminal",t.status)
        val reply = turns.messages(t.conversationId).first().last()
        assertTrue("核对" in reply.content.orEmpty() || "哪" in reply.content.orEmpty())
        assertTrue(saved().isEmpty())
    }
    @Test fun F008_latestCorrectionWinsOverEarlierFailure() = scenario {
        val a = timed(true)
        send(a.conversationId,"开始时间是20:00，截止到16:00")
        send(a.conversationId,"开始时间是16:00，截止到21:00")
        val reply = challenge(a,"？？")
        assertTrue(reply,"16:00" in reply && "21:00" in reply && "没有生效" !in reply)
    }
    @Test fun F009_correctiveRetryMustAwaitConfirmation() = scenario {
        var calls = 0
        val t = send(null,"添加待办领门票",Model { _,_,_ ->
            if (++calls==1) Completion.Success("已添加",emptyList(),"stop")
            else Completion.Success("",listOf(ToolCall("a","propose_task","""{"title":"领门票","explicit":true}""")),"tool_calls")
        })
        assertEquals(2,calls)
        val a = cards.byTurn(t.conversationId,t.id).single()
        assertTrue("领门票" in challenge(a,"不对吧"))
        assertTrue(saved().isEmpty())
    }
    @Test fun F010_questionDoesNotLoopOnMissedWrite() = scenario {
        var calls = 0
        val t = send(null,"添加待办洗衣服",Model { _,_,_ ->
            calls++
            Completion.Success("已经创建了",emptyList(),"stop")
        })
        assertEquals(2,calls)
        assertTrue(proposals.ofTurn(t.conversationId,t.id).isEmpty())
        send(t.conversationId,"？")
        val reply = turns.messages(t.conversationId).first().last().content.orEmpty()
        assertTrue(reply,Regex("没有保存|未保存|没能保存|未成功|未添加").containsMatchIn(reply))
        assertTrue(saved().isEmpty())
    }
    private suspend fun suggest(a: SessionInteraction, input: String): String {
        val reply = ask(a,input)
        assertTrue(reply,Regex("建议|可以考虑|推荐").containsMatchIn(reply))
        assertFalse(reply,Regex("已添加|已保存|已提交|已安排").containsMatchIn(reply))
        return reply
    }

    @Test fun F011_delegateAfterLowerBound() = scenario {
        val a = timed()
        assertTrue("15:00" in suggest(a,"你看着来"))
        assertTrue(fields(a).optString("dueTime").isBlank())
    }
    @Test fun F012_noDateNoDefault() = scenario {
        val a = newDraft("选封面")
        suggest(a,"你帮我选")
        assertFalse(fields(a).has("dueDate"))
    }
    @Test fun F013_keepExplicitRange() = scenario {
        val reply = suggest(timed(true),"你来安排")
        assertTrue(reply,"15:00" in reply && "19:00" in reply)
    }
    @Test fun F014_preserveDisabledReminder() = scenario {
        val a = timed(mute=true)
        suggest(a,"随便")
        assertFalse(fields(a).getBoolean("startReminder"))
    }
    @Test fun F015_onlyFocusActive() = scenario {
        val old = newDraft("选衣服")
        val a = newDraft("选眼镜",old.conversationId)
        val before = current(old)
        val reply = suggest(a,"你定吧")
        assertTrue(reply,"选眼镜" in reply && "选衣服" !in reply)
        assertEquals(before,current(old))
    }
    @Test fun F016_batchIsNotSelectAll() = scenario {
        val a = place(start("周末"),call("钓鱼"),call("看展"))
        suggest(a,"都行")
        assertEquals(listOf("placed","placed"),rows(a).map { it.status })
    }
    @Test fun F017_explicitRevisionAfterSuggestion() = scenario {
        val a = timed()
        suggest(a,"你决定吧")
        send(a.conversationId,"截止到19:30")
        assertEquals("19:30",fields(a).getString("dueTime"))
        assertEquals(a.revision+1,current(a).revision)
        assertTrue(saved().isEmpty())
    }
    @Test fun F018_suggestionAfterParkIsNotRestore() = scenario {
        val a = proposals.suspendDraft(timed())
        val before = rows(a)
        send(a.conversationId,"推荐一下",Model { _,_,_ -> Completion.Success("可以考虑周末。",emptyList(),"stop") })
        assertEquals(a,current(a))
        assertEquals(before,rows(a))
        assertTrue(saved().isEmpty())
    }
    @Test fun F019_suggestionNeverGrantsCreation() = scenario {
        val t = send(null,"你看着办",Model { _,_,_ ->
            Completion.Success("",listOf(ToolCall("x","propose_task","""{"title":"擅自安排","explicit":true}""")),"tool_calls")
        })
        assertTrue(proposals.ofTurn(t.conversationId,t.id).isEmpty())
        assertTrue(saved().isEmpty())
    }
    @Test fun F020_suggestionHasReadOnlySchemaAfterSave() = scenario {
        val a = newDraft("领票")
        commit(a)
        send(a.conversationId,"你建议一下",Model { _,_,schema ->
            assertFalse(Regex("propose_|complete_task|update_draft").containsMatchIn(schema.toString()))
            Completion.Success("可以早点出发。",emptyList(),"stop")
        })
        assertEquals(listOf("领票"),saved())
    }
    private suspend fun commit(a: SessionInteraction, confirm: Boolean = true) {
        val selected = if (confirm) setOf(rows(a).single().id) else emptySet()
        val t = proposals.resolve(a.conversationId,requireNotNull(a.batchId),selected)
        if (t.status=="running") runTurn(t)
        assertEquals(if (confirm) "done" else "cancelled",rows(a).single().status)
    }
    private suspend fun verify(a: SessionInteraction, input: String, linked: Boolean): String {
        val snapshot = tasks.observeTasks().first()
        val t = send(a.conversationId,input)
        assertEquals("terminal",t.status)
        val reply = events(a).last()
        val data = JSONObject(reply.payload ?: "{}")
        assertEquals(linked,data.has("recordLink"))
        if (linked) assertEquals(snapshot.single().id,data.getLong("recordLink"))
        assertEquals(snapshot,tasks.observeTasks().first())
        assertTrue(proposals.ofTurn(t.conversationId,t.id).isEmpty())
        return reply.content.orEmpty()
    }

    @Test fun F021_pendingVerificationIsNotAChallenge() = scenario {
        assertTrue("未保存" in ask(timed(),"？你确定设置了？"))
        assertTrue(saved().isEmpty())
    }
    @Test fun F022_pendingEditIsNotSavedState() = scenario {
        val a = newDraft("工牌")
        commit(a)
        val id = tasks.observeTasks().first().single().id
        val edit = place(start("改标题",a.conversationId),call("新工牌",id))
        assertTrue("未保存" in ask(edit,"你确定修改了吗？"))
        assertEquals(listOf("工牌"),saved())
    }
    @Test fun F023_cancelledIsNotPersisted() = scenario {
        val a = timed()
        commit(a,false)
        val reply = verify(a,"保存了吗？",false)
        assertTrue(reply,Regex("没有执行|已取消|未执行").containsMatchIn(reply))
    }
    @Test fun F024_undoSupersedesOlderReceipt() = scenario {
        val a = timed()
        commit(a)
        proposals.undo(a.conversationId,a.batchId!!)
        assertTrue("撤销" in verify(a,"真的保存了吗？",false))
        assertTrue(saved().isEmpty())
    }
    @Test fun F025_enabledDoesNotPromiseDelivery() = scenario {
        val a = timed()
        delivery = "暂未确认排期。"
        commit(a)
        val reply = verify(a,"提醒开启了吗？",true)
        assertTrue(reply,"15:00" in reply && "提醒已开" in reply && delivery in reply && "会收到" !in reply)
    }
    @Test fun F026_permissionChangeRecheckedAfterSave() = scenario {
        val a = timed(true)
        delivery = "提醒已排期。"
        commit(a)
        delivery = "通知权限未开启。"
        val reply = verify(a,"提醒设置好了吗？",true)
        assertTrue(reply,delivery in reply && "提醒已排期" !in reply && "19:00" in reply)
    }
    @Test fun F027_disabledReminderDoesNotClaimScheduling() = scenario {
        val a = timed(mute=true)
        delivery = "已排期。"
        commit(a)
        val reply = verify(a,"提醒打开了吗？",true)
        assertTrue(reply,"提醒未开" in reply && delivery !in reply)
    }
    @Test fun F028_externalRenameWinsAfterReload() = scenario {
        val a = newDraft("旧名")
        commit(a)
        assertTrue(tasks.rename(tasks.observeTasks().first().single().id,"新名"))
        db.sessions.store.trimCache()
        val reply = verify(a,"添加成功了吗？",true)
        assertTrue(reply,"新名" in reply && "旧名" !in reply)
    }
    @Test fun F029_deletedTargetDropsLinkOnSecondCheck() = scenario {
        val a = timed()
        commit(a)
        verify(a,"几点提醒？",true)
        assertTrue(tasks.delete(tasks.observeTasks().first().single().id))
        val reply = verify(a,"真的设置了吗？",false)
        assertTrue(reply,Regex("找不到|已删除|不存在").containsMatchIn(reply))
    }
    @Test fun F030_modelClaimIsNotReceipt() = scenario {
        val t = send(null,"你好",Model { _,_,_ -> Completion.Success("已经保存了取球拍",emptyList(),"stop") })
        send(t.conversationId,"保存了吗？")
        val reply = turns.messages(t.conversationId).first().last()
        assertTrue(reply.content.orEmpty(),Regex("哪|请告诉|未保存|没有保存").containsMatchIn(reply.content.orEmpty()))
        assertFalse(JSONObject(reply.payload ?: "{}").has("recordLink"))
        assertTrue(saved().isEmpty())
    }
}
