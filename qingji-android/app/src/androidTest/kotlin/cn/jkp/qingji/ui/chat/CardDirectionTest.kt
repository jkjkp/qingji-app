package cn.jkp.qingji.ui.chat

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import cn.jkp.qingji.agent.loop.ConversationLoopFixture
import cn.jkp.qingji.agent.loop.assistant
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.ui.theme.QingjiTheme
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** 只构造已完成操作的会话快照，避免与执行或确认混在一起。按实际分页路径冷读并渲染。 */
class CardDirectionTest : ConversationLoopFixture() {
    @get:Rule val compose = createComposeRule()

    private suspend fun history(restore: Boolean, old: Boolean, mismatched: Boolean = false) {
        val t = turns.checkpoint(input("切换取书的完成状态"), "terminal", listOf(assistant("操作结果")))
        val cid = t.conversationId
        val owner = messages(t).single { it.role == "assistant" }
        val data = JSONObject().put("draftProtocol", 3)
            .put("before", JSONObject().put("title", "取书").put("completed", if (restore) now else null))
            .put("after", JSONObject().put("title", "取书").put("undone", restore))
        val saved = db.sessions.change(cid, clock) {
            val row = SessionProposal(conversationId = cid, turnId = t.id, requestId = "completion",
                tool = "complete_task", targetType = "task", targetId = 19, payload = data.toString(),
                status = "done", batchId = "group", createTime = now, updateTime = now)
            val id = insert(row)
            val card = interactions.createProposal(this, owner.id, "p0", "group", listOf(row.copy(id = id)))
            val definition = JSONObject(card.definition)
            if (old) {
                val item = definition.getJSONArray("items").getJSONObject(0)
                item.put("action", "").put("summary", "完成待办\n标题  取书")
                if (mismatched) item.put("targetId", 77)
            }
            val response = JSONObject().put("source", "auto").put("selected", JSONArray().put(id))
            card.copy(definition = definition.toString(), executionStatus = "succeeded", decisionStatus = "confirmed",
                response = response.toString(), resolvedTime = now).also { record(it) }
        }
        db.sessions.store.trimCache()
        val page = turns.historyPage(cid, null, 30)
        val entry = mapMessages(page.messages, page.interactions, emptyMap()).single { it.id == owner.id }
        val block = entry.blocks.filterIsInstance<ChatBlock.Proposal>().single()
        assertEquals(saved.id, block.interaction.id)
        val actions = ChatActions({}, { _, _ -> error("不能重新确认") }, {}, { _, _ -> }, null, {}, { _, _ -> })
        compose.setContent { QingjiTheme(darkTheme = false) { ChatMessageItem(entry, false, false, actions) } }
        val inCard = hasAnyAncestor(hasTestTag("proposal-card"))
        compose.onNode(hasText("取书") and inCard).assertExists()
        compose.onAllNodes(inCard and hasClickAction()).assertCountEquals(0)
        val expected = when {
            mismatched -> "操作成功"
            restore -> "已恢复为未完成"
            else -> "已完成"
        }
        compose.onNode(hasText("自动执行 · " + expected) and inCard).assertIsDisplayed()
        if (restore) compose.onNode(hasText("完成待办") and inCard).assertDoesNotExist()
        if (!old) {
            val item = JSONObject(saved.definition).getJSONArray("items").getJSONObject(0)
            assertEquals(if (restore) "undo_completion" else "complete", item.getString("action"))
        }
        assertEquals(saved, card(t))
        assertEquals(1, messages(t).count { it.role == "user" })
        assertTrue(taskList().isEmpty())
    }

    @Test fun restoredSnapshotDoesNotAnnounceCompletion() = scenario { history(true, false) }
    @Test fun ordinaryCompletionRemainsDistinct() = scenario { history(false, false) }
    @Test fun legacyHistoryUsesTheMatchingProposalWithoutMutatingIt() = scenario { history(true, true) }
    @Test fun differentTargetCannotSupplyTheDirectionOfAnOldCard() = scenario { history(true, true, true) }
}
