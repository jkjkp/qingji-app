package cn.jkp.qingji.data.conversation.session

import cn.jkp.qingji.data.conversation.ToolCallInput
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.data.task.TaskDetailsInput
import cn.jkp.qingji.domain.interaction.DecisionStatus
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class V3WriteAuthorityTest : V3ProposalFixture() {
    private val ledger = LedgerRepository(db,clock)
    private suspend fun entryCall(turn: SessionTurn, amount: String, user: List<String>, derived: List<String>): ToolCallInput {
        val id = source(turn)
        val origins = JSONObject()
        user.forEach { origins.put(it,JSONObject().put("source","user").put("messageId",id)) }
        derived.forEach { origins.put(it,JSONObject().put("source","model")) }
        return tool("propose_entry",JSONObject()
            .put("amount",amount).put("type","expense").put("category","餐饮").put("title","午饭")
            .put("explicit",true).put("fieldOrigins",origins))
    }

    @Test fun entryDerivedFieldsDoNotBlockAutomaticExecution() = scenario {
        ledger.addCategory("餐饮")
        val turn = input("午饭花了30元")
        val call = entryCall(turn,"30",listOf("amount","title"),listOf("type","category"))
        val review = requireNotNull(writer.automaticCandidate(turn,listOf(call),batch(call)))
        assertEquals("add",review.action)
        val end = requireNotNull(writer.place(turn,listOf(call),batch(call),autoReview=review))
        assertEquals("running",end.status)
        assertEquals(listOf("done"),writer.ofTurn(turn.conversationId,turn.id).map { it.status })
        assertEquals(3000L,ledger.observeEntries(0,Long.MAX_VALUE).first().single().amountFen)
    }

    @Test fun entryAmountMustComeFromCurrentMessage() = scenario {
        ledger.addCategory("餐饮")
        val turn = input("午饭花了30元")
        val call = entryCall(turn,"30",listOf("title","type","category"),listOf("amount"))
        assertNull(writer.automaticCandidate(turn,listOf(call),batch(call)))
        assertTrue(ledger.observeEntries(0,Long.MAX_VALUE).first().isEmpty())
    }

    @Test fun entryAutomaticExecutionStillObeysAlwaysConfirm() = scenario {
        ledger.addCategory("餐饮")
        val turn = input("午饭花了30元")
        val call = entryCall(turn,"30",listOf("amount","title"),listOf("type","category"))
        requireConfirmation = true
        assertNull(writer.automaticCandidate(turn,listOf(call),batch(call)))
        assertTrue(ledger.observeEntries(0,Long.MAX_VALUE).first().isEmpty())
    }

    @Test fun defaultSettingCannotBeOverruledByModelOrReview() = scenario {
        val turn = input("新增买杯子")
        val call = task(turn,"买杯子")
        val batch = batch(call)
        val review = requireNotNull(writer.automaticCandidate(turn,listOf(call),batch))
        requireConfirmation = true
        assertNull(writer.automaticCandidate(turn,listOf(call),batch))
        assertTrue(writer.place(turn,listOf(call),batch,autoReview=review)!!.detachedDraft)
        assertTrue(saved().isEmpty())
    }

    @Test fun explicitFlagAloneNeverGrantsPermission() = scenario {
        val turn = input("新增买杯子")
        val call = tool("propose_task",JSONObject().put("title","买杯子").put("explicit",true))
        assertNull(writer.automaticCandidate(turn,listOf(call),batch(call)))
        val card = pending(turn,call)
        val evidence = JSONObject(rows(card).single().payload).getJSONObject("fieldOrigins")
        assertEquals("model",evidence.getJSONObject("title").getString("source"))
        assertTrue(saved().isEmpty())
    }

    @Test fun noReviewNoSubmissionEvenWithCurrentMessageEvidence() = scenario {
        val turn = input("可以帮我新增买杯子吗？")
        val card = pending(turn,task(turn,"买杯子"))
        assertEquals(DecisionStatus.Pending,card.decisionStatus)
        assertTrue(saved().isEmpty())
    }

    @Test fun sourceFromAnotherTurnCannotAuthorizeReintroducedOperation() = scenario {
        val first = input("买杯子")
        turns.checkpoint(first,"terminal")
        val later = input("重新添加",first.conversationId)
        val call = task(later,"买杯子",source(first))
        assertNull(writer.automaticCandidate(later,listOf(call),batch(call)))
        assertEquals(DecisionStatus.Pending,pending(later,call).decisionStatus)
        assertTrue(saved().isEmpty())
    }

    @Test fun invalidOrInventedSourceCannotBeUsedForPreparation() = scenario {
        val turn = input("买杯子")
        val unknown = task(turn,"买杯子",9999)
        val forged = tool("propose_task",JSONObject().put("title","买杯子")
            .put("fieldOrigins",JSONObject().put("title",JSONObject().put("source","manual").put("messageId",source(turn)))))
        assertNull(writer.place(turn,listOf(unknown),batch(unknown)))
        assertNull(writer.place(turn,listOf(forged),batch(forged)))
        assertTrue(writer.ofTurn(turn.conversationId,turn.id).isEmpty())
    }

    @Test fun reviewOfOtherFieldsIsInvalidEvenWithSameCallId() = scenario {
        val turn = input("新增一条买杯子")
        val original = task(turn,"买杯子")
        val approved = requireNotNull(writer.automaticCandidate(turn,listOf(original),batch(original)))
        val replacement = task(turn,"买球拍").copy(id=original.id)
        assertTrue(writer.place(turn,listOf(replacement),batch(replacement),autoReview=approved)!!.detachedDraft)
        assertTrue(saved().isEmpty())
    }

    @Test fun validReviewWritesOnceAndNeverFabricatesConfirmation() = scenario {
        val turn = input("新增取拍子")
        val item = task(turn,"取拍子")
        val calls = listOf(item)
        val batch = batch(item)
        val review = requireNotNull(writer.automaticCandidate(turn,calls,batch))
        assertEquals("取拍子",review.fields.getString("title"))
        val end = requireNotNull(writer.place(turn,calls,batch,autoReview=review))
        assertEquals("running",end.status)
        val cid = turn.conversationId
        val proposal = writer.ofTurn(cid,turn.id).single()
        assertEquals("done",proposal.status)
        val history = turns.messages(cid).first()
        assertEquals(1,history.count { it.role=="user" })
        assertEquals(1,history.count { it.toolCallId==item.id })
        assertTrue(history.single { it.kind=="draft_receipt" }.payload!!.contains("committedAt"))
        rejected { writer.place(turn,calls,batch(item),autoReview=review) }
        assertEquals(listOf("取拍子"),saved())
        writer.undo(cid,proposal.batchId!!)
        assertTrue(saved().isEmpty())
    }

    @Test fun interruptionInvalidatesReviewAndNewTurnCannotAutoSubmit() = scenario {
        val first = input("买杯子")
        val item = task(first,"买杯子")
        val review = requireNotNull(writer.automaticCandidate(first,listOf(item),batch(item)))
        val next = input("要蓝色",first.conversationId)
        rejected { writer.place(first,listOf(item),batch(item),autoReview=review) }
        val latest = task(next,"买蓝色杯子")
        assertNull(writer.automaticCandidate(next,listOf(latest),batch(latest)))
        assertTrue(saved().isEmpty())
    }

    @Test fun pendingCardPreventsAutoApplyingSupplementAsAnotherRecord() = scenario {
        val old = proposed("取拍子")
        val turn = input("改成下周去拿",old.conversationId)
        val item = task(turn,"下周去拿")
        assertNull(writer.automaticCandidate(turn,listOf(item),batch(item)))
        assertEquals(old,current(old))
        assertTrue(saved().isEmpty())
    }

    @Test fun confirmCannotBeSimulatedByComposer() = scenario {
        val card = proposed("喝水")
        val ids = setOf(rows(card).single().id)
        rejected { cards.decide(card.conversationId,card.id,"CONFIRM",ids,card.revision,null,"composer") }
        assertEquals(card,current(card))
        assertTrue(saved().isEmpty())
    }

    @Test fun batchIsAllOrNothingAndOnlySelectedItemsCanCommit() = scenario {
        val turn = input("添加杯子和球拍")
        val a = task(turn,"杯子")
        val b = task(turn,"球拍")
        val bad = task(turn,"无效",9999)
        assertNull(writer.place(turn,listOf(a,bad),batch(a,bad)))
        assertTrue(writer.ofTurn(turn.conversationId,turn.id).isEmpty())
        assertNull(writer.automaticCandidate(turn,listOf(a,b),batch(a,b)))
        val card = pending(turn,a,b)
        writer.resolve(card.conversationId,card.batchId!!,setOf(rows(card).last().id))
        assertEquals(listOf("球拍"),saved())
        assertEquals(listOf("cancelled","done"),rows(card).map { it.status })
    }

    @Test fun existingRecordVersionMustBeMatchedOnPrepareAndAgainOnConfirm() = scenario {
        val original = TaskDetailsInput("取拍子","","","","","")
        val id = requireNotNull(tasks.saveRecord(null,original))
        val turn = input("把取拍子改为拿拍子")
        val args = JSONObject().put("kind","task").put("id",id).put("title","拿拍子")
        val missing = tool("propose_edit",args)
        assertNull(writer.place(turn,listOf(missing),batch(missing)))
        val stale = tool("propose_edit",args.put("expectedVersion",now-1))
        assertNull(writer.place(turn,listOf(stale),batch(stale)))
        val card = pending(turn,tool("propose_edit",args.put("expectedVersion",now)))
        now++
        tasks.saveRecord(id,original.copy(title="本人已经改过"))
        rejected { writer.resolve(card.conversationId,card.batchId!!,setOf(rows(card).single().id)) }
        assertEquals(listOf("本人已经改过"),saved())
        assertEquals(card,current(card))
    }

    @Test fun completionRequiresBoundTargetVersionAndIndependentReview() = scenario {
        val id = requireNotNull(tasks.saveRecord(null,TaskDetailsInput("拿拍子","","","","","")))
        val turn = input("完成拿拍子")
        val call = tool("complete_task",JSONObject().put("id",id).put("expectedVersion",now)
            .put("explicit",true).put("fieldOrigins",origin(source(turn),"id")))
        val candidate = requireNotNull(writer.automaticCandidate(turn,listOf(call),batch(call)))
        assertEquals("complete",candidate.action)
        assertNull(writer.place(turn,listOf(call),batch(call)))
        assertNull(tasks.observeTasks().first().single().completedTime)
        writer.place(turn,listOf(call),batch(call),autoReview=candidate)
        assertEquals(now,tasks.observeTasks().first().single().completedTime)
    }
}
