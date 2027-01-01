package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.domain.interaction.DecisionStatus
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.ReminderSpec
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 第 15 节的确定性回放。只有模型序列用替身，用户输入、工具、原卡、持久化、业务表都走真实路径。 */
class AgentConversationTest : ConversationLoopFixture() {
    private val date="2026-12-27"
    private fun dinner()=call("ask_user","question" to "晚饭时想几点收到提醒？",
        "options" to JSONArray(listOf("18:00","18:30","19:00")))
    private fun fixed(at: String) = JSONObject().put("items",JSONArray().put(JSONObject().put("anchor","fixed").put("at",at)))

    @Test fun cancelEmptyLookupReopenAndIndependentReminder() = scenario {
        val request=input("明天去拿拍子，下午三点后，晚饭时间提醒。")
        val cid=request.conversationId
        val first=respond(request,calls(dinner()))
        val old=card(first)
        val cancel=input("取消",cid)
        respond(cancel,calls(call("resolve_question","interactionId" to old.id,"revision" to old.revision,
            "status" to "skipped")),say("好，这次先不添加。"))
        assertEquals(DecisionStatus.Skipped,card(first).decisionStatus)
        val again=input("重新添加一下\n晚饭时间提醒",cid)
        val asked=respond(again,calls(call("query_tasks","keyword" to "拍子")),calls(dinner())) { n,h,_ ->
            assertTrue(metadata(h).toString().contains("下午三点后"))
            if(n==1) assertEquals(0,lastResult(h).getInt("count"))
        }
        val current=card(asked)
        assertNotEquals(old.id,current.id)
        val reply=input("六点半",cid)
        val operation=posted(reply,task("拿拍子","startDate" to date,"startTime" to "15:00",
            "reminderPlan" to fixed("${date}T18:30"),"responseTo" to link(current),
            "fieldOrigins" to origins(source(request),"title","startDate","startTime")))
        assertTrue(taskList().isEmpty())
        assertEquals(DecisionStatus.Answered,card(asked).decisionStatus)
        submitNew(operation)
        val saved=taskList().single()
        assertEquals(date,saved.startDate)
        assertEquals("15:00",saved.startTime)
        assertNull(saved.dueTime)
        assertFalse(saved.startReminder)
        assertEquals("${date}T18:30",ReminderPlan.decode(saved.reminderPlan!!).items.single().at)
        assertEquals(DecisionStatus.Skipped,card(first).decisionStatus)
        assertTrue(runCatching { submitNew(operation) }.isFailure || taskList().size==1)
        assertEquals(1,taskList().size)
    }

    @Test fun newTaskWithOnlyReminderTimeIsScheduledAndStillRemindsAtThatTime() = scenario {
        val at="2026-12-26T22:09"
        val strong=JSONObject().put("items",JSONArray().put(JSONObject().put("anchor","fixed")
            .put("at",at).put("strength","strong")))
        val turn=input("40分钟后提醒我收衣服")
        posted(turn,task("收衣服","reminderPlan" to strong))
        val fields=fields(turn)
        assertEquals("2026-12-26",fields.getString("dueDate"))
        assertEquals("22:09",fields.getString("dueTime"))
        assertTrue(fields.optString("startDate").isBlank())
        assertEquals(listOf(ReminderSpec("due",strength="strong")),
            ReminderPlan.decode(fields.getString("reminderPlan")).items)
        assertTrue(fields.getBoolean("dueReminder"))
        val origins=JSONObject(rows(turn).single().payload).getJSONObject("fieldOrigins")
        for(key in listOf("dueDate","dueTime")) assertEquals("default",origins.getJSONObject(key).getString("source"))
        submitNew(turn)
        val saved=taskList().single()
        assertEquals("2026-12-26",saved.dueDate)
        assertEquals("22:09",saved.dueTime)
        assertNull(saved.startDate)
    }

    @Test fun questionMarkCanCorrectBadDeadlineAndKeepBothEndpointsOnTheSameCard() = scenario {
        val first=posted(input("明天下午三点后去拿拍子"),task("拿拍子","dueDate" to date,"dueTime" to "15:30"))
        val owner=card(first)
        val question=input("？",first.conversationId)
        val edits=patch(first,JSONObject().put("startDate",date).put("startTime","15:00"),0,
            "clear" to JSONArray(listOf("dueDate","dueTime")),
            "fieldOrigins" to origins(source(question),"dueDate","dueTime"),
            "feedback" to "三点后才能去，没有指定截止。")
        respond(question,calls(edits)) { _,h,_ ->
            assertTrue(h.toString().contains("15:30"))
            assertTrue(h.toString().contains("明天下午三点后去拿拍子"))
        }
        assertEquals("",fields(first).optString("dueTime"))
        respond(input("你看着来",first.conversationId),say("建议七点前去。"))
        val range=input("开始时间是3点，截止到7点",first.conversationId)
        respond(range,calls(patch(first,JSONObject().put("dueDate",date).put("dueTime","19:00"))))
        assertEquals("15:00",fields(first).getString("startTime"))
        assertEquals("19:00",fields(first).getString("dueTime"))
        assertEquals(owner.messageId,card(first).messageId)
        assertEquals(owner.revision+2,card(first).revision)
        assertTrue(taskList().isEmpty())
    }

    @Test fun ledgerQueryDoesNotConsumeMilkProposal() = scenario {
        submitNew(posted(input("记午餐86元"),entry("86","title" to "午餐")))
        val milk=posted(input("帮我明天买牛奶"),task("买牛奶","dueDate" to date))
        val cid=milk.conversationId
        val original=card(milk)
        val today="2026-12-26"
        respond(input("对了，我今天花了多少钱？",cid),
            calls(call("query_ledger","start" to today,"end" to today)),say("今天共支出86元。")) { n,h,_ ->
            if(n==1) assertEquals(8600L,lastResult(h).getLong("expense_fen"))
        }
        assertEquals(original,card(milk))
        respond(input("牛奶那个，改成后天吧。",cid),
            calls(patch(milk,JSONObject().put("dueDate","2026-12-28"))))
        assertEquals("2026-12-28",fields(milk).getString("dueDate"))
        assertEquals(original.messageId,card(milk).messageId)
        assertEquals(1,entries().size)
        assertTrue(taskList().isEmpty())
    }

    @Test fun abandonLedgerQuestionAndCreateOnlyTask() = scenario {
        val first=respond(input("下午买咖啡，25 块。"),calls(call("ask_user",
            "question" to "已经花掉的，还是准备下午去买？","options" to JSONArray(listOf("已经买了","准备买")))))
        val next=input("算了，别记账了，提醒我下午三点去买就行。",first.conversationId)
        val order=posted(next,task("买咖啡","startDate" to "2026-12-26","startTime" to "15:00",
            "startReminder" to true,"responseTo" to link(card(first),"superseded")))
        assertEquals(DecisionStatus.Superseded,card(first).decisionStatus)
        assertTrue(taskList().isEmpty())
        submitNew(order)
        assertTrue(entries().isEmpty())
        assertTrue(taskList().single().startReminder)
    }

    @Test fun clarificationUpdatesOnlySelectedItemOfOriginalBatch() = scenario {
        val first=posted(input("明天去拿拍子，再买一筒球。"),task("拿拍子","dueDate" to date),task("买球","dueDate" to date))
        val old=card(first)
        val clarify=input("那个改到后天。",first.conversationId)
        val asked=respond(clarify,calls(call("ask_user","question" to "改哪件？",
            "options" to JSONArray(listOf("拿拍子","买球","两件都改")))))
        assertEquals(old,card(first))
        val answer=input("只是第二个",first.conversationId)
        respond(answer,calls(patch(first,JSONObject().put("dueDate","2026-12-28"),1,"responseTo" to link(card(asked)))))
        assertEquals(date,fields(first).getString("dueDate"))
        assertEquals("2026-12-28",fields(first,1).getString("dueDate"))
        assertEquals(old.messageId,card(first).messageId)
        assertTrue(taskList().isEmpty())
    }
}
