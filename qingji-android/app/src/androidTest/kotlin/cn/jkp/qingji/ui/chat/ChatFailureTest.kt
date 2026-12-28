package cn.jkp.qingji.ui.chat

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Rule
import org.junit.Test

/** 结构化展示失败是终止回合，界面仍要显示错误与「重新回答」，不能只剩用户气泡。 */
class ChatFailureTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val db by lazy { QingjiDatabase.getInstance(InstrumentationRegistry.getInstrumentation().targetContext) }
    private val repo by lazy { TurnRepository(db) }
    private var created = ""

    @After fun cleanup() = runBlocking { if (created.isNotEmpty()) repo.deleteSession(created) }

    @Test fun terminalErrorShowsMessageAndRetry() {
        val turn = runBlocking {
            val started = repo.start("这个放进娱乐，合适吗", "test", "https://example.invalid", "{}")
            created = started.conversationId
            val call = JSONObject().put("id", "r1").put("type", "function")
                .put("function", JSONObject().put("name", "render_message").put("arguments", "{bad"))
            val assistant = JSONObject().put("role", "assistant").put("content", "")
                .put("tool_calls", JSONArray().put(call))
            val receipt = JSONObject().put("role", "tool").put("tool_call_id", "r1")
                .put("content", JSONObject().put("error", "回答未完整生成，请重试").toString())
            repo.checkpoint(started, "terminal", listOf(assistant, receipt), error = "回答未完整生成，请重试")
        }
        compose.setContent {
            QingjiTheme(darkTheme = false) { StoredChatScreen(Modifier.fillMaxSize(), turn.conversationId) }
        }
        compose.waitUntil(5000) {
            compose.onAllNodesWithText("回答未完整生成，请重试").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("回答未完整生成，请重试").assertIsDisplayed()
        compose.onNodeWithText("重新回答").assertIsDisplayed()
    }
}
