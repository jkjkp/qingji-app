package cn.jkp.qingji.ui.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import cn.jkp.qingji.domain.interaction.LocalWidget
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.agent.structured.DisplayBlock
import cn.jkp.qingji.agent.structured.DisplayMessage
import cn.jkp.qingji.agent.structured.LocalBlock
import cn.jkp.qingji.agent.structured.ModelBlock
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.ui.theme.QingjiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** R6：结构化消息里的本地交互块复用与顺序，追问不产生授权（T13、T14 的界面部分）。 */
class StructuredInteractionViewTest {
    @get:Rule val compose = createComposeRule()

    @Test fun localBlocksKeepOrderAndNeverAuthorize() {
        var sent: String? = null
        var responded: Pair<Long, String>? = null
        var confirmCalls = 0
        val actions = ChatActions(
            send = { sent = it },
            confirm = { _, _ -> confirmCalls++ },
            cancel = { confirmCalls++ },
            respond = { row, text -> responded = row.id to text },
            edit = null,
            retry = {},
            open = { _, _ -> },
        )
        val row = choiceRow()
        val display = DisplayMessage(
            listOf(
                DisplayBlock.Model(ModelBlock.Heading(2, "本月消费")),
                DisplayBlock.Local(LocalBlock.Choice("c_one")),
                DisplayBlock.Local(LocalBlock.Notice("n_one")),
                DisplayBlock.Local(LocalBlock.Result("r_one")),
                DisplayBlock.Model(ModelBlock.Actions(listOf("对比上月同期"))),
            ),
        )
        val blocks = structuredChatBlocks(
            display,
            mapOf(
                "c_one" to LocalContent.Interaction(row, emptyList()),
                "n_one" to LocalContent.Notice("已保存到本机"),
                "r_one" to LocalContent.Result("已完成", "已完成 1 项"),
            ),
        )
        assertEquals(
            listOf(ChatBlock.Structured::class, ChatBlock.Choice::class, ChatBlock.Notice::class,
                ChatBlock.Result::class, ChatBlock.Structured::class),
            blocks.map { it::class },
        )
        compose.setContent {
            QingjiTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                        ChatMessageItem(
                            ChatEntry(1, "assistant", null, null, blocks, 0),
                            busy = false,
                            blocked = false,
                            actions = actions,
                        )
                    }
                }
            }
        }

        val headingY = compose.onNodeWithText("本月消费").fetchSemanticsNode().positionInRoot.y
        val questionY = compose.onNodeWithText("记入哪一类？").fetchSemanticsNode().positionInRoot.y
        val noticeY = compose.onNodeWithText("已保存到本机").fetchSemanticsNode().positionInRoot.y
        val resultY = compose.onNodeWithText("已完成 1 项").fetchSemanticsNode().positionInRoot.y
        val promptY = compose.onNodeWithText("对比上月同期").fetchSemanticsNode().positionInRoot.y
        assertTrue("组件顺序应与消息一致", headingY < questionY && questionY < noticeY && noticeY < resultY && resultY < promptY)

        compose.onNodeWithText("餐饮").performClick()
        assertEquals(row.id to "餐饮", responded)
        assertEquals("选项回复不是授权", 0, confirmCalls)
        assertNull(sent)

        compose.onNodeWithText("对比上月同期").performClick()
        assertEquals("追问只发新消息", "对比上月同期", sent)
        assertEquals(0, confirmCalls)
    }

    @Test fun customAmountOnlyFocusesComposerAndAllowsChangingIntent() {
        val choice = LocalWidget.Choice("校园卡充了多少钱？", listOf(
            LocalWidget.Option("a", "50元"), LocalWidget.Option("b", "其他金额（我来告诉你）")), true)
        val block = ChatBlock.Choice("amount", choiceRow(), choice)
        var sent: String? = null
        var skipped = false
        compose.setContent {
            var amount by remember { mutableStateOf(false) }
            var draft by remember { mutableStateOf("") }
            val actions = ChatActions(send = { sent = it }, confirm = { _, _ -> error("确认") },
                cancel = {}, respond = { _, _ -> error("不应提交选项") }, edit = null, retry = {}, open = { _, _ -> },
                skip = { skipped = true }, enterAmount = { amount = true })
            QingjiTheme {
                Column {
                    ChatMessageItem(ChatEntry(1, "assistant", null, null, listOf(block), 0), false, true, actions)
                    ChatComposer({ draft }, { draft = it }, false, true, true, actions.send, {},
                        answering = true, amount = amount, onTextMode = { amount = false })
                }
            }
        }
        compose.onNodeWithText("其他金额").performClick()
        compose.onNode(hasSetTextAction()).assertIsFocused()
        assertNull(sent)
        compose.onNodeWithText("文字").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("放到待办里面")
        compose.onNodeWithContentDescription("发送").performClick()
        assertEquals("放到待办里面", sent)
        compose.onNodeWithText("跳过").performClick()
        assertTrue(skipped)
    }

    @Test fun resolvedOptionsRemainVisibleAndReadOnly() {
        val row = choiceRow().copy(decisionStatus = "answered",
            response = """{"source":"button","text":"选择：餐饮"}""")
        val blocks = listOfNotNull(blockOf(row, emptyList()),
            blockOf(row.copy(id = 6, decisionStatus = "skipped", response = null), emptyList()))
        val actions = ChatActions({}, { _, _ -> }, {}, { _, _ -> error("历史不可再次提交") }, null, {}, { _, _ -> })
        compose.setContent {
            QingjiTheme {
                ChatMessageItem(ChatEntry(1, "assistant", null, null, blocks, 0), false, false, actions)
            }
        }
        compose.onAllNodesWithText("餐饮").assertCountEquals(2)
        compose.onAllNodesWithText("交通").assertCountEquals(2)
        compose.onNodeWithText("已回答 · 餐饮").assertExists()
        compose.onNodeWithText("已跳过").assertExists()
        compose.onAllNodes(hasClickAction()).assertCountEquals(0)
    }

    @Test fun submittedFormAndQuickReplyShowTheirOriginalAnswers() {
        val form = choiceRow().copy(type = "input", decisionStatus = "answered",
            response = """{"source":"button","answer":"消费 午饭，金额 12"}""")
        val quick = choiceRow().copy(type = "quick_reply", decisionStatus = "answered", id = 6,
            response = """{"source":"button","text":"查本月"}""")
        val options = listOf(LocalWidget.Option("a","午饭"), LocalWidget.Option("b","晚饭"))
        val fields = listOf(LocalWidget.Field("what", "消费", "select", options),
            LocalWidget.Field("amount", "金额", "amount"))
        val blocks = listOf(ChatBlock.Input("form", form, LocalWidget.Input("补充详情", fields)),
            ChatBlock.QuickReply("quick", quick, LocalWidget.QuickReply(listOf(
                LocalWidget.Option("c","查本月"), LocalWidget.Option("d","查上月")))))
        val actions = ChatActions({}, { _, _ -> }, {}, { _, _ -> }, null, {}, { _, _ -> })
        compose.setContent {
            QingjiTheme {
                ChatMessageItem(ChatEntry(1, "assistant", null, null, blocks, 0), false, false, actions)
            }
        }
        compose.onNodeWithText("午饭 / 晚饭", substring = true).assertExists()
        compose.onNodeWithText("已回答 · 消费 午饭，金额 12").assertExists()
        compose.onNodeWithText("查上月").assertExists()
        compose.onNodeWithText("已回答 · 查本月").assertExists()
        compose.onAllNodes(hasClickAction() or hasSetTextAction()).assertCountEquals(0)
    }

    private fun choiceRow() = SessionInteraction(
        id = 5,
        conversationId = "00000000-0000-4000-8000-000000000001",
        messageId = 1,
        blockId = "b1",
        type = "choice",
        blocking = true,
        decisionStatus = "pending",
        executionStatus = "none",
        revision = 1,
        definition = """{"question":"记入哪一类？","options":[{"id":"a","label":"餐饮"},{"id":"b","label":"交通"}]}""",
        createdTime = 0,
        updatedTime = 0,
    )
}
