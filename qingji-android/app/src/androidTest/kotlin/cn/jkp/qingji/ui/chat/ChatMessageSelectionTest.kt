package cn.jkp.qingji.ui.chat

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ClipboardManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.agent.structured.ModelBlock
import cn.jkp.qingji.ui.theme.QingjiTheme
import org.junit.Rule
import org.junit.Test

class ChatMessageSelectionTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val actions = ChatActions(
        send = { error("选择文字不应发送消息") }, confirm = { _, _ -> }, cancel = {},
        respond = { _, _ -> }, edit = null, retry = {}, open = { _, _ -> error("不应打开详情") },
    )

    private fun showMessages() {
        val user = ChatEntry(1, "user", "我的文字\n保留第二行", null, emptyList(), 0)
        val assistant = ChatEntry(2, "assistant", "隐藏的协议内容", null, listOf(
            ChatBlock.Text("m2", "# 本周安排\n明天**开会**\n- 带上资料", RecordLink("TODO", 42, "查看待办")),
            ChatBlock.Structured("d2", listOf(
                ModelBlock.Heading(2, "准备工作"),
                ModelBlock.Actions(listOf("继续追问")),
            )),
        ), 0)
        compose.setContent {
            QingjiTheme(darkTheme = false) {
                LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                    item { ChatMessageItem(user, false, false, actions) }
                    item { ChatMessageItem(assistant, false, false, actions) }
                }
            }
        }
    }

    @Test fun userSelectAllKeepsLineBreakAndStopsAtBubble() {
        showMessages()
        compose.onNodeWithTag("chat-user-message").performTouchInput { longClick() }
        tapMenu(android.R.string.selectAll)
        tapMenu(android.R.string.copy)
        checkClipboard("我的文字\n保留第二行")
    }

    @Test fun assistantSelectAllIncludesRenderedParagraphsButNoActions() {
        showMessages()
        compose.onNodeWithText("准备工作").performTouchInput { longClick() }
        tapMenu(android.R.string.selectAll)
        tapMenu(android.R.string.copy)
        checkClipboard("本周安排\n明天开会\n• 带上资料\n准备工作")
    }

    @Test fun longPressCopiesJustOneWordOfPlainReply() {
        val entry = ChatEntry(3, "assistant", null, null, listOf(ChatBlock.Text("m3", "one middle end")), 0)
        compose.setContent {
            QingjiTheme(darkTheme = false) { ChatMessageItem(entry, false, false, actions) }
        }
        compose.onNodeWithText("one middle end").performTouchInput { longClick() }
        tapMenu(android.R.string.copy)
        checkClipboard("middle")
    }

    @Test fun dragAcrossLinesSelectsOnlyPartOfReply() {
        val text = "before\nfirst\n**second**\nafter"
        val entry = ChatEntry(4, "assistant", null, null, listOf(ChatBlock.Text("m4", text)), 0)
        compose.setContent {
            QingjiTheme(darkTheme = false) {
                LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                    item { ChatMessageItem(entry, false, false, actions) }
                }
            }
        }
        val message = compose.onNodeWithTag("chat-assistant-4")
        val origin = message.fetchSemanticsNode().boundsInRoot.topLeft
        val start = compose.onNodeWithText("first").fetchSemanticsNode().boundsInRoot.center - origin
        val end = compose.onNodeWithText("second").fetchSemanticsNode().boundsInRoot.centerRight - origin
        message.performTouchInput {
            down(start)
            advanceEventTime(750)
            moveTo(end)
            up()
        }
        tapMenu(android.R.string.copy)
        checkClipboard("first\nsecond")
    }

    private fun checkClipboard(expected: String) {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        compose.waitUntil(3_000) { clipboard.primaryClip?.getItemAt(0)?.text?.toString() == expected }
    }

    // 系统浮动菜单在 Compose 语义树外，按设备语言查找并实际触发复制。
    private fun tapMenu(labelId: Int) {
        val automation = instrumentation.uiAutomation
        val original = automation.serviceInfo
        val label = context.getString(labelId)
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            fun clickMenu(node: AccessibilityNodeInfo): Boolean {
                if (node.isClickable && (node.contentDescription?.toString() == label || node.text?.toString() == label)) {
                    return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }
                return (0 until node.childCount).any { node.getChild(it)?.let(::clickMenu) == true }
            }
            compose.waitUntil(5_000) {
                automation.windows.any { it.root?.let(::clickMenu) == true }
            }
        } finally {
            automation.serviceInfo = original
        }
    }
}
