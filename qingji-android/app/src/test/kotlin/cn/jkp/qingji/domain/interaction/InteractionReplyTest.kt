package cn.jkp.qingji.domain.interaction

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InteractionReplyTest {
    private val book = ReplyFact("propose_entry", "entry")
    private val task = ReplyFact("propose_task", "task")
    private val idea = ReplyFact("propose_idea", "idea")

    @Test fun confirmWordingFollowsOperation() {
        assertEquals("确认记账", replyText(InteractionAction.Confirm, listOf(book), 1))
        assertEquals("确认添加待办", replyText(InteractionAction.Confirm, listOf(task), 1))
        assertEquals("保存这条想法", replyText(InteractionAction.Confirm, listOf(idea), 1))
        assertEquals("确认修改", replyText(InteractionAction.Confirm, listOf(ReplyFact("propose_edit", "entry")), 1))
        assertEquals("确认删除这笔账单", replyText(InteractionAction.Confirm, listOf(ReplyFact("propose_delete", "entry")), 1))
        assertEquals("确认完成待办", replyText(InteractionAction.Confirm, listOf(ReplyFact("complete_task", "task")), 1))
        assertEquals("确认添加类别",
            replyText(InteractionAction.Confirm, listOf(ReplyFact("propose_label", "category", "create")), 1))
        assertEquals("确认修改标签",
            replyText(InteractionAction.Confirm, listOf(ReplyFact("propose_label", "tag", "rename")), 1))
        assertEquals("确认删除类别",
            replyText(InteractionAction.Confirm, listOf(ReplyFact("propose_label", "category", "delete")), 1))
    }

    @Test fun batchWordingUsesSelectedCount() {
        assertEquals("确认修改 1 笔",replyText(InteractionAction.Confirm,List(4){ReplyFact("propose_edit","entry")},1))
        assertEquals("确认添加 1 项",replyText(InteractionAction.Confirm,listOf(book,task),1))
        assertEquals("确认添加 2 项", replyText(InteractionAction.Confirm, listOf(book, task), 2))
        assertEquals("确认删除所选 2 项",
            replyText(InteractionAction.Confirm, List(2) { ReplyFact("propose_delete", "entry") }, 2))
        assertEquals("确认完成所选 2 项",
            replyText(InteractionAction.Confirm, List(2) { ReplyFact("complete_task", "task") }, 2))
        assertEquals("确认删除所选 2 项",
            replyText(InteractionAction.Confirm, List(2) { ReplyFact("propose_label", "category", "delete") }, 2))
    }

    @Test fun cancelAndAnswersBecomeUserMessages() {
        assertEquals("取消", replyText(InteractionAction.Cancel, listOf(book), 0))
        assertEquals("下周五", replyText(InteractionAction.Respond, emptyList(), 0, " 下周五 "))
        assertEquals("和上个月对比一下", replyText(InteractionAction.SendMessage, emptyList(), 0, "和上个月对比一下"))
        assertEquals("撤销刚才的操作", replyText(InteractionAction.Undo, emptyList(), 0))
    }

    @Test fun viewOnlyActionsProduceNoMessage() {
        assertNull(replyText(InteractionAction.OpenEditor, listOf(book), 1))
        assertNull(replyText(InteractionAction.Expand, emptyList(), 0))
        assertNull(replyText(InteractionAction.UpdateComponent, emptyList(), 0))
        assertNull(replyText(InteractionAction.OpenPage, emptyList(), 0))
        assertNull("空白回答不应产生用户消息", replyText(InteractionAction.Respond, emptyList(), 0, "   "))
    }

    @Test fun resolvedStatusesCoverDecisionAndExecution() {
        assertEquals(setOf("answered", "confirmed", "cancelled", "skipped", "superseded", "expired"), DecisionStatus.resolved)
    }
}
