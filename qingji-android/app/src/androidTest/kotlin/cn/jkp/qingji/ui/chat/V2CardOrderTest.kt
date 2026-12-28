package cn.jkp.qingji.ui.chat

import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionProposal
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** G001–010 以存储的消息序号作为对照，不把界面的旧排序当真值。 */
class V2CardOrderTest {
    private val cid = "00000000-0000-4000-8000-000000000096"
    private val task = SessionInteraction(id = 77, conversationId = cid, turnId = 1, messageId = 2,
        blockId = "p0", type = "proposal", blocking = true, decisionStatus = "pending",
        executionStatus = "none", batchId = "a", createdTime = 2, updatedTime = 2,
        definition = """{"items":[{"proposalId":12,"tool":"propose_task","targetType":"task","summary":"取拍子"}]}""")
    private val record = SessionProposal(id = 12, conversationId = cid, turnId = 1, requestId = "r12",
        batchId = "a", tool = "propose_task", targetType = "task", status = "placed",
        payload = """{"after":{"title":"取拍子","startTime":"15:00"}}""", createTime = 2, updateTime = 2)
    private fun row(id: Long, text: String?, role: String = "assistant", kind: String = "message") =
        SessionMessage(id = id, conversationId = cid, turnId = 1, seq = id, role = role, kind = kind,
            status = "complete", content = text, createTime = id, updateTime = id)
    private val head = listOf(row(1, "去取拍子", "user"), row(2, "请核对取拍时间。", kind = "tool_call"))
    private fun input(id: Long, text: String) = row(id, text, "user", "interaction_response")
        .copy(interactionId = 77, replyToMessageId = 2)
    private fun response(id: Long, text: String) = row(id, text, kind = "execution_result")
        .copy(interactionId = 77, replyToMessageId = 2)
    private fun view(
        rows: List<SessionMessage>,
        cards: List<SessionInteraction> = listOf(task),
        live: List<SessionProposal> = emptyList(),
        previous: MappedChat = MappedChat(cid, emptyList()),
    ): MappedChat {
        val mapped = previous.update(rows, cards, live.groupBy { requireNotNull(it.batchId) })
        assertEquals(rows.filterNot { it.role == "tool" }.map { it.id }, mapped.entries.map { it.id })
        assertEquals(cards.filter { card -> rows.any { it.id == card.messageId } }.map { it.id }.sorted(),
            mapped.entries.flatMap { it.blocks }.filterIsInstance<ChatBlock.Proposal>().map { it.interaction.id }.sorted())
        return mapped
    }
    private fun MappedChat.card() = entries.flatMap { it.blocks }.filterIsInstance<ChatBlock.Proposal>().single()

    @Test fun g001TimeRevisionReusesMessageAndBlock() {
        val old = view(head, live = listOf(record))
        val updated = record.copy(payload = record.payload.replace("15:00", "17:00"), updateTime = 3)
        val rows = head + input(3, "改成下午五点") + response(4, "开始改为 17:00")
        val next = view(rows, listOf(task.copy(revision = 2)), listOf(updated), old)
        assertEquals(old.card().id, next.card().id)
        assertEquals(updated, next.card().live.single())
        assertEquals(2, next.card().interaction.revision)
        assertEquals("开始改为 17:00", next.entries.last().content)
    }

    @Test fun g002FailureRetainsOriginalDataAndProse() {
        val rows = head + input(3, "改到25:99") + response(4, "时间无效，草稿未改")
        val result = view(rows, live = listOf(record))
        val blocks = result.entries[1].blocks
        assertEquals("请核对取拍时间。", (blocks.first() as ChatBlock.Text).text)
        assertEquals(record, (blocks.last() as ChatBlock.Proposal).live.single())
        assertEquals("时间无效，草稿未改", result.entries.last().content)
    }

    @Test fun g003QuestionWithoutFeedbackStillFollowsItsCard() {
        val pending = view(head + input(3, "？"))
        assertEquals("？", pending.entries.last().content)
        assertEquals(2L, pending.entries.last().replyTo)
        assertTrue(pending.entries.last().user)
    }

    @Test fun g004VerificationThenNewTopicDoesNotRebindOriginal() {
        val rows = head + input(3, "保存了吗") + response(4, "还在等确认") +
            row(5, "今天花了多少", "user").copy(turnId = 2) + row(6, "还没有支出").copy(turnId = 2)
        val result = view(rows)
        assertEquals(2L, result.card().interaction.messageId)
        assertNull(result.entries.last().replyTo)
        assertEquals("还没有支出", result.entries.last().content)
    }

    @Test fun g005ConfirmationAfterCorrectionKeepsDecisionAndRealLink() {
        val decision = input(5, "确认添加").copy(actionKey = "confirm")
        val receipt = row(6, "已保存").copy(payload = """{"recordType":"task","recordLink":9}""")
        val rows = head + input(3, "标题改为领拍子") + response(4, "已更新") + decision + receipt
        val card = task.copy(decisionStatus = "confirmed", executionStatus = "succeeded", responseMessageId = 5)
        val result = view(rows, listOf(card))
        assertEquals("确认添加", result.entries[4].content)
        assertEquals(9L, (result.entries.last().blocks.single() as ChatBlock.Text).link?.id)
        assertTrue(result.card().live.isEmpty())
    }

    @Test fun g006CancelDoesNotDeleteEarlierCorrections() {
        val rows = head + input(3, "不是这个时间") + response(4, "想改到几点？") +
            input(5, "不保存了").copy(actionKey = "cancel")
        val cancelled = task.copy(decisionStatus = "cancelled", responseMessageId = 5)
        val result = view(rows, listOf(cancelled))
        assertEquals("不保存了", result.entries.last().content)
        assertEquals("已取消", statusLabel(result.card().interaction))
        assertEquals("取拍子", result.card().items.single().summary)
    }

    @Test fun g007UndoKeepsConfirmationReceiptAndAction() {
        val card = task.copy(decisionStatus = "confirmed", executionStatus = "undone", responseMessageId = 3)
        val rows = head + input(3, "确认添加").copy(actionKey = "yes") + row(4, "添加成功") +
            input(5, "撤销").copy(actionKey = "undo", kind = "action_response") + response(6, "已撤销")
        val result = view(rows, listOf(card))
        assertEquals("已撤销", statusLabel(result.card().interaction))
        assertEquals(listOf("确认添加", "添加成功", "撤销", "已撤销"), result.entries.takeLast(4).map { it.content })
    }

    @Test fun g008TwoDraftsOldOneChangesWithoutMovingEither() {
        val other = task.copy(id = 88, messageId = 4, turnId = 2, batchId = "b")
        val rows = head + row(3, "再加一项", "user").copy(turnId = 2) +
            row(4, null, kind = "tool_call").copy(turnId = 2)
        val initial = view(rows, listOf(task, other))
        val changed = view(rows + input(5, "改第一张的备注"), listOf(other, task.copy(revision = 3)), previous = initial)
        assertEquals(3, (changed.entries[1].blocks.last() as ChatBlock.Proposal).interaction.revision)
        assertEquals(other, (changed.entries[3].blocks.single() as ChatBlock.Proposal).interaction)
    }

    @Test fun g009LateDeliveryDoesNotHideLatestFeedback() {
        val rows = head + input(3, "时间晚一点") +
            row(4, null, "tool", "tool_call").copy(payload =
                JSONObject().put("content", """{"refs":[],"items":[]}""").toString()) +
            response(5, "暂未保存") + row(6, "网络失败").copy(turnId = 2)
        val partial = view(rows.dropLast(2))
        val full = view(rows, previous = partial)
        assertEquals(listOf("暂未保存", "网络失败"), full.entries.takeLast(2).map { it.content })
        assertEquals(listOf(1L, 2L, 3L, 5L, 6L), full.entries.map { it.id })
    }

    @Test fun g010OrphanedFeedbackMustNotMaterializeAnExtraCard() {
        val suffix = listOf(input(3, "多留一点时间"), response(4, "尚未保存"))
        val tail = view(suffix)
        val restored = view(head + suffix, previous = tail)
        assertEquals(2, tail.entries.size)
        assertEquals(2L, restored.card().interaction.messageId)
        assertEquals(view(head + suffix).entries, restored.entries)
    }
}
