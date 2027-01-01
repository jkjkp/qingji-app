package cn.jkp.qingji.data.conversation.session

import cn.jkp.qingji.agent.interaction.InteractionOutcome
import cn.jkp.qingji.data.conversation.SessionOperations
import cn.jkp.qingji.data.conversation.freezeBatch
import cn.jkp.qingji.data.database.SessionBackup
import cn.jkp.qingji.domain.interaction.ExecutionStatus
import cn.jkp.qingji.domain.interaction.InteractionAction
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 分别在文件决定、业务提交、回执发布边界中断。每条测试有独立数据库和文件目录。 */
class DraftExecutionRecoveryTest : DraftFixture() {
    private suspend fun freeze(a: SessionInteraction, chosen: Set<Long> = emptySet(), undo: Boolean = false) {
        val ids = chosen.ifEmpty { rows(a).map { it.id }.toSet() }
        db.sessions.store.write(a.conversationId) {
            if (undo) freezeBatch(a.batchId!!,ids,now,true)
            else cards.decideIn(this,a.id,InteractionAction.Confirm,ids,a.revision,null,"button")
        }
        db.sessions.store.trimCache()
        assertNotNull(db.sessions.files.read(a.conversationId).pending)
    }

    private suspend fun accept(a: SessionInteraction) {
        assertTrue(coordinator.confirm(a,rows(a).map { it.id }.toSet()) is InteractionOutcome.Continue)
        finish(a)
    }

    @Test fun J021_interruptedBeforeDecisionCommit() = scenario {
        val a = newDraft("未完成批准")
        val selected = setOf(rows(a).single().id)
        val before = events(a)
        val failure = runCatching {
            db.sessions.store.write(a.conversationId) {
                cards.decideIn(this,a.id,InteractionAction.Confirm,selected,a.revision,null,"button")
                throw IOException("决定尚未落盘")
            }
        }.exceptionOrNull()
        assertTrue(failure is IOException)
        coordinator.recover()
        assertEquals(before,events(a))
        assertEquals(a,current(a))
        assertTrue(saved().isEmpty())
    }

    @Test fun J022_resumeFrozenPartialSelection() = scenario {
        val a = place(start("打包清单"),call("带相机"),call("带充电器"))
        freeze(a,setOf(rows(a).first().id))
        assertTrue(saved().isEmpty())
        repeat(2) { coordinator.recover() }
        assertEquals(listOf("带相机"),saved())
        assertEquals(ExecutionStatus.PartiallySucceeded,current(a).executionStatus)
        assertEquals(1,events(a).count { it.actionKey!=null })
        assertEquals(1,events(a).count { it.kind=="draft_receipt" })
    }

    @Test fun J023_recheckTargetAfterIntentBeforeWrite() = scenario {
        val id = tasks.create("原内容","")
        val a = place(start("改名"),call("模型版本",id))
        freeze(a)
        now += 1000L
        tasks.rename(id,"手改版本")
        assertTrue(runCatching { coordinator.recover() }.exceptionOrNull() is OperationRejected)
        assertEquals(listOf("手改版本"),saved())
        assertNull(db.sessions.files.read(a.conversationId).pending)
        assertEquals(ExecutionStatus.Failed,current(a).executionStatus)
        assertTrue(events(a).none { it.kind=="draft_receipt" })
    }

    @Test fun J024_backupRefusesUnfinishedIntent() = scenario {
        val a = newDraft("待提交")
        freeze(a)
        val backup = SessionBackup(db,{ JSONObject() },{ })
        val output = ByteArrayOutputStream()
        rejected { backup.export(output) }
        assertEquals(0,output.size())
        assertTrue(saved().isEmpty())
        coordinator.recover()
        assertEquals(listOf("待提交"),saved())
    }

    @Test fun J025_conflictOnSecondOperationRollsBackWholeBatch() = scenario {
        val id = tasks.create("原记录","")
        val a = place(start("一增一改"),call("不应留存"),call("修改",id))
        freeze(a)
        tasks.delete(id)
        assertTrue(runCatching { coordinator.recover() }.exceptionOrNull() is OperationRejected)
        assertTrue(saved().isEmpty())
        assertEquals(ExecutionStatus.Failed,current(a).executionStatus)
        assertTrue(rows(a).none { it.status=="done" })
        assertTrue(db.sessionIndex().receipts().isEmpty())
    }

    @Test fun J026_partialUndoResumesWithOnlySelectedRequest() = scenario {
        val a = place(start("出差"),call("带文件"),call("带行李箱"))
        accept(a)
        freeze(current(a),setOf(rows(a).first().id),undo=true)
        repeat(2) { coordinator.recover() }
        assertEquals(listOf("带行李箱"),saved())
        assertEquals(ExecutionStatus.PartiallyUndone,current(a).executionStatus)
        assertEquals(1,events(a).count { it.kind=="undo_note" })
    }

    @Test fun J027_undoCommittedBeforeReceiptIsNotAppliedTwice() = scenario {
        val a = newDraft("撤销中断")
        accept(a)
        freeze(current(a),undo=true)
        val cid = a.conversationId
        val files = db.sessions.files
        val offset = files.read(cid).offset
        val failPublish = SessionFileStore(files.directory,sync = {
            it.setLength(offset+2)
            throw IOException("撤销后回执发布中断")
        })
        val failure = runCatching {
            SessionStore(failPublish).locked(cid) { SessionOperations(db,clock) { fail(it) }.finish(this) }
        }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertTrue(saved().isEmpty())
        now += 7000L
        repeat(2) { coordinator.recover() }
        assertEquals("undone",rows(a).single().status)
        assertEquals(1,events(a).count { it.kind=="undo_note" })
        assertTrue(db.sessionIndex().receipts().isEmpty())
    }

    @Test fun J028_recoverAfterReceiptPublication() = scenario {
        val a = newDraft("不重复发布")
        accept(a)
        val expected = events(a)
        val op = db.sessions.files.read(a.conversationId).settled.single()
        db.sessions.store.trimCache()
        repeat(2) { coordinator.recover() }
        assertNull(requireNotNull(db.sessionIndex().execution(op)).receipt)
        assertEquals(listOf("不重复发布"),saved())
        assertEquals(expected,events(a))
        assertEquals(1,events(a).count { it.kind=="draft_receipt" })
    }

    @Test fun J029_recoveredCancelCannotBecomeConfirmation() = scenario {
        val a = newDraft("取消后重开")
        assertTrue(coordinator.cancel(a) is InteractionOutcome.Continue)
        db.sessions.store.trimCache()
        coordinator.recover()
        assertTrue(coordinator.confirm(a,setOf(rows(a).single().id)) is InteractionOutcome.AlreadyHandled)
        assertEquals("cancelled",rows(a).single().status)
        assertEquals(1,events(a).count { it.actionKey!=null })
        assertTrue(saved().isEmpty())
    }

    @Test fun J030_expiredUncommittedUndoDoesNotDelete() = scenario {
        val a = newDraft("已经超过五秒")
        accept(a)
        freeze(current(a),undo=true)
        now += 5000L
        assertTrue(runCatching { coordinator.recover() }.exceptionOrNull() is OperationRejected)
        assertEquals(listOf("已经超过五秒"),saved())
        assertEquals("done",rows(a).single().status)
        assertNull(db.sessions.files.read(a.conversationId).pending)
        assertTrue(events(a).none { it.kind=="undo_note" })
    }
}
