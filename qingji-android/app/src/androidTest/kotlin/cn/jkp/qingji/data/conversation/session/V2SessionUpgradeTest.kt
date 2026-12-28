package cn.jkp.qingji.data.conversation.session

import cn.jkp.qingji.agent.loop.message
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.ToolCallInput
import cn.jkp.qingji.data.database.SessionBackup
import cn.jkp.qingji.domain.interaction.DecisionStatus
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class V2SessionUpgradeTest : V2DraftFixture() {
    @Test fun J031_legacyHandEditSurvivesUpgrade() = scenario {
        val a = newDraft("修改前",config="{}")
        proposals.revise(rows(a).single(),mapOf("title" to "修改后"))
        val edited = current(a)
        val updated = proposals.suspendDraft(edited)
        val restored = proposals.restoreDraft(updated)
        assertEquals("修改后",fields(a).getString("title"))
        assertEquals(edited.revision+2,restored.revision)
        assertEquals(a.messageId,restored.messageId)
        assertEquals(1,events(a).count { it.role=="tool" })
    }

    @Test fun J032_legacyBatchDoesNotLosePartialSelection() = scenario {
        val a = place(start("两项旧待办",config="{}"),call("早班"),call("晚班"))
        val restored = proposals.restoreDraft(proposals.suspendDraft(a))
        val selected = rows(a).last().id
        coordinator.confirm(restored,setOf(selected))
        val history = events(a)
        assertEquals(2,history.count { it.role=="tool" })
        assertEquals(1,history.count { it.kind=="draft_receipt" })
        assertEquals(listOf("晚班"),saved())
        assertEquals(listOf("cancelled","done"),rows(a).map { it.status })
    }

    @Test fun J033_legacyCancelledRemainsReadOnly() = scenario {
        val a = newDraft("旧取消",config="{}")
        proposals.resolve(a.conversationId,a.batchId!!,emptySet())
        finish(a)
        val before = current(a)
        val b = newDraft("新任务",a.conversationId)
        db.sessions.store.trimCache()
        assertEquals(before,current(a))
        assertEquals(DecisionStatus.Cancelled,current(a).decisionStatus)
        rejected { proposals.restoreDraft(before) }
        assertEquals(b,proposals.pendingDrafts(a.conversationId).single().card)
        assertTrue(saved().isEmpty())
    }

    @Test fun J034_oldAskClosedBeforeFreeTextChangeOfTopic() = scenario {
        val t = start("充值",config="{}")
        val raw = """{"question":"记一笔还是建待办？","options":["记账","建待办"]}"""
        val call = ToolCall("legacy","ask_user",raw)
        proposals.ask(t,ToolCallInput(call.id,call.name,raw),Completion.Success("",listOf(call),"tool_calls").message())
        val ask = cards.pending(t.conversationId).single()
        db.sessions.store.trimCache()
        val next = start("另外明天提醒我买米",t.conversationId)
        val rows = events(ask)
        assertEquals(DecisionStatus.Superseded,current(ask).decisionStatus)
        assertEquals("legacy",rows.single { it.role=="tool" }.toolCallId)
        assertTrue(rows.single { it.role=="tool" }.seq<rows.last().seq)
        assertEquals(next.id,rows.last().turnId)
        assertTrue(saved().isEmpty())
    }

    @Test fun J035_lostOriginalReferenceCannotBeRebound() = scenario {
        val a = newDraft("应保留旧提案",config="{}")
        val request = events(a).first { it.role=="user" }
        val stale = a.copy(messageId=request.id)
        rejected { proposals.suspendDraft(stale) }
        assertEquals(a,current(a))
        assertTrue(events(a).none { it.role=="tool" })
        assertTrue(saved().isEmpty())
    }

    @Test fun J036_interruptedBackupRestoreMixedProtocolVersions() = scenario {
        val legacy = newDraft("旧协议",config="{}")
        val draft = newDraft("新协议")
        val paused = proposals.suspendDraft(draft)
        var interrupt = true
        val backup = SessionBackup(db,{ JSONObject() },{ if (interrupt) throw IOException("恢复偏好前中断") })
        val output = ByteArrayOutputStream()
        backup.export(output)
        val outcome = runCatching { backup.restore(output.toByteArray().inputStream()) }.exceptionOrNull()
        assertTrue(outcome is IOException)
        interrupt = false
        repeat(2) { backup.resume() }
        assertEquals(legacy,current(legacy))
        assertEquals(paused,current(draft))
        assertTrue(events(legacy).none { it.role=="tool" })
        assertEquals(1,events(draft).count { it.role=="tool" })
        assertTrue(saved().isEmpty())
    }

    @Test fun J037_futureHeaderPreservesFileForNewerClient() = scenario {
        val a = newDraft("保留未知版本")
        val files = db.sessions.files
        val file = files.file(a.conversationId)
        val source = file.readText()
        val header = JSONObject(source.substringBefore('\n')).put("v",999)
        val future = header.toString()+"\n"+source.substringAfter('\n')
        file.writeText(future)
        val warnings = mutableListOf<String>()
        SessionIndexReconciler(files,db.sessionIndex()) { warnings.add(it) }.reconcile()
        assertEquals("unsupported",db.sessionIndex().all().single().status)
        assertTrue(warnings.isNotEmpty())
        assertEquals(future,file.readText())
    }

    @Test fun J038_replaySameCommittedFrameOnlyOnce() = scenario {
        val a = newDraft("原卡")
        val file = db.sessions.files.file(a.conversationId)
        val initial = file.length().toInt()
        val parked = proposals.suspendDraft(a)
        val duplicate = file.readBytes().drop(initial).toByteArray()
        file.appendBytes(duplicate)
        val state = db.sessions.files.read(a.conversationId)
        assertEquals(parked,state.interactions.values.single())
        assertEquals(1,state.proposals.size)
        assertEquals(1,state.messages.values.count { it.role=="tool" })
        assertNull(state.pending)
    }

    @Test fun J039_mixedSessionReplayPreservesAllUserActions() = scenario {
        val a = newDraft("旧任务",config="{}")
        proposals.resolve(a.conversationId,a.batchId!!,setOf(rows(a).single().id))
        finish(a)
        val b = newDraft("新任务",a.conversationId)
        coordinator.cancel(b)
        finish(b)
        db.sessions.store.trimCache()
        val state = db.sessions.files.read(a.conversationId)
        assertEquals(2,state.messages.values.count { it.role=="tool" })
        assertEquals(1,state.messages.values.count { it.kind=="draft_receipt" })
        assertEquals(2,state.messages.values.mapNotNull { it.actionKey }.toSet().size)
        assertTrue(proposals.pendingDrafts(a.conversationId).isEmpty())
        assertEquals(listOf("旧任务"),saved())
    }

    @Test fun J040_rebuildIndexAfterLegacyWaitingBecameDetached() = scenario {
        val a = newDraft("未处理",config="{}")
        val dao = db.sessionIndex()
        val stale = dao.all().single()
        assertEquals(a.turnId,stale.pendingTurn)
        val parked = proposals.suspendDraft(a)
        dao.put(stale)
        SessionIndexReconciler(db.sessions.files,dao) { fail(it) }.reconcile()
        val current = dao.all().single()
        assertNull(current.pendingTurn)
        assertFalse(turns.pending().any { it.conversationId==a.conversationId })
        assertNotEquals(stale.lastTxId,current.lastTxId)
        val encoded = SessionCodec.encode(parked,UUID.randomUUID().toString())
        assertEquals(parked,SessionCodec.decode(a.conversationId,encoded))
    }
}
