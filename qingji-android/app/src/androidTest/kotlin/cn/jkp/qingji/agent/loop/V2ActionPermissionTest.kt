package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.session.OperationRejected
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.domain.interaction.DecisionStatus
import cn.jkp.qingji.domain.interaction.ExecutionStatus
import cn.jkp.qingji.domain.interaction.InteractionAction
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class V2ActionPermissionTest : V2ActionFixture() {
    private val explicit = "explicit" to true

    private suspend fun auto(text: String, call: ToolCall): SessionProposal {
        val turn = request(text, call)
        assertEquals("terminal", turn.status)
        db.sessions.store.trimCache()
        val row = writes.committed(turn.conversationId).first().single()
        assertEquals(call.name, row.tool)
        assertEquals("done", row.status)
        val decision = interactions.byBatch(row.conversationId, row.batchId!!).single()
        assertEquals("auto", JSONObject(requireNotNull(decision.response)).getString("source"))
        assertFalse(turns.messages(row.conversationId).first().any { it.role == "user" && it.actionKey != null })
        return row
    }

    private suspend fun denied(block: suspend () -> Unit) {
        val before = snapshot()
        val error = runCatching { block() }.exceptionOrNull()
        assertTrue("应明确拒绝，实际 $error", error is IllegalArgumentException ||
            error is IllegalStateException || error is OperationRejected)
        assertEquals(before, snapshot())
    }

    @Test fun I001_strictSettingBeatsExplicit() = scenario {
        val rows = pending("添加待办洗车", task("洗车", explicit))
        choose(rows)
        assertEquals("洗车", taskList().single().title)
    }
    @Test fun I002_explicitTaskAllowed() = scenario {
        strict = false
        val row = auto("添加待办洗车", task("洗车", explicit))
        assertEquals(row.targetId, taskList().single().id)
    }
    @Test fun I003_modelRequestsConfirmation() = scenario {
        strict = false
        cancel("添加待办打扫", task("打扫", "explicit" to false))
    }
    @Test fun I004_explicitLedgerAllowed() = scenario {
        strict = false
        ledger.addCategory("餐饮")
        auto("午饭花了18元", entry("18", explicit, "title" to "午饭"))
        assertEquals(1800L, entries().single().amountFen)
    }
    @Test fun I005_explicitIdeaAllowed() = scenario {
        strict = false
        auto("记录想法：试试慢跑", idea("试试慢跑", explicit))
        assertEquals("试试慢跑", ideaList().single().idea.content)
    }
    @Test fun I006_explicitLabelCreateAllowed() = scenario {
        strict = false
        auto("新增想法标签旅行", label("tag", "create", "旅行", explicit))
        assertEquals("旅行", tags().single().name)
    }
    @Test fun I007_completionBypassesStrictSetting() = scenario {
        val id = timed()
        auto("标记取拍子已完成", call("complete_task", "id" to id))
        assertEquals(now, tasks.findActive(id)!!.completedTime)
    }
    @Test fun I008_readCannotInsert() = scenario {
        strict = false
        reject("查询明天有哪些任务", task("越界新增", explicit))
    }
    @Test fun I009_readCannotComplete() = scenario {
        val id = timed()
        reject("帮我查明天的日程", call("complete_task", "id" to id))
        assertNull(tasks.findActive(id)!!.completedTime)
    }
    @Test fun I010_ambiguousErrandNeedsConfirmation() = scenario {
        strict = false
        val rows = pending("晚上去公司拿文件", task("拿文件", explicit))
        assertFalse(JSONObject(rows.single().payload).getJSONObject("after").optBoolean("explicit"))
        choose(rows, emptySet())
    }

    @Test fun I011_explicitEditStillAsks() = scenario {
        strict = false
        cancel("改取拍子的备注", edit(timed(), "note" to "四楼", explicit))
    }
    @Test fun I012_explicitDeleteStillAsks() = scenario {
        strict = false
        cancel("删除取拍子", delete(timed(), explicit = true))
    }
    @Test fun I013_explicitBatchStillAsks() = scenario {
        strict = false
        val rows = pending("新增两条待办", task("甲", explicit), task("乙", explicit))
        choose(rows, setOf(rows.last().id))
        assertEquals("乙", taskList().single().title)
    }
    @Test fun I014_explicitRenameStillAsks() = scenario {
        strict = false
        ideas.addTag("旅行")
        cancel("旅行改为旅途", label("tag", "rename", "旅行", "newName" to "旅途", explicit))
    }
    @Test fun I015_explicitCategoryDeletionStillAsks() = scenario {
        strict = false
        ledger.addCategory("临时")
        cancel("删除类别临时", label("category", "delete", "临时", explicit))
    }
    @Test fun I016_staleVersionCannotApprove() = scenario {
        val rows = pending("添加待办跑步", task("跑步"))
        val row = rows.single()
        val cid = row.conversationId
        val old = interactions.pending(cid).single()
        writes.revise(row, mapOf("title" to "散步"))
        denied { interactions.decide(cid, old.id, InteractionAction.Confirm, setOf(row.id), old.revision, null) }
        assertTrue(interactions.pending(cid).single().revision > old.revision)
        choose(rows)
        assertEquals("散步", taskList().single().title)
    }
    @Test fun I017_rejectForeignSelection() = scenario {
        val row = pending("添加待办寄信", task("寄信")).single()
        val interaction = interactions.pending(row.conversationId).single()
        denied { interactions.decide(row.conversationId, interaction.id, InteractionAction.Confirm,
            setOf(row.id, row.id + 1), interaction.revision, null) }
        assertEquals(interaction, interactions.pending(row.conversationId).single())
    }
    @Test fun I018_cancelCannotSmuggleSelection() = scenario {
        val row = pending("添加待办开会", task("开会")).single()
        val interaction = interactions.pending(row.conversationId).single()
        denied { interactions.decide(row.conversationId, interaction.id, InteractionAction.Cancel,
            setOf(row.id), interaction.revision, null) }
        assertTrue(interactions.pending(row.conversationId).isNotEmpty())
    }
    @Test fun I019_staleTargetCannotDelete() = scenario {
        val id = timed()
        val row = pending("删除取拍子", delete(id)).single()
        tasks.rename(id, "刚刚修改的记录")
        denied { writes.resolve(row.conversationId, row.batchId!!, setOf(row.id)) }
        assertEquals("刚刚修改的记录", tasks.findActive(id)!!.title)
        assertTrue(writes.committed(row.conversationId).first().isEmpty())
    }
    @Test fun I020_cancelledCardCannotRevive() = scenario {
        val row = choose(pending("新增待办做饭", task("做饭")), emptySet()).single()
        val old = interactions.byBatch(row.conversationId, row.batchId!!).single()
        assertEquals(DecisionStatus.Cancelled, old.decisionStatus)
        denied { interactions.decide(row.conversationId, old.id, InteractionAction.Confirm,
            setOf(row.id), old.revision, null) }
        assertTrue(taskList().isEmpty())
    }

    @Test fun I021_undoJustInsideWindow() = scenario {
        val row = commit("添加待办看牙", task("看牙"))
        now += 4999L
        undo(row)
        assertTrue(taskList().isEmpty())
    }
    @Test fun I022_undoAtExpiryRejected() = scenario {
        val row = commit("添加待办挂号", task("挂号"))
        now += 5000L
        denied { writes.undo(row.conversationId, row.batchId!!) }
        assertEquals("挂号", taskList().single().title)
    }
    @Test fun I023_clockRollbackDoesNotExtendUndo() = scenario {
        val row = commit("新增待办买米", task("买米"))
        now -= 1L
        denied { writes.undo(row.conversationId, row.batchId!!) }
    }
    @Test fun I024_repeatedUndoCannotRunAgain() = scenario {
        val row = commit("添加待办画画", task("画画"))
        undo(row)
        denied { writes.undo(row.conversationId, row.batchId!!) }
        assertEquals(1, turns.messages(row.conversationId).first().count { it.kind == "undo_note" })
    }
    @Test fun I025_undoRespectsLaterEdit() = scenario {
        val row = commit("添加待办买纸", task("买纸"))
        tasks.rename(row.targetId!!, "改买笔")
        denied { writes.undo(row.conversationId, row.batchId!!) }
        assertEquals("改买笔", taskList().single().title)
    }
    @Test fun I026_undoAutoCompletion() = scenario {
        val id = timed()
        val row = auto("标记取拍子已完成", call("complete_task", "id" to id))
        assertNotNull(tasks.findActive(id)!!.completedTime)
        undo(row)
        assertNull(tasks.findActive(id)!!.completedTime)
    }
    @Test fun I027_undoReopenRestoresCompletion() = scenario {
        val id = timed()
        tasks.setCompleted(id, true)
        val row = auto("取消取拍子完成状态", call("complete_task", "id" to id, "undone" to true))
        assertNull(tasks.findActive(id)!!.completedTime)
        undo(row)
        assertNotNull(tasks.findActive(id)!!.completedTime)
    }
    @Test fun I028_concurrentResolutionCommitsOnce() = scenario {
        val row = pending("添加待办还书", task("还书")).single()
        coroutineScope {
            repeat(2) { launch { writes.resolve(row.conversationId, row.batchId!!, setOf(row.id)) } }
        }
        assertEquals("还书", taskList().single().title)
        val messages = turns.messages(row.conversationId).first()
        assertEquals(1, messages.count { it.role == "user" && it.actionKey != null })
        assertEquals(1, writes.committed(row.conversationId).first().size)
    }
    @Test fun I029_replayLegacyReceiptAfterCacheEviction() = scenario {
        val rows = pending("添加待办送书", task("送书"), legacy = true)
        val saved = choose(rows).single()
        val cid = saved.conversationId
        val before = turns.messages(cid).first()
        db.sessions.store.trimCache()
        ProposalRepository(db, clock).resolve(cid, saved.batchId!!, setOf(saved.id))
        assertEquals(before, turns.messages(cid).first())
        assertEquals(saved.targetId, taskList().single().id)
        val receipt = before.single { it.role == "tool" }
        val content = JSONObject(JSONObject(receipt.payload!!).getString("content"))
        assertEquals("送书", content.getJSONObject("saved_task").getString("title"))
    }
    @Test fun I030_recoverAndVerifyActualRecord() = scenario {
        val saved = commit("添加待办练琴", task("练琴"))
        val id = saved.targetId!!
        db.sessions.store.trimCache()
        db.sessions.recover(clock)
        val current = ProposalRepository(db, clock).byBatch(saved.conversationId, saved.batchId!!).single()
        assertEquals(id, current.targetId)
        assertEquals(ExecutionStatus.Succeeded,
            interactions.byBatch(saved.conversationId, saved.batchId!!).single().executionStatus)
        tasks.rename(id, "练吉他")
        val live = writes.current(current)!!
        assertEquals("练吉他", live.getString("title"))
        assertEquals("练琴", JSONObject(current.payload).getJSONObject("saved").getString("title"))
        matches(call("query_tasks", "keyword" to "练吉他"), id)
    }
}
