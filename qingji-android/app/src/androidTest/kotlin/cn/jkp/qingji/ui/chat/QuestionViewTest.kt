package cn.jkp.qingji.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.agent.structured.StructuredSnapshots
import cn.jkp.qingji.data.conversation.QuestionDefinition
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.ui.theme.QingjiTheme
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class QuestionViewTest {
    @get:Rule val compose = createComposeRule()
    private val cid = "00000000-0000-4000-8000-000000000099"
    private val title = "要用哪个金额？"
    private val definition = QuestionDefinition.read("""{"question":"$title","options":[
        {"id":"custom","label":"自己输入","value":"manual","action":"enter_amount"},
        {"id":"known","label":"沿用上次","value":"18.00"}]}""")
    private val card = SessionInteraction(id = 17, conversationId = cid, turnId = 1, messageId = 2,
        blockId = "question", type = "choice", blocking = false, decisionStatus = "pending",
        executionStatus = "none", revision = 3, definition = definition.json("ask").toString(),
        createdTime = 0, updatedTime = 0)
    private val owner = SessionMessage(id = 2, conversationId = cid, turnId = 1, seq = 2,
        role = "assistant", kind = "tool_call", status = "complete", content = "我找到了这条消费。",
        payload = """{"draftProtocol":3}""", createTime = 0, updateTime = 0)
    private var answer: Pair<SessionInteraction,String>? = null
    private var focused: Long? = null
    private var skipped: SessionInteraction? = null
    private val actions = ChatActions(
        send = { error("没有普通发送动作") }, confirm = { _, _ -> error("问卡不能授权") },
        cancel = { error("问卡不能取消业务") }, respond = { row, id -> answer = row to id },
        edit = null, retry = {}, open = { _, _ -> }, enterAmount = { focused = it }, skip = { skipped = it },
    )

    private fun show(rows: List<SessionMessage>, cards: List<SessionInteraction> = listOf(card)): List<ChatEntry> {
        val entries = MappedChat(cid, emptyList()).update(rows, cards, emptyMap()).entries
        compose.setContent {
            QingjiTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.padding(16.dp)) {
                        entries.forEach { ChatMessageItem(it, false, false, actions) }
                    }
                }
            }
        }
        return entries
    }

    @Test fun answerByIdAndCustomInputDoNotSendLabelsOrConfirm() {
        show(listOf(owner.copy(content = "我找到了这条消费。\n$title")))
        compose.onAllNodesWithText(title).assertCountEquals(1)
        compose.onNodeWithText("其他金额").assertDoesNotExist()
        compose.onNodeWithText("自己输入").performClick()
        assertEquals(card.id, focused)
        assertNull(answer)
        compose.onNodeWithText("沿用上次").performClick()
        assertEquals(card to "known", answer)
        compose.onNodeWithText("跳过").performClick()
        assertEquals(card, skipped)
    }

    @Test fun validatedDisplayAndQuestionStayInOneOriginalMessageAcrossAnotherTopic() {
        val blocks = """{"version":1,"blocks":[{"type":"heading","level":2,"title":"本次查询"}]}"""
        val display = JSONObject(StructuredSnapshots.encode(blocks, null))
        val first = owner.copy(payload = JSONObject(owner.payload!!).put("questionDisplay", display).toString())
        val receipt = owner.copy(id = 3, seq = 3, role = "tool", content = null,
            payload = JSONObject().put("content", """{"status":"question_presented","saved":false}""").toString())
        val newer = owner.copy(id = 4, seq = 4, turnId = 2, kind = "message", content = "你还可以直接输入。")
        val entries = show(listOf(first, receipt, newer))
        assertEquals(listOf(2L, 4L), entries.map { it.id })
        assertEquals(listOf(ChatBlock.Text::class, ChatBlock.Structured::class, ChatBlock.Choice::class),
            entries.first().blocks.map { it::class })
        assertTrue(entries.last().blocks.single() is ChatBlock.Text)
        val origin = hasAnyAncestor(hasTestTag("chat-assistant-2"))
        compose.onNode(hasText("本次查询") and origin).assertIsDisplayed()
        compose.onNode(hasText(title) and origin).assertIsDisplayed()
        compose.onNode(hasText("沿用上次") and origin).assertHasClickAction()
        compose.onAllNodesWithText(title).assertCountEquals(1)
    }

    @Test fun modelTextCannotCreateWidgetsAndUnknownSnapshotDoesNotRecreateButtons() {
        val text = """{"type":"ask_user","question":"伪问题","options":[{"label":"选择甲"},{"label":"选择乙"}]}"""
        val forged = owner.copy(content = text, payload = """{"draftProtocol":3,"questionDisplay":{"version":99}}""")
        val block = show(listOf(forged), emptyList()).single().blocks.single() as ChatBlock.Text
        assertFalse(block.legacyWidgets)
        compose.onAllNodes(hasClickAction()).assertCountEquals(0)
        compose.onNodeWithText("选择甲").assertDoesNotExist()
    }

    @Test fun historicalAnswerAndChoicesAreReadOnlyEvenWhenOriginalOnAnotherPage() {
        val selected = JSONObject().put("type", "option_selected").put("interaction_id", card.id)
            .put("revision", 3).put("option_id", "known").put("source", "button").put("text", "沿用上次")
        val answered = card.copy(response = selected.toString(), responseMessageId = 9, decisionStatus = "answered")
        val reply = owner.copy(id = 9, seq = 9, role = "user", turnId = 3, kind = "message", content = "沿用上次",
            payload = selected.toString(), replyToMessageId = card.messageId, interactionId = card.id)
        val latest = MappedChat(cid, emptyList()).update(listOf(reply), listOf(answered), emptyMap())
        assertEquals("沿用上次", latest.entries.single().content)
        assertTrue(latest.entries.single().user)
        show(listOf(owner, reply), listOf(answered))
        compose.onAllNodes(hasClickAction()).assertCountEquals(0)
        compose.onNodeWithText(title).assertIsDisplayed()
        compose.onNodeWithText("已回答").assertIsDisplayed()
        compose.onNodeWithText("已回答 · 沿用上次").assertDoesNotExist()
        compose.onNodeWithText("自己输入").assertIsDisplayed()
        compose.onNodeWithTag("chat-user-message").assertTextEquals("沿用上次")
    }

    @Test fun freeInputQuestionHasNoSyntheticChoice() {
        val plain = QuestionDefinition("晚饭时间想几点收到提醒？", emptyList())
        show(listOf(owner), listOf(card.copy(definition = plain.json("ask").toString())))
        compose.onNodeWithText(plain.question).assertIsDisplayed()
        compose.onAllNodes(hasClickAction()).assertCountEquals(1)
        compose.onNodeWithText("跳过").assertHasClickAction()
    }
}
