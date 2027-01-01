package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.pendingHistoricalQuestion
import cn.jkp.qingji.data.conversation.session.Compact
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.data.conversation.session.SessionState
import cn.jkp.qingji.data.conversation.session.SessionTurn
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationMemoryTest {
    private val now = Instant.parse("2026-12-26T15:59:00Z").toEpochMilli()
    private val state = SessionState("local",now)
    private fun input(text: String, options: JSONObject = JSONObject(), answer: JSONObject? = null): SessionTurn {
        val id = state.maxTurn+1
        val args = options.put("draftProtocol",3).put("inputSeq",state.lastSeq+1)
            .put("zone",options.optString("zone","Asia/Shanghai"))
        val turn = SessionTurn(id,state.id,"running",model="test",endpoint="hidden",
            params=args.toString(),createTime=now+60000L*(id-1),updateTime=now)
        state.applyEvent(turn)
        add(turn,"user",text,payload=answer?.toString(),interaction=answer?.optLong("interaction_id"))
        return turn
    }

    private fun add(t: SessionTurn, role: String, text: String?, kind: String = "message",
                    payload: String? = null, interaction: Long? = null) {
        state.applyEvent(SessionMessage(state.maxMessage+1,state.id,t.id,state.lastSeq+1,role,kind,"complete",
            content=text,payload=payload,interactionId=interaction,createTime=t.createTime,updateTime=t.createTime))
    }

    private fun card(status: String, source: String = "manual", saved: Boolean = false): SessionInteraction {
        val turn = input("明天三点后去门店，晚饭提醒")
        val id = state.maxInteraction+1
        val sender = state.maxMessage
        add(turn,"assistant","确认这条吗？","tool_call","{\"secret\":\"hidden\"}")
        val fact = SessionInteraction(id,state.id,turn.id,state.maxMessage,"p","proposal",false,
            status,if (saved) "succeeded" else "none",2,"batch$id","{}",createdTime=now,updatedTime=now+id)
        state.applyEvent(fact)
        val fields = JSONObject().put("startDate","2026-12-27").put("startTime","15:00")
            .put("reminderPlan","{\"items\":[{\"anchor\":\"fixed\",\"at\":\"2026-12-27T18:00\"}]}")
            .put("title","现场取件").put("note","带凭证").put("explicit",true)
        val details = JSONObject().put("sourceMessageId",sender).put("after",fields)
            .put("fieldOrigins",JSONObject().put("note",JSONObject().put("source",source).put("messageId",fact.messageId)))
            .put("batch","secret").put("token",123)
        if (saved) details.put("saved",JSONObject(fields.toString()).put("title","保存后值").put("version",99))
        state.applyEvent(SessionProposal(id,state.id,turn.id,"private$id","propose_task","task",if (saved) 18 else null,
            details.toString(),if (saved) "done" else status,fact.batchId,createTime=now,updateTime=now+id))
        return fact
    }

    private fun SessionTurn.packet() = requireNotNull(ConversationMemory(state,this).compose(JSONArray()))
    private fun ContextPacket.header() = JSONObject(messages.getJSONObject(0).getString("content"))
    private fun ContextPacket.last() = messages.getJSONObject(messages.length()-1)

    @Test fun cancelledOperationKeepsSourceAndReminderWithoutCredentials() {
        card("cancelled")
        val latest = input("重新添加一下")
        val packet = latest.packet()
        val operation = packet.header().getJSONArray("recentSubjects").getJSONObject(0)
        assertEquals("cancelled",operation.getString("status"))
        assertFalse(operation.getBoolean("saved"))
        assertFalse(operation.getBoolean("executed"))
        assertEquals("manual",operation.getJSONObject("fieldOrigins").getJSONObject("note").getString("source"))
        val fields = operation.getJSONObject("fields")
        assertEquals("15:00",fields.getString("startTime"))
        assertFalse(fields.has("dueDate"))
        assertEquals("2026-12-27T18:00",fields.getJSONObject("reminderPlan").getJSONArray("items")
            .getJSONObject(0).getString("at"))
        assertEquals(setOf(1L,3L),packet.visibleUserIds)
        assertEquals("重新添加一下",packet.last().getString("content"))
        for (key in listOf("explicit","private","hidden","token","batch")) assertFalse(packet.messages.toString().contains(key))
    }

    @Test fun receiptUsesActualSavedSnapshotAndRecordVersion() {
        card("confirmed",saved=true)
        val op = input("上次执行结果").packet().header().getJSONArray("recentSubjects").getJSONObject(0)
        assertEquals("保存后值",op.getJSONObject("fields").getString("title"))
        assertEquals(18L,op.getLong("targetId"))
        assertEquals(99L,op.getLong("version"))
        assertEquals(2,op.getInt("revision"))
        assertTrue(op.getBoolean("executed"))
        assertTrue(op.getBoolean("saved"))
    }

    @Test fun explicitReferencePrecedesOtherMatchesAndVersionChangeIsVisible() {
        val old = card("pending")
        card("pending")
        val ref = JSONObject().put("id",old.id).put("messageId",old.messageId).put("batch",old.batchId)
            .put("field","note").put("item",old.id).put("revision",2)
        val text = input("改这里",JSONObject().put("draftTarget",ref))
        val header = text.packet().header()
        assertTrue(header.getBoolean("referenceCurrent"))
        assertEquals(old.id,header.getJSONArray("recentSubjects").getJSONObject(0).getLong("interactionId"))
        assertEquals("note",header.getJSONObject("activeReference").getString("field"))
        assertEquals(2,header.getJSONArray("recentSubjects").length())
        state.applyEvent(old.copy(revision=3))
        assertFalse(text.packet().header().getBoolean("referenceCurrent"))
    }

    @Test fun buttonAnswerPairsWithOriginalQuestionAndCannotEnterOldQuestionLoop() {
        val first = input("约晚饭")
        add(first,"assistant",null,"tool_call")
        val definition = """{"question":"几点？","draftProtocol":3,"options":[{"id":"e","label":"六点","value":"18:00"}]}"""
        val question = SessionInteraction(1,state.id,first.id,2,"question","choice",false,"pending","none",
            definition=definition,createdTime=now,updatedTime=now)
        state.applyEvent(question)
        assertNull(state.interactions.values.singleOrNull { it.pendingHistoricalQuestion() })
        val event = JSONObject().put("interaction_id",1).put("option_id","e").put("value","18:00")
            .put("type","option_selected").put("source","button")
        val next = input("六点",answer=event)
        state.applyEvent(question.copy(responseMessageId=3,response=event.toString(),decisionStatus="answered"))
        val packet = next.packet()
        val fact = packet.header().getJSONArray("recentQuestions").getJSONObject(0)
        assertEquals("几点？",fact.getString("question"))
        assertEquals("e",fact.getJSONObject("response").getString("option_id"))
        assertEquals("18:00",packet.header().getJSONArray("currentInputs").getJSONObject(0)
            .getJSONObject("event").getString("value"))
        assertEquals("六点",packet.last().getString("content"))
        assertFalse(packet.messages.toString().contains("tool_call_id"))
    }

    @Test fun mergedTurnsRetainIndividualTimesAndDoNotReplayAbortedCalls() {
        val a = input("明天", JSONObject().put("mergedInto",2))
        add(a,"assistant",null,"tool_call","""{"role":"assistant","tool_calls":[{"id":"old"}]}""")
        input("取快递",JSONObject().put("mergedInto",3))
        val packet = input("改为后天",JSONObject().put("zone","Asia/Tokyo")).packet()
        assertEquals(4,packet.messages.length())
        val stamps = packet.header().getJSONArray("currentInputs")
        assertTrue(stamps.getJSONObject(0).getString("sentAt").startsWith("2026-12-26T23:59"))
        assertEquals("Asia/Tokyo",stamps.getJSONObject(2).getString("zone"))
        assertEquals("明天",packet.messages.getJSONObject(1).getString("content"))
        assertEquals("取快递",packet.messages.getJSONObject(2).getString("content"))
        assertEquals(setOf(1L,3L,4L),packet.visibleUserIds)
    }

    private fun longQuestion(): SessionTurn {
        input("明天去取拍子",JSONObject().put("mergedInto",2))
        input("下午三点以后",JSONObject().put("mergedInto",3))
        val owner = input("晚饭时提醒")
        add(owner,"assistant","几点？","tool_call","{}")
        state.applyEvent(SessionInteraction(1,state.id,owner.id,4,"question","choice",false,"pending","none",
            definition="""{"draftProtocol":3,"question":"几点？"}""",createdTime=now,updatedTime=now))
        repeat(160) { input("其他话题".repeat(20)) }
        state.applyEvent(Compact(state.lastSeq))
        return input("六点半",JSONObject().put("max",4200))
    }

    @Test fun longQuestionCarriesAllOriginalInputsEvenAcrossMidnight() {
        val packet = longQuestion().packet()
        assertTrue(packet.visibleUserIds.containsAll(listOf(1L,2L,3L)))
        val prior = packet.header().getJSONArray("history")
        assertEquals("明天去取拍子",prior.getJSONObject(0).getString("text"))
        assertTrue(prior.getJSONObject(0).getString("sentAt").startsWith("2026-12-26T23:59"))
        assertTrue(prior.getJSONObject(1).getString("sentAt").startsWith("2026-12-27T00:00"))
        assertEquals(1,packet.header().getJSONArray("currentInputs").length())
        assertEquals("六点半",packet.last().getString("content"))
    }

    @Test fun lookupFromAnyMergedLineOrQuestionGetsOriginalGroupOnly() {
        val t = longQuestion()
        for (id in 1..4) {
            val items = read(t,GET_HISTORY,"""{"messageId":$id}""").getJSONArray("items")
            assertEquals(listOf(1,2,3,4),List(items.length()) { items.getJSONObject(it).getInt("messageId") })
        }
    }

    @Test fun olderResumeExcludesLaterTextEvenThroughSearch() {
        val old = input("原始请求")
        input("后发绝密")
        assertTrue(old.packet().header().getBoolean("resumingOriginalInput"))
        assertFalse(old.packet().messages.toString().contains("后发绝密"))
        assertEquals(0,read(old,SEARCH_HISTORY,"""{"query":"后发"}""").getJSONArray("items").length())
        assertTrue(read(old,GET_HISTORY,"""{"messageId":2}""").has("error"))
    }

    @Test fun budgetKeepsCurrentAndMetadataAndMakesEarlyHistoryRetrievable() {
        input("最早的收件地点是东门")
        repeat(160) { input("其他历史".repeat(20)) }
        state.applyEvent(Compact(state.lastSeq))
        val t = input("取件地点",JSONObject().put("max",4200))
        val packet = t.packet()
        assertFalse(1L in packet.visibleUserIds)
        assertTrue(packet.header().getJSONObject("summary").getBoolean("partial"))
        assertEquals("取件地点",packet.last().getString("content"))
        val find = read(t,SEARCH_HISTORY,"""{"query":"东门"}""")
        assertEquals(1L,find.getJSONArray("items").getJSONObject(0).getLong("messageId"))
        val body = read(t,GET_HISTORY,"""{"subject":1}""")
        assertEquals("最早的收件地点是东门",body.getJSONArray("items").getJSONObject(0).getString("text"))
        assertNull(ConversationMemory(state,t).compose(JSONArray().put("超长工具".repeat(1600))))
    }

    @Test fun getSubjectIncludesCancelledCardEvenAfterCompaction() {
        card("cancelled")
        state.applyEvent(Compact(state.lastSeq))
        val t = input("之前那件")
        val details = read(t,GET_HISTORY,"""{"subject":1}""")
        val facts = details.getJSONArray("items").getJSONObject(1).getJSONArray("facts")
        assertEquals("cancelled",facts.getJSONObject(0).getString("status"))
        assertFalse(facts.getJSONObject(0).getBoolean("saved"))
    }

    @Test fun searchCanLocateManualEditNotInOriginalMessage() {
        val op = card("cancelled")
        val result = read(input("那条"),SEARCH_HISTORY,"""{"query":"凭证"}""")
        assertEquals(op.messageId,result.getJSONArray("items").getJSONObject(0).getLong("messageId"))
    }

    @Test fun storedQuestionRecognizedWithoutNewQuestionMetadata() {
        val row = card("pending")
        state.applyEvent(row.copy(type="choice",definition="""{"question":"旧版问句"}"""))
        assertEquals(row.id,state.interactions.values.singleOrNull { it.pendingHistoricalQuestion() }?.id)
    }

    @Test fun onlyNewestEligibleOperationsRemainInHeader() {
        repeat(18) { card("cancelled") }
        val t = input("上一条")
        val head = t.packet().header()
        val subjects = head.getJSONArray("recentSubjects")
        assertEquals(10,subjects.length())
        assertEquals(18L,subjects.getJSONObject(0).getLong("proposalId"))
        assertTrue(head.getJSONObject("summary").getBoolean("otherSubjects"))
        assertEquals(2,read(t,GET_HISTORY,"""{"subject":1}""").getJSONArray("items").length())
    }

    @Test fun earliestReferencedCardSurvivesCandidateLimit() {
        val first = card("pending")
        repeat(16) { card("pending") }
        val t = input("改一下",JSONObject().put("draftTarget",JSONObject().put("id",1).put("messageId",2)
            .put("revision",2).put("batch",first.batchId)))
        val header = t.packet().header()
        assertEquals(1L,header.getJSONArray("recentSubjects").getJSONObject(0).getLong("proposalId"))
        assertTrue(header.getBoolean("referenceCurrent"))
    }

    @Test fun actionResponseIsNeverASecondInstruction() {
        val prior = input("记录一笔")
        add(prior,"user","按钮确认","action_response")
        val packet = input("查询").packet()
        assertFalse("按钮确认" in packet.messages.toString())
        assertEquals(setOf(1L,3L), packet.visibleUserIds)
    }

    @Test fun activeWholeMessageExceedingBudgetCannotBeSilentlyCut() {
        val t = input("长".repeat(2500),JSONObject().put("max",3000))
        assertNull(ConversationMemory(state,t).compose(JSONArray()))
    }

    @Test fun reloadingHoursLaterUsesSourceZoneNotNewClock() {
        val op = card("cancelled")
        val t = input("再加一下",JSONObject().put("zone","Europe/London"))
        val old = t.packet().header().getJSONArray("history").getJSONObject(0)
        assertEquals(op.messageId-1,old.getLong("messageId"))
        assertEquals("Asia/Shanghai",old.getString("zone"))
        assertEquals("2026-12-26T23:59+08:00",old.getString("sentAt"))
    }

    @Test fun resumeHidesAChangedProposalAndItsLaterReceipt() {
        val op = card("pending")
        val t = input("原始操作")
        val later = input("后改")
        state.applyEvent(op.copy(updatedTime=later.createTime,revision=3))
        assertEquals(0,t.packet().header().getJSONArray("recentSubjects").length())
        assertFalse("带凭证" in t.packet().messages.toString())
    }

    @Test fun concurrentSkippedQuestionHasAnswerStatusWithoutForgedChoice() {
        val a = card("skipped")
        state.applyEvent(a.copy(type="choice",definition="""{"question":"几点？"}""",
            response="""{"type":"question_skipped","source":"button"}"""))
        val fact = input("再聊").packet().header().getJSONArray("recentQuestions").getJSONObject(0)
        assertEquals("skipped",fact.getString("decision"))
        assertFalse(fact.getJSONObject("response").has("option_id"))
    }

    private fun read(turn: SessionTurn, tool: String, params: String): JSONObject = runBlocking {
        historyTools { it(ConversationMemory(state,turn)) }.prepare(ToolCall("id",tool,params)).run()
    }
}
