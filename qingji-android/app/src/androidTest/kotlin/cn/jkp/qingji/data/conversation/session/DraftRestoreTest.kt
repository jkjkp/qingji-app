package cn.jkp.qingji.data.conversation.session

import cn.jkp.qingji.agent.interaction.InteractionOutcome
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.SessionOperations
import cn.jkp.qingji.data.database.SessionBackup
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.domain.interaction.InteractionAction
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class DraftRestoreTest : DraftFixture() {
    @Test fun E011_suspendRevokesConfirmation() = scenario {
        val a = newDraft("游泳")
        val parked = proposals.suspendDraft(a)
        assertEquals(a.revision+1,parked.revision)
        assertTrue(parked.draftSuspended)
        val result = coordinator.confirm(parked,rows(a).map { it.id }.toSet())
        assertTrue(result is InteractionOutcome.Failed)
        assertTrue(saved().isEmpty())
        assertNull(current(a).responseKey)
    }

    @Test fun E012_restoreThenEditAndSubmit() = scenario {
        val a = newDraft("慢跑")
        val updated = proposals.restoreDraft(proposals.suspendDraft(a))
        proposals.revise(updated,rows(updated).single(),mapOf("note" to "绕湖一圈"))
        val revised = current(a)
        assertEquals(a.revision+3,revised.revision)
        assertEquals(a.batchId,revised.batchId)
        coordinator.confirm(revised,rows(a).map { it.id }.toSet())
        val saved = org.json.JSONObject(rows(a).single().payload).getJSONObject("saved")
        assertEquals("绕湖一圈",saved.getString("note"))
    }

    @Test fun E013_reopenWithPendingAndSuspendedDrafts() = scenario {
        val a = newDraft("还书")
        val b = newDraft("借书",a.conversationId)
        val expected = proposals.pendingDrafts(b.conversationId)
        repeat(2) {
            db.sessions.store.trimCache()
            coordinator.recover()
            assertEquals(expected,proposals.pendingDrafts(a.conversationId))
        }
        assertTrue(saved().isEmpty())
        assertTrue(db.sessionIndex().pendingTurns().isEmpty())
    }

    @Test fun E014_backupRoundTripRestoresFocusAndRevision() = scenario {
        val a = proposals.suspendDraft(newDraft("装修"))
        val b = newDraft("验收",a.conversationId)
        proposals.revise(b,rows(b).single(),mapOf("title" to "看水电"))
        val all = proposals.pendingDrafts(b.conversationId)
        val backup = SessionBackup(db, { org.json.JSONObject() }, { })
        val buffer = ByteArrayOutputStream()
        backup.export(buffer)
        turns.clear()
        backup.restore(buffer.toByteArray().inputStream())
        assertEquals(all,proposals.pendingDrafts(a.conversationId))
        assertEquals("看水电",fields(b).getString("title"))
        assertFalse(current(b).draftSuspended)
        assertTrue(current(a).draftSuspended)
    }

    @Test fun E015_legacyParkClosesProtocolExactlyOnce() = scenario {
        val a = cards.pending(load("first")).single()
        assertTrue(events(a).none { it.role=="tool" })
        val parked = proposals.suspendDraft(a)
        val b = newDraft("新版寄件",a.conversationId)
        val restored = proposals.restoreDraft(parked)
        coordinator.confirm(restored,rows(a).map { it.id }.toSet())
        val history = events(a).filter { it.turnId==a.turnId }
        assertEquals(1,history.count { it.role=="tool" })
        assertEquals(1,history.count { it.kind=="draft_receipt" })
        assertEquals(listOf("带雨伞"),saved())
        assertFalse(current(b).draftSuspended)
    }

    @Test fun E016_externalRenameDuringSuspension() = scenario {
        val id = tasks.create("原任务","")
        val a = place(start("改名"),call("建议名字",id))
        val parked = proposals.suspendDraft(a)
        now += 5000
        assertTrue(tasks.rename(id,"手改名字"))
        val error = runCatching { proposals.restoreDraft(parked) }.exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("手改名字"))
        assertEquals(parked,current(a))
        assertEquals(listOf("手改名字"),saved())
    }

    @Test fun E017_deletedTargetDoesNotStealFocus() = scenario {
        val id = tasks.create("过期记录","")
        val a = place(start("改个名字"),call("已经丢弃",id))
        proposals.suspendDraft(a)
        val b = newDraft("保留这一条",a.conversationId)
        tasks.delete(id)
        rejected { proposals.restoreDraft(current(a)) }
        assertEquals(b,current(b))
        assertTrue(current(a).draftSuspended)
        assertTrue(saved().isEmpty())
    }

    @Test fun E018_categoryMissingOnRestore() = scenario {
        val ledger = LedgerRepository(db,clock)
        val id = ledger.addCategory("通勤")
        val a = place(start("通勤三元"),ToolCall("bill","propose_entry","""{"type":"expense","amount":"3","category":"通勤"}"""))
        val parked = proposals.suspendDraft(a)
        ledger.deleteCategory(id)
        rejected { proposals.restoreDraft(parked) }
        assertEquals(parked,current(a))
        assertEquals(0L,db.ledger().activeAmount())
    }

    @Test fun E019_duplicateSuspendOrRestoreIsNotAnEdit() = scenario {
        val a = newDraft("检查版本")
        val parked = proposals.suspendDraft(a)
        rejected { proposals.suspendDraft(parked) }
        val restored = proposals.restoreDraft(parked)
        rejected { proposals.restoreDraft(restored) }
        assertEquals(restored,current(a))
        assertTrue(events(a).none { it.actionKey!=null })
    }

    @Test fun E020_restoreAfterInterruptedCommitDoesNotRepeatWrite() = scenario {
        val a = newDraft("一次提交")
        val cid = a.conversationId
        val ids = rows(a).map { it.id }.toSet()
        db.sessions.store.write(cid) {
            cards.decideIn(this,a.id,InteractionAction.Confirm,ids,a.revision,null,"button")
        }
        val files = db.sessions.files
        val offset = files.read(cid).offset
        val broken = SessionFileStore(files.directory,sync = {
            it.setLength(offset+3)
            throw IOException("回执写入中断")
        })
        val failure = runCatching {
            SessionStore(broken).locked(cid) { SessionOperations(db, clock) { fail(it) }.finish(this) }
        }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertEquals(listOf("一次提交"),saved())
        db.sessions.store.trimCache()
        repeat(2) { coordinator.recover() }
        assertEquals(listOf("一次提交"),saved())
        assertEquals(1,events(a).count { it.kind=="draft_receipt" })
        assertEquals(1,events(a).count { it.actionKey!=null })
        assertEquals(1,events(a).count { it.role=="tool" })
        assertNull(files.read(cid).pending)
    }
}
