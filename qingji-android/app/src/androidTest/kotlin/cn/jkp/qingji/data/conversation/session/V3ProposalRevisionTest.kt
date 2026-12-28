package cn.jkp.qingji.data.conversation.session

import cn.jkp.qingji.domain.interaction.DecisionStatus
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.ReminderSpec
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class V3ProposalRevisionTest : V3ProposalFixture() {
    @Test fun originalMessageKeepsIndependentDinnerReminderAndPreviouslySetStart() = scenario {
        val first = input("明天去拿拍子，下午3点后")
        val cid = first.conversationId
        val card = pending(first,tool("propose_task",JSONObject().put("title","拿拍子")
            .put("startDate","2026-12-28").put("startTime","15:00")
            .put("fieldOrigins",origin(source(first),"title","startDate","startTime"))))
        val update = input("晚饭时间，18点提醒",cid)
        val plan = ReminderPlan(items=listOf(ReminderSpec("fixed",at="2026-12-28T18:00")))
        val patch = edit(card,"reminderPlan" to plan.encode()).put("fieldOrigins",origin(source(update),"reminderPlan"))
        val end = revise(update,patch)
        val current = current(card)
        assertEquals(card.messageId,current.messageId)
        assertEquals(card.revision+1,current.revision)
        assertEquals("terminal",end.status)
        val item = fields(card)
        assertEquals("15:00",item.getString("startTime"))
        assertFalse(item.optBoolean("startReminder") || item.has("dueTime") || item.has("note"))
        assertEquals(plan,ReminderPlan.decode(item.getString("reminderPlan")))
        val origins = JSONObject(rows(current).single().payload).getJSONObject("fieldOrigins")
        assertEquals(source(first),origins.getJSONObject("startTime").getLong("messageId"))
        assertEquals(source(update),origins.getJSONObject("reminderPlan").getLong("messageId"))
        assertEquals(card.messageId,events(card).last().replyToMessageId)
        assertTrue(saved().isEmpty())
        writer.resolve(cid,current.batchId!!,setOf(rows(current).single().id))
        val receipt = JSONObject(rows(current).single().payload).getJSONObject("saved")
        assertEquals(plan,ReminderPlan.decode(receipt.getString("reminderPlan")))
        assertEquals(1,events(card).count { it.kind=="draft_receipt" })
    }

    @Test fun clearRequiresNewUserOriginAndRetainsOtherFields() = scenario {
        val card = proposed("拿拍子")
        writer.revise(card,rows(card).single(),mapOf("note" to "带收据"))
        val current = current(card)
        val turn = input("清空备注",card.conversationId)
        val args = edit(current).put("clear",JSONArray(listOf("note")))
        rejected { revise(turn,args) }
        assertEquals("带收据",fields(card).getString("note"))
        revise(turn,args.put("fieldOrigins",origin(source(turn),"note")))
        val p = JSONObject(rows(current).single().payload)
        assertEquals("",p.getJSONObject("after").getString("note"))
        assertEquals("拿拍子",fields(card).getString("title"))
        assertEquals("clear",p.getJSONObject("fieldOrigins").getJSONObject("note").getString("operation"))
    }

    @Test fun singlePatchCannotSetAndClearSameField() = scenario {
        val card = proposed("买杯子")
        val turn = input("把备注改为蓝色",card.conversationId)
        rejected { revise(turn,edit(card,"title" to "杯子","note" to "蓝色").put("clear",JSONArray(listOf("note")))) }
        assertEquals(card,current(card))
        assertEquals("买杯子",fields(card).getString("title"))
    }

    @Test fun manualSourceCannotBeOverwrittenByOldInputOrUnattributedGuess() = scenario {
        val card = proposed("旧标题")
        val original = events(card).first { it.role=="user" }.id
        writer.revise(card,rows(card).single(),mapOf("title" to "手动改过"))
        val fresh = current(card)
        val turn = input("改标题",card.conversationId)
        val args = edit(fresh,"title" to "模型猜测")
        rejected { revise(turn,args) }
        rejected { revise(turn,args.put("fieldOrigins",origin(original,"title"))) }
        assertEquals("手动改过",fields(card).getString("title"))
        val fact = JSONObject(rows(card).single().payload).getJSONObject("fieldOrigins").getJSONObject("title")
        assertEquals(fresh.revision,fact.getInt("revision"))
        assertEquals("manual",fact.getString("source"))
    }

    @Test fun concurrentCardEditRejectsStaleResponseWithoutReplacingManualValue() = scenario {
        val card = proposed("取件")
        val turn = input("改标题",card.conversationId,reference(card))
        val old = edit(card,"title" to "取快递")
        writer.revise(card,rows(card).single(),mapOf("title" to "手动改成取文件"))
        rejected { revise(turn,old) }
        assertEquals("手动改成取文件",fields(card).getString("title"))
        assertEquals(0,events(card).count { it.turnId==turn.id && it.role=="tool" })
    }

    @Test fun lateReplyCannotChangeEarlierCardAfterSecondInput() = scenario {
        val card = proposed("买球拍")
        val interrupted = input("改成两支",card.conversationId)
        input("先不要改",card.conversationId)
        rejected { revise(interrupted,edit(card,"title" to "买两支球拍")) }
        assertEquals(card,current(card))
    }

    @Test fun explicitTargetCannotBeReplacedWithAnotherLiveCard() = scenario {
        val first = proposed("球拍")
        val second = proposed("杯子",first.conversationId)
        assertEquals(first,current(first))
        val turn = input("改第一项",first.conversationId,reference(first,"title"))
        rejected { revise(turn,edit(second,"title" to "错目标")) }
        rejected { revise(turn,edit(first,"note" to "错字段")) }
        rejected { revise(turn,identity(second),"cancel_proposal") }
        assertEquals(first,current(first))
        assertEquals(second,current(second))
    }

    @Test fun cancellationConsumesOnlyCurrentRawInputAndCannotBeReplayed() = scenario {
        val card = proposed("拿拍子")
        val turn = input("先取消",card.conversationId)
        val end = revise(turn,identity(card),"cancel_proposal")
        assertEquals("terminal",end.status)
        assertEquals(DecisionStatus.Cancelled,current(card).decisionStatus)
        assertEquals("cancelled",rows(card).single().status)
        assertEquals(2,events(card).count { it.role=="user" })
        assertEquals(2,events(card).count { it.role=="tool" })
        assertEquals("terminal",turns.turn(card.conversationId,card.turnId!!).status)
        val next = input("重新添加一下\n晚饭时间提醒",card.conversationId)
        rejected { revise(next,edit(card,"title" to "不能恢复旧授权")) }
        assertTrue(saved().isEmpty())
    }

    @Test fun actorCannotSendAuthorizationOrInjectStorageFields() = scenario {
        val card = proposed("买笔")
        val turn = input("改名",card.conversationId)
        rejected { revise(turn,edit(card,"title" to "笔"),"confirm_proposal") }
        rejected { revise(turn,edit(card,"id" to "22","title" to "笔")) }
        rejected { revise(turn,edit(card,"title" to "笔").put("explicit",true)) }
        assertEquals(card,current(card))
        assertTrue(saved().isEmpty())
    }

    @Test fun partialReferenceDoesNotCancelEntireBatch() = scenario {
        val first = input("买杯子和球拍")
        val card = pending(first,task(first,"杯子"),task(first,"球拍"))
        val turn = input("取消这项",first.conversationId,reference(card).put("item",rows(card).first().id))
        rejected { revise(turn,identity(card),"cancel_proposal") }
        assertTrue(rows(card).all { it.status=="placed" })
    }
}
