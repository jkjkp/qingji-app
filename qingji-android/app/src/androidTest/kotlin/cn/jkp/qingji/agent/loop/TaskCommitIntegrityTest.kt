package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.task.TaskDetailsInput
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.ReminderSpec
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 真实读取、待审快照、Room 写入、回执和撤销均需反映同一项事实。 */
class TaskCommitIntegrityTest : ConversationLoopFixture() {
    private val slot = "2026-12-25 10:00"
    private val rule = "DAILY|2026-12-20||10:00||"
    private val yesterday = millis("2026-12-25T10:15")

    private suspend fun seed(repeat: Boolean = false): Long = requireNotNull(tasks.saveRecord(null,
        TaskDetailsInput("取拍子","","","","","",repeatRule=if (repeat) rule else null)))

    private fun query() = call("query_tasks","keyword" to "拍子")

    private suspend fun editTask(vararg values: Pair<String,Any>): SessionTurn {
        val old = taskList().single()
        val change = edit(old.id,"expectedVersion" to old.updateTime,*values)
        val proposal = respond(input("调整取拍子的安排"),calls(query()),calls(change))
        assertTrue(proposal.detachedDraft)
        assertEquals(old,taskList().single())
        return proposal
    }

    private suspend fun completionCommand(turn: SessionTurn, undoMark: Boolean, repeated: Boolean): ToolCall {
        val task = taskList().single()
        val fields = mutableListOf<Pair<String,Any>>("id" to task.id,"undone" to undoMark)
        if (repeated) fields += "slot" to slot
        val proof = origins(source(turn),*fields.map { it.first }.toTypedArray())
        return call("complete_task",*fields.toTypedArray(),"explicit" to true,
            "fieldOrigins" to proof,"expectedVersion" to task.updateTime)
    }

    private suspend fun complete(undoMark: Boolean, repeated: Boolean = false): SessionProposal {
        val turn = input(if (undoMark) "取消完成取拍子" else "完成取拍子")
        val command = completionCommand(turn,undoMark,repeated)
        respond(turn,calls(query()),calls(command),say("""{"agree":true}"""))
        db.sessions.store.trimCache()
        return rows(turn).single().also { assertEquals("done",it.status) }
    }

    /** 模拟旧版已持久化的回执，仍由正式会话仓库重读、校验和撤销。 */
    private suspend fun previousReceipt(row: SessionProposal, transform: JSONObject.() -> Unit): SessionProposal {
        val data = JSONObject(row.payload).apply(transform)
        db.sessions.store.write(row.conversationId) { record(row.copy(payload=data.toString())) }
        db.sessions.store.trimCache()
        return writes.byBatch(row.conversationId,requireNotNull(row.batchId)).single()
    }

    @Test fun firstScheduleCommitsTheReviewedReminderAndCanUndoIt() = scenario {
        seed()
        val prior = taskList().single()
        val turn = editTask("postponeTo" to "2026-12-27","postponeTime" to "15:00")
        val review = fields(turn)
        assertTrue(review.getBoolean("dueReminder"))
        now += 1000
        submitNew(turn)
        val applied = rows(turn).single()
        val saved = JSONObject(applied.payload).getJSONObject("saved")
        assertEquals(review.getString("dueDate"),saved.getString("dueDate"))
        assertEquals(review.getString("dueTime"),saved.getString("dueTime"))
        assertTrue("回执必须保留已确认的提醒",saved.getBoolean("dueReminder"))
        assertTrue(taskList().single().dueReminder)
        assertTrue(read(query()).getJSONArray("items").getJSONObject(0).getBoolean("due_reminder"))
        now += 1000
        undo(applied)
        assertEquals(prior,taskList().single().copy(updateTime=prior.updateTime))
    }

    @Test fun undoOfUnmarkRestoresTheOriginalCompletionInstant() = scenario {
        val id = seed()
        now = yesterday
        assertTrue(tasks.setCompleted(id,true))
        now = millis("2026-12-26T14:00")
        val applied = complete(undoMark=true)
        assertNull(taskList().single().completedTime)
        now += 500
        undo(applied)
        assertEquals(yesterday,taskList().single().completedTime)
        assertEquals("2026-12-25",read(query()).getJSONArray("items").getJSONObject(0).getString("completed_date"))
    }

    @Test fun undoConvertingACompletedTaskToRecurringRestoresItsCompletion() = scenario {
        val id = seed()
        assertTrue(tasks.setCompleted(id,true))
        val prior = taskList().single()
        now += 1000
        val proposed = editTask("repeatRule" to rule)
        submitNew(proposed)
        assertNull(taskList().single().completedTime)
        now += 1000
        undo(rows(proposed).single())
        assertEquals(prior,taskList().single().copy(updateTime=prior.updateTime))
    }

    @Test fun undoOfUnmarkRestoresTheExactPreviousOccurrence() = scenario {
        val id = seed(repeat=true)
        now = yesterday
        assertTrue(tasks.mark(id,slot,true))
        val before = requireNotNull(db.tasks().occurrence(id,slot))
        now = millis("2026-12-26T14:00")
        val applied = complete(undoMark=true,repeated=true)
        assertFalse(tasks.isOccurrenceMarked(id,slot))
        now += 1000
        undo(applied)
        assertEquals(before,db.tasks().occurrence(id,slot))
    }

    @Test fun undoCannotEraseALaterManualMarkOfTheSameOccurrence() = scenario {
        val id = seed(repeat=true)
        val applied = complete(undoMark=false,repeated=true)
        assertTrue(tasks.isOccurrenceMarked(id,slot))
        now += 500
        assertTrue(tasks.mark(id,slot,false))
        now += 500
        assertTrue(tasks.mark(id,slot,true))
        val manual = requireNotNull(db.tasks().occurrence(id,slot))
        now += 500
        val attempt = runCatching { writes.undo(applied.conversationId,requireNotNull(applied.batchId)) }
        db.sessions.store.trimCache()
        assertTrue("不能覆盖随后独立打卡的记录",attempt.isFailure)
        assertEquals(manual,db.tasks().occurrence(id,slot))
        assertEquals("done",writes.byBatch(applied.conversationId,requireNotNull(applied.batchId)).single().status)
    }

    @Test fun unrelatedOccurrenceDoesNotBlockUndoOfTheOriginal() = scenario {
        val id = seed(repeat=true)
        val applied = complete(undoMark=false,repeated=true)
        now += 500
        val separate = "2026-12-26 10:00"
        assertTrue(tasks.mark(id,separate,true))
        now += 500
        undo(applied)
        assertFalse(tasks.isOccurrenceMarked(id,slot))
        assertTrue(tasks.isOccurrenceMarked(id,separate))
    }

    @Test fun sameMillisecondReplacementAlsoConflictsWithUndo() = scenario {
        val id = seed(repeat=true)
        val applied = complete(undoMark=false,repeated=true)
        val original = requireNotNull(db.tasks().occurrence(id,slot))
        assertTrue(tasks.mark(id,slot,false))
        assertTrue(tasks.mark(id,slot,true))
        assertEquals(original,db.tasks().occurrence(id,slot))
        val attempt = runCatching { writes.undo(applied.conversationId,requireNotNull(applied.batchId)) }
        assertTrue("同毫秒重新打卡仍是新操作",attempt.isFailure)
        assertEquals(original,db.tasks().occurrence(id,slot))
    }

    @Test fun undoRestoresThePreviousAlreadyUnmarkedRecord() = scenario {
        val id = seed(repeat=true)
        now = yesterday
        assertTrue(tasks.mark(id,slot,true))
        assertTrue(tasks.mark(id,slot,false))
        val original = requireNotNull(db.tasks().occurrence(id,slot))
        now = millis("2026-12-26T14:00")
        val applied = complete(undoMark=false,repeated=true)
        assertTrue(tasks.isOccurrenceMarked(id,slot))
        now += 500
        undo(applied)
        assertEquals(original,db.tasks().occurrence(id,slot))
    }

    @Test fun postponingPreservesOffsetAndFixedRemindersWithoutActivityEvents() = scenario {
        val plan = ReminderPlan(listOf(ReminderSpec("due",-10,strength="important"),
            ReminderSpec("fixed",at="2026-12-28T18:30")),intervalMinutes=15,maxRepeats=2).encode()
        requireNotNull(tasks.saveRecord(null,TaskDetailsInput("取拍子","","","","2026-12-27","16:30",reminderPlan=plan)))
        val original = taskList().single()
        val activity = db.activityEvents().latest()
        val turn = editTask("postponeTo" to "2026-12-28","postponeTime" to "16:30")
        val review = fields(turn)
        assertEquals(plan,review.getString("reminderPlan"))
        now += 1000
        submitNew(turn)
        val changed = taskList().single()
        assertEquals("2026-12-28",changed.dueDate)
        assertFalse(changed.dueReminder)
        assertEquals(plan,changed.reminderPlan)
        assertEquals(activity,db.activityEvents().latest())
        now += 500
        undo(rows(turn).single())
        assertEquals(original,taskList().single().copy(updateTime=original.updateTime))
        assertEquals(activity,db.activityEvents().latest())
    }

    @Test fun oldReceiptWithoutASlotSnapshotCanStillRestoreTheOriginalMark() = scenario {
        val id = seed(repeat=true)
        now = yesterday
        assertTrue(tasks.mark(id,slot,true))
        val original = requireNotNull(db.tasks().occurrence(id,slot))
        now = millis("2026-12-26T14:00")
        val turn = request("取消取拍子完成状态",call("complete_task","id" to id,"slot" to slot,"undone" to true),approve=true)
        val applied = previousReceipt(rows(turn).single()) { remove("slotBefore"); remove("slotAfter") }
        assertEquals("done",applied.status)
        assertFalse(JSONObject(applied.payload).has("slotBefore"))
        assertFalse(tasks.isOccurrenceMarked(id,slot))
        now += 500
        undo(applied)
        assertEquals(original,db.tasks().occurrence(id,slot))
    }

    @Test fun changingAnOccurrenceDuringIndependentReviewInvalidatesTheApproval() = scenario {
        val id = seed(repeat=true)
        assertTrue(tasks.mark(id,slot,true))
        val turn = input("取消取拍子完成状态")
        val command = completionCommand(turn,undoMark=true,repeated=true)
        var step = 0
        val model = Model { _,_,_ ->
            when (++step) {
                1 -> calls(query())
                2 -> calls(command)
                3 -> {
                    assertTrue(tasks.mark(id,slot,false))
                    now += 500
                    assertTrue(tasks.mark(id,slot,true))
                    say("""{"agree":true}""")
                }
                else -> say("这次操作未生效，请核实该时刻的打卡。")
            }
        }
        TurnLoop(turns,tools,model,writes,clock).run(turn.conversationId,turn.id)
        assertTrue(step>=3)
        assertTrue(rows(turn).isEmpty())
        val manual = requireNotNull(db.tasks().occurrence(id,slot))
        assertFalse(manual.undone)
        assertEquals(now,manual.completedAt)
    }

    @Test fun committedTaskCapturesEvidenceAndAcceptsDifferentJsonKeyOrder() = scenario {
        val id = seed(repeat=true)
        val turn = request("标记取拍子已完成",call("complete_task","id" to id,"slot" to slot),approve=true)
        val applied = previousReceipt(rows(turn).single()) {
            assertFalse(getJSONObject("slotBefore").getBoolean("present"))
            val saved = getJSONObject("slotAfter")
            val reordered = JSONObject()
            saved.keys().asSequence().toList().reversed().forEach { reordered.put(it,saved.get(it)) }
            put("slotAfter",reordered)
        }
        assertTrue(tasks.isOccurrenceMarked(id,slot))
        now += 500
        undo(applied)
        assertFalse(tasks.isOccurrenceMarked(id,slot))
    }

    @Test fun unprovenOriginalMarkCannotEraseANewerCheckEvenWithinOneMillisecond() = scenario {
        val id = seed(repeat=true)
        val turn = request("标记取拍子已完成",call("complete_task","id" to id,"slot" to slot),approve=true)
        val old = previousReceipt(rows(turn).single()) { remove("slotBefore"); remove("slotAfter") }
        assertTrue(tasks.mark(id,slot,false))
        assertTrue(tasks.mark(id,slot,true))
        val attempt = runCatching { writes.undo(old.conversationId,requireNotNull(old.batchId)) }
        assertTrue(attempt.isFailure)
        assertTrue(tasks.isOccurrenceMarked(id,slot))
    }

    @Test fun matchingRowIdDoesNotExcuseDifferentStoredFacts() = scenario {
        val id = seed(repeat=true)
        val applied = previousReceipt(complete(undoMark=false,repeated=true)) {
            getJSONObject("slotAfter").put("completedAt",yesterday)
        }
        val attempt = runCatching { writes.undo(applied.conversationId,requireNotNull(applied.batchId)) }
        assertTrue(attempt.isFailure)
        assertTrue(tasks.isOccurrenceMarked(id,slot))
    }
}
