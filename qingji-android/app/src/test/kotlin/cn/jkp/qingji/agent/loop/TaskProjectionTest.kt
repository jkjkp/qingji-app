package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.data.conversation.session.SessionState
import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TaskProjectionTest {
    private val original = """{"title":"取拍子","note":"带收据","dueDate":"2026-12-28","dueTime":"15:30","dueReminder":true}"""
    private val start = """{"startDate":"2026-12-28","startTime":"15:00"}"""
    private val fixed = """{"items":[{"anchor":"fixed","at":"2026-12-28T18:30"}]}"""

    private fun candidate(id: Long=41L, fields: JSONObject=JSONObject(original)) = JSONObject()
        .put("interactionId",17).put("revision",3).put("proposalId",id).put("messageId",11)
        .put("operation","propose_task").put("kind","task").put("decision","pending")
        .put("status","placed").put("saved",false).put("executed",false).put("fields",fields)
    private fun request(vararg rows: JSONObject) = JSONArray().put(assistant(JSONObject()
        .put("kind","conversation_context").put("recentSubjects",JSONArray(rows.toList())).toString()))
        .put(JSONObject().put("role","user").put("content","用户原文不应出现在投影里"))
    private fun call(name: String, args: JSONObject) = ToolCall("id",name,args.toString())
    private fun reply(vararg actions: ToolCall) = Completion.Success("忽略正文",actions.toList(),"tool_calls")
    private fun patch(id: Long=41, set: JSONObject=JSONObject(start)) = JSONObject().put("proposalId",id).put("set",set)
    private fun update(vararg changes: JSONObject) = JSONObject().put("interactionId",17).put("revision",3)
        .put("changes",JSONArray(changes.toList()))
    private fun project(args: JSONObject, history: JSONArray=request(candidate())) =
        reply(call("update_proposal",args)).taskProjection(history)

    @Test fun realMemoryAndCorrectionExposeTheUnclearedDeadline() {
        val state = SessionState("cid",1L)
        fun turn(id: Long, seq: Long) = SessionTurn(id,state.id,"running",model="fixture",endpoint="local",
            params=JSONObject().put("inputSeq",seq).put("draftProtocol",3).toString(),createTime=1,updateTime=1)
        state.applyEvent(turn(1,1))
        state.applyEvent(SessionMessage(1,state.id,1,1,"user","message","complete",content="三点后",createTime=1,updateTime=1))
        state.applyEvent(SessionMessage(2,state.id,1,2,"assistant","tool_call","complete",content="",createTime=1,updateTime=1))
        state.applyEvent(SessionInteraction(17,state.id,1,2,"p","proposal",false,"pending","none",3,"b","{}",
            createdTime=1,updatedTime=1))
        val data = JSONObject().put("after",JSONObject(original))
        state.applyEvent(SessionProposal(41,state.id,1,"request","propose_task","task",null,data.toString(),"placed","b",
            createTime=1,updateTime=1))
        val next = turn(2,3)
        state.applyEvent(next)
        state.applyEvent(SessionMessage(3,state.id,2,3,"user","message","complete",content="？",createTime=1,updateTime=1))
        val packet = requireNotNull(ConversationMemory(state,next).compose(JSONArray()))
        val view = requireNotNull(project(update(patch()),packet.messages)).getJSONObject(0)
        assertEquals(41L,view.getLong("proposalId"))
        assertFalse(view.getJSONObject("before").has("startTime"))
        val after = view.getJSONObject("after")
        assertEquals("15:00",after.getString("startTime"))
        assertEquals("15:30",after.getString("dueTime"))
        assertEquals("带收据",after.getString("note"))
        assertTrue(after.getBoolean("dueReminder"))
    }

    @Test fun explicitRemovalDropsTheEndpointAndItsDependentValuesOnly() {
        val args = update(patch().put("clear",JSONArray(listOf("dueDate"))))
        val after = requireNotNull(project(args)).getJSONObject(0).getJSONObject("after")
        assertFalse(after.has("dueDate") || after.has("dueTime") || after.optBoolean("dueReminder"))
        assertEquals("15:00",after.getString("startTime"))
        assertFalse(after.has("startReminder"))
        assertEquals("带收据",after.getString("note"))
    }

    @Test fun newTaskKeepsFixedTimingAndNoInventedDefaultsOrAuthority() {
        val args = JSONObject(start).put("title","取拍子").put("reminderPlan",JSONObject(fixed))
            .put("explicit",true).put("fieldOrigins",JSONObject()).put("question","无关文案")
        val view = requireNotNull(reply(call("propose_task",args)).taskProjection(request())).getJSONObject(0)
        assertEquals(0,view.getJSONObject("before").length())
        val after = view.getJSONObject("after")
        assertFalse(after.has("startReminder") || after.has("dueDate") || after.has("note"))
        assertEquals("2026-12-28T18:30",after.getJSONObject("reminderPlan").getJSONArray("items")
            .getJSONObject(0).getString("at"))
        assertFalse(listOf("explicit","fieldOrigins","无关文案","忽略正文","用户原文").any { view.toString().contains(it) })
    }

    @Test fun changingTimeDoesNotDeleteTheOriginalPlanOrConvertMinutesToTimestamps() {
        val plan = JSONObject(fixed).put("intervalMinutes",10).put("maxRepeats",2)
        plan.getJSONArray("items").put(JSONObject().put("anchor","due").put("minutes",-20).put("strength","strong"))
        val row = candidate(fields=JSONObject(original).put("reminderPlan",plan).put("dueReminder",false))
        val history = request(row)
        val prior = history.toString()
        val args = update(patch(set=JSONObject().put("dueTime","19:00")))
        val view = requireNotNull(project(args,history)).getJSONObject(0)
        val after = view.getJSONObject("after").getJSONObject("reminderPlan")
        assertEquals(-20,after.getJSONArray("items").getJSONObject(1).getInt("minutes"))
        assertEquals(10,after.getInt("intervalMinutes"))
        assertEquals(2,after.getInt("maxRepeats"))
        after.getJSONArray("items").getJSONObject(0).put("at","mutated")
        assertEquals(prior,history.toString())
        assertTrue(view.getJSONObject("before").toString().contains("18:30"))
    }

    @Test fun timeCorrectionReplacesOldRemindersAndPreservesUntouchedNotes() {
        val args = update(patch(set=JSONObject(start).put("reminderPlan",JSONObject(fixed))))
        val after = requireNotNull(project(args)).getJSONObject(0).getJSONObject("after")
        assertFalse(after.optBoolean("dueReminder") || after.optBoolean("startReminder"))
        assertEquals(1,after.getJSONObject("reminderPlan").getJSONArray("items").length())
        assertEquals("带收据",after.getString("note"))
    }

    @Test fun oneCardTwoItemsMatchByIdNotArrayOrder() {
        val history = request(candidate(),candidate(90,JSONObject().put("title","买球")))
        val args = update(patch(90),patch(41))
        val projected = requireNotNull(project(args,history))
        assertEquals(2,projected.length())
        assertEquals("买球",projected.getJSONObject(0).getJSONObject("after").getString("title"))
        assertEquals("取拍子",projected.getJSONObject(1).getJSONObject("after").getString("title"))
        assertNull(project(update(patch(41),patch(41)),history))
        assertNull(project(update(patch(41),patch(91)),history))
        assertNull(project(args,request(candidate(),candidate(90).put("interactionId",16))))
    }

    @Test fun emptyUnknownNonTaskOrStaleInputsDoNotProduceViews() {
        val originalRequest = request(candidate())
        for (bad in listOf(update(),update(patch()).put("revision",4),update(patch()).put("revision","3"),
            update(patch()).put("interactionId",17.6),update(patch().put("proposalId","41")),
            update(patch(set=JSONObject())),update(patch().put("clear",JSONArray(listOf("startTime")))),
            update(patch(set=JSONObject().put("unknown",true))),update(patch(set=JSONObject().put("startTime","12:30"))))) {
            assertNull(project(bad,originalRequest))
        }
        val args = update(patch())
        assertNull(project(args,JSONArray()))
        assertNull(project(args,request(candidate().put("status","done"))))
        assertNull(project(args,request(candidate().put("decision","cancelled"))))
        assertNull(project(args,request(candidate().put("kind","entry"))))
        assertNull(project(args,request(candidate(),candidate())))
        assertNull(reply(call("propose_task",JSONObject(start))).taskProjection(originalRequest))
        assertNull(reply(call("cancel_proposal",args)).taskProjection(originalRequest))
        assertNull(reply(ToolCall("bad","update_proposal","{")).taskProjection(originalRequest))
    }

    @Test fun legacySinglePatchClearsOnlyNamedFieldAndRespectsReference() {
        val args = patch().put("interactionId",17).put("revision",3).put("clear",JSONArray(listOf("note")))
        val after = requireNotNull(project(args)).getJSONObject(0).getJSONObject("after")
        assertFalse(after.has("note"))
        assertEquals("15:30",after.getString("dueTime"))
        val request = request(candidate())
        val meta = JSONObject(request.getJSONObject(0).getString("content")).put("referenceCurrent",true)
            .put("activeReference",JSONObject().put("id",17).put("revision",3).put("item",48).put("messageId",11))
        request.getJSONObject(0).put("content",meta.toString())
        assertNull(project(args,request))
    }

    @Test fun selectedTargetsMustMatchTheWholeRequestedSetAndVersion() {
        val history = request(candidate(),candidate(90))
        val target = JSONObject().put("interactionId",17).put("revision",3).put("proposalId",90)
        val event = JSONObject().put("type","option_selected").put("targets",JSONArray().put(target))
        val header = history.getJSONObject(0)
        val meta = JSONObject(header.getString("content")).put("currentInputs",
            JSONArray().put(JSONObject().put("event",event)))
        header.put("content",meta.toString())
        assertNotNull(project(update(patch(90)),history))
        assertNull(project(update(patch(41)),history))
        assertNull(project(update(patch(41),patch(90)),history))
        target.put("revision",2)
        header.put("content",meta.toString())
        assertNull(project(update(patch(90)),history))
    }

    @Test fun clearingEndpointPrunesOnlyItsRelativeReminders() {
        val plan = JSONObject(fixed)
        plan.getJSONArray("items").put(JSONObject().put("anchor","due").put("minutes",-5))
        val history = request(candidate(fields=JSONObject(original).put("reminderPlan",plan)))
        val clear = patch().put("clear",JSONArray(listOf("dueDate")))
        val after = requireNotNull(project(update(clear),history)).getJSONObject(0).getJSONObject("after")
        val items = after.getJSONObject("reminderPlan").getJSONArray("items")
        assertEquals(1,items.length())
        assertEquals("fixed",items.getJSONObject(0).getString("anchor"))
        val allOff = patch().put("clear",JSONArray(listOf("reminderPlan")))
        val off = requireNotNull(project(update(allOff),history)).getJSONObject(0).getJSONObject("after")
        assertEquals(0,off.getJSONObject("reminderPlan").getJSONArray("items").length())
    }
}
