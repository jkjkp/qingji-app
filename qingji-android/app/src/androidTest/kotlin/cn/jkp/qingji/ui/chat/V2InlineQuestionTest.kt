package cn.jkp.qingji.ui.chat

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.domain.interaction.reminderAnswer
import cn.jkp.qingji.ui.theme.QingjiTheme
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDateTime

/** 真实映射与组件，合成消息和点击接收器。问答永远不能代替业务确认。 */
class V2InlineQuestionTest {
    @get:Rule val compose = createComposeRule()
    private val cid = "00000000-0000-4000-8000-000000000099"
    private val request = "明天去拿拍子，下午3点后，晚饭时间提醒"
    private val correction = "不是让你在备注中添加，提醒，是让你设置提醒"
    private val after = JSONObject("""{"title":"拿拍子","startDate":"2026-12-28","startTime":"15:00"}""")
    private val now = LocalDateTime.of(2026, 12, 27, 12, 8)
    private val question = requireNotNull(reminderAnswer(after, "晚饭时间提醒", now))
    private val choice = requireNotNull(reminderAnswer(after, "晚上六点", now, question.pending))
    private val proposal = SessionProposal(id = 7, conversationId = cid, turnId = 1, requestId = "r7",
        tool = "propose_task", targetType = "task", status = "placed", batchId = "test", createTime = 1, updateTime = 1,
        payload = JSONObject().put("after", after).toString())
    private val card = SessionInteraction(id = 6, conversationId = cid, turnId = 1, messageId = 2, blockId = "demo",
        type = "proposal", blocking = false, decisionStatus = "pending", executionStatus = "idle", batchId = "test",
        definition = "{}", createdTime = 1, updatedTime = 1)
    private var messages by mutableStateOf(emptyList<ChatEntry>())
    private var sent: String? = null
    private var answered: Pair<Long,String>? = null
    private var confirmed: Set<Long>? = null
    private val actions = ChatActions(
        send = { sent = it }, confirm = { item, ids -> assertEquals(card.id, item.id); confirmed = ids },
        cancel = { error("不应取消") }, respond = { item, value -> answered = item.id to value },
        edit = { _, _, _ -> error("不应直接保存") }, retry = {}, open = { _, _ -> },
    )

    private fun message(id: Long, text: String?, user: Boolean = false) =
        SessionMessage(id = id, conversationId = cid, turnId = 1, seq = id,
            role = if (user) "user" else "assistant", kind = "message", status = "complete",
            content = text, createTime = id, updateTime = id)

    private fun entries(rows: List<SessionMessage>, item: SessionInteraction, live: SessionProposal? = null) =
        MappedChat(cid, emptyList()).update(rows, listOf(item), mapOf("test" to listOfNotNull(live))).entries

    private fun show(initial: List<ChatEntry>) {
        messages = initial
        compose.setContent {
            var text by remember { mutableStateOf("") }
            QingjiTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize().testTag("conversation")) {
                    Column {
                        ChatTopBar("拿拍子", false, rememberLazyListState(), {}, {})
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            messages.forEach { entry ->
                                key(entry.id) { ChatMessageItem(entry, false, false, actions, entry.user && entry.id > 1) }
                            }
                        }
                        ChatComposer({ text }, { text = it }, false, true, false, actions.composeMessage, {},
                            modifier = Modifier.padding(12.dp))
                    }
                }
            }
        }
    }

    private fun shot(name: String) {
        for (term in listOf("草稿", "暂存", "定位", "继续修改", "选择要调整的项目", "待确认")) {
            compose.onAllNodesWithText(term, substring = true).assertCountEquals(0)
        }
        compose.onNodeWithTag("chat-draft-panel").assertDoesNotExist()
        compose.onNodeWithContentDescription("返回原处").assertDoesNotExist()
        val image = compose.onNodeWithTag("conversation").captureToImage().asAndroidBitmap()
        val dir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        File(dir, "v2-draft-$name.png").outputStream().use {
            assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    @Test fun dinnerTimeAnswerAddsOnlyTheFixedAlertAndKeepsTheBoundary() {
        val next = JSONObject(after.toString()).put("reminderPlan", choice.fields.getValue("reminderPlan"))
            .put("startReminder",false).put("dueReminder",false)
        val prompt = "明天 15:00 后去拿拍子。" + question.question
        val rows = listOf(message(1,request,true),message(2,prompt),message(3,"晚上六点",true),
            message(4,null).copy(kind="tool_call"))
        show(entries(rows, card.copy(messageId=4), proposal.copy(payload=JSONObject().put("after",next).toString())))
        compose.onNodeWithText("18:00",substring=true).assertExists()
        compose.onNode(hasText("15:00",substring=true) and hasAnyAncestor(hasTestTag("proposal-card"))).assertExists()
        compose.onNode(hasText("截止",substring=true) and hasAnyAncestor(hasTestTag("proposal-card"))).assertDoesNotExist()
        compose.onNodeWithText("确认添加").assertIsEnabled()
        assertNull(confirmed)
    }

    @Test fun legacyDinnerChoiceStillAttachesToTheCorrectMessage() {
        val prompt = "明天 15:00 后去拿拍子。" + question.question
        val choice = cn.jkp.qingji.domain.interaction.ReminderAnswer(
            question="18:00 要设为开始还是截止？",
            options=listOf("改为 18:00 开始并提醒","设为 18:00 截止并提醒","保留 15:00 开始，不提醒"))
        val rows = listOf(message(1, request, true), message(2, prompt),
            message(3, "晚上六点", true), message(4, choice.question).copy(kind = "tool_call"))
        val options = JSONArray(choice.options.mapIndexed { index, value ->
            JSONObject().put("id", "o$index").put("label", value)
        })
        val ask = card.copy(type = "choice", id = 8, messageId = 4, blocking = true, batchId = null,
            definition = JSONObject().put("question", choice.question).put("options", options).toString())
        show(entries(rows, ask))
        compose.onNodeWithText(prompt).assertIsDisplayed()
        compose.onAllNodesWithText(choice.question).assertCountEquals(1)
        compose.onNodeWithTag("proposal-card").assertDoesNotExist()
        compose.onNodeWithText("确认添加").assertDoesNotExist()
        val target = "设为 18:00 截止并提醒"
        val button = compose.onNode(hasText(target) and hasAnyAncestor(hasTestTag("chat-assistant-4")))
        button.assertHasClickAction().assertIsDisplayed()
        shot("question")
        button.performClick()
        assertEquals(ask.id to target, answered)
        assertNull(confirmed)
        assertNull(sent)
    }

    @Test fun oldReminderCorrectionCanBeAnsweredInPlainTextAndRestoresOnlyTheOriginalAction() {
        val pending = proposal.copy(payload = JSONObject(proposal.payload).put("pendingReminder", question.pending).toString())
        val rows = listOf(message(1, request, true), message(2, null).copy(kind = "tool_call"),
            message(3, correction, true), message(4, question.question).copy(replyToMessageId = 2))
        show(entries(rows, card, pending))
        compose.onNodeWithText("待补充提醒时间").assertIsDisplayed()
        compose.onNodeWithText("确认添加").assertDoesNotExist()
        compose.onNodeWithText("取消").assertIsEnabled()
        compose.onNodeWithText("备注").assertDoesNotExist()
        compose.onNodeWithContentDescription("移除引用").assertDoesNotExist()
        val cardView = compose.onNode(hasTestTag("proposal-card") and hasAnyAncestor(hasTestTag("chat-assistant-2")))
        assertTrue(cardView.fetchSemanticsNode().boundsInRoot.bottom <
            compose.onNodeWithText(correction).fetchSemanticsNode().boundsInRoot.top)
        shot("reminder")
        val reply = "晚上六点截止并提醒"
        compose.onNode(hasSetTextAction()).performTextInput(reply)
        compose.onNodeWithContentDescription("发送").performClick()
        assertEquals(reply, sent)
        assertNull(confirmed)
        val next = JSONObject(after.toString()).put("dueDate", "2026-12-28").put("dueTime", "18:00").put("dueReminder", true)
        compose.runOnIdle {
            messages = entries(rows + message(5, reply, true), card.copy(revision = 2),
                proposal.copy(payload = JSONObject().put("after", next).toString()))
        }
        compose.onAllNodesWithTag("proposal-card").assertCountEquals(1)
        cardView.assertExists()
        compose.onNodeWithText("待补充提醒时间").assertDoesNotExist()
        compose.onNodeWithText("确认添加").assertIsEnabled().performClick()
        assertEquals(setOf(proposal.id), confirmed)
    }

    @Test fun modelQuestionIsShownOnceAndFollowupStaysBelowIt() {
        val prompt = "要添加这条待办吗？"
        val rows = listOf(message(1, "明天下午三点去拿拍子", true), message(2, prompt).copy(kind = "tool_call"),
            message(3, "保存了吗？", true), message(4, "还没有保存。\n查看草稿").copy(replyToMessageId = 2))
        show(entries(rows, card, proposal))
        compose.onAllNodesWithText(prompt).assertCountEquals(1)
        val owner = hasAnyAncestor(hasTestTag("chat-assistant-2"))
        compose.onNode(hasText(prompt) and owner).assertIsDisplayed()
        compose.onNode(hasText("确认添加") and owner).assertIsEnabled()
        val original = compose.onNode(hasTestTag("proposal-card") and owner)
        assertTrue(original.fetchSemanticsNode().boundsInRoot.bottom <
            compose.onNodeWithText("保存了吗？").fetchSemanticsNode().boundsInRoot.top)
        compose.onNodeWithText("还没有保存。").assertIsDisplayed()
        shot("followup")
        val item = JSONObject().put("proposalId", proposal.id).put("tool", proposal.tool)
            .put("targetType", proposal.targetType).put("summary", describe(proposal))
        val saved = card.copy(decisionStatus = "confirmed", executionStatus = "succeeded",
            definition = JSONObject().put("items", JSONArray().put(item)).toString())
        compose.runOnIdle {
            messages = entries(rows + message(5, "确认添加", true) + message(6, "已添加「拿拍子」。"), saved)
        }
        original.assertExists()
        compose.onAllNodesWithText(prompt).assertCountEquals(1)
        compose.onNode(hasText("已保存") and owner).assertExists()
        compose.onNodeWithText("编辑").assertDoesNotExist()
        compose.onNodeWithText("确认添加").assertHasNoClickAction()
        shot("history")
    }

    @Test fun conciseAdditionStillShowsMeaningfulFieldsAndEveryChange() {
        val payload = JSONObject().put("after", JSONObject(after.toString())
            .put("note", "拿拍子").put("dueReminder", false).put("startReminder", true))
        show(entries(listOf(message(2, null).copy(kind = "tool_call")), card,
            proposal.copy(payload = payload.toString())))
        // 会话标题也叫「拿拍子」。核对同一张卡内标题与备注是否重复。
        val inCard = hasAnyAncestor(hasTestTag("proposal-card"))
        compose.onAllNodes(hasText("拿拍子") and inCard).assertCountEquals(1)
        compose.onNode(hasText("备注") and inCard).assertDoesNotExist()
        compose.onNodeWithText("截止提醒").assertDoesNotExist()
        compose.onNodeWithText("已开启").assertExists()
        compose.onNodeWithText("要添加这条待办吗？").assertExists()
        val revised = JSONObject().put("before", JSONObject(after.toString()).put("startReminder", false))
            .put("after", JSONObject(after.toString()).put("startReminder", true).put("note", "到店核对穿线"))
        compose.runOnIdle {
            messages = entries(listOf(message(2, null).copy(kind = "tool_call")), card,
                proposal.copy(tool = "propose_edit", payload = revised.toString()))
        }
        compose.onNodeWithText("已关闭 → 已开启").assertExists()
        compose.onNodeWithText("无 → 到店核对穿线").assertExists()
        compose.onNodeWithText("确认修改").assertIsEnabled()
    }

    @Test fun legacyNavigationIsRemovedOnlyFromTheDisplayedAnswer() {
        val old = "已暂存草稿，可以在顶部找回。"
        val rows = listOf(message(1, "查看草稿", true), message(2, old), message(3, "查看草稿"))
        val result = MappedChat(cid, emptyList()).update(rows, emptyList(), emptyMap()).entries
        assertEquals(listOf(1L, 2L), result.map { it.id })
        assertEquals("查看草稿", result.first().content)
        assertEquals(old, result.last().content)
        assertFalse((result.last().blocks.single() as ChatBlock.Text).text.contains("顶部"))
    }
}
