package cn.jkp.qingji.ui.chat

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 键盘（底部空间）变化时的贴底与阅读位置保持；用底部留白收缩模拟输入法升起。 */
class ChatImeFollowTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val db by lazy { QingjiDatabase.getInstance(InstrumentationRegistry.getInstrumentation().targetContext) }
    private val repo by lazy { TurnRepository(db) }
    private val created = mutableListOf<String>()

    @After fun cleanup() = runBlocking { created.forEach { repo.deleteSession(it) } }

    private fun populate(): String = runBlocking {
        val turn = repo.start("键盘跟随测试", "test", "https://example.invalid", "{}")
        created.add(turn.conversationId)
        repo.checkpoint(turn, "terminal", List(48) {
            JSONObject().put("role", "assistant").put("content", "第 $it 条消息")
        })
        turn.conversationId
    }

    private fun await(text: String) {
        compose.waitUntil(5000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
    }

    private fun composeScreen(cid: String, inset: () -> Dp) {
        compose.setContent {
            QingjiTheme(darkTheme = false) {
                Box(Modifier.fillMaxSize().padding(bottom = inset())) {
                    StoredChatScreen(Modifier.fillMaxSize(), cid)
                }
            }
        }
    }

    private fun assertPinnedAboveComposer() {
        val latest = compose.onNodeWithText("第 47 条消息").assertIsDisplayed()
        compose.onNodeWithContentDescription("回到最新").assertDoesNotExist()
        val latestBottom = latest.fetchSemanticsNode().boundsInRoot.bottom
        val composerTop = compose.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot.top
        assertTrue("最新消息应停在输入框上方 latestBottom=$latestBottom composerTop=$composerTop", latestBottom <= composerTop)
    }

    /** 只在独立的测量进程中挂接编译器跟踪，确保实际执行过消息行后再统计输入。 */
    @OptIn(androidx.compose.runtime.InternalComposeTracingApi::class)
    @Test fun typingSkipsHistory() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("traceInput") == "1")
        val cid = populate()
        val messages = java.util.concurrent.atomic.AtomicInteger()
        val composer = java.util.concurrent.atomic.AtomicInteger()
        val tracer = object : androidx.compose.runtime.CompositionTracer {
            override fun isTraceInProgress() = true
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
                if (info.startsWith("cn.jkp.qingji.ui.chat.ChatMessageItem (")) messages.incrementAndGet()
                if (info.startsWith("cn.jkp.qingji.ui.chat.ChatComposer (")) composer.incrementAndGet()
            }
            override fun traceEventEnd() = Unit
        }
        androidx.compose.runtime.Composer.setTracer(tracer)
        try {
            composeScreen(cid) { 0.dp }
            await("第 47 条消息")
            val input = compose.onNode(hasSetTextAction())
            input.performClick()
            compose.waitForIdle()
            assertTrue(messages.getAndSet(0) > 0)
            composer.set(0)
            repeat(20) {
                input.performTextInput("a")
                compose.waitForIdle()
            }
            input.assertTextContains("a".repeat(20))
            android.util.Log.i("QingjiInput", "messages=" + messages.get() + " composer=" + composer.get())
            assertTrue(composer.get() > 0)
            assertEquals(0, messages.get())
        } finally {
            androidx.compose.runtime.Composer.setTracer(null)
        }
    }

    @Test fun slidesBeyondTenPagesAndJumpsToLatest() {
        val cid = runBlocking {
            val turn = repo.start("双向长对话", "test", "https://example.invalid", "{}")
            created.add(turn.conversationId)
            repo.checkpoint(turn, "terminal", List(520) {
                JSONObject().put("role", "assistant").put("content", "窗口 $it")
            })
            turn.conversationId
        }
        composeScreen(cid) { 0.dp }
        await("窗口 519")
        val list = compose.onNode(hasScrollToIndexAction())
        val ids = runBlocking { repo.recent(cid, 521).first().associate { it.content to it.id } }
        fun index(message: Int): Int = list.fetchSemanticsNode().config[
            androidx.compose.ui.semantics.SemanticsProperties.IndexForKey
        ](ids.getValue("窗口 $message"))
        for (n in 1..11) {
            list.performScrollToIndex(0)
            val anchor = 520 - n * 40
            compose.waitUntil("page $n has been inserted", 8000) { index(anchor - 40) == 1 }
            compose.waitForIdle()
            await("窗口 $anchor")
        }
        assertEquals(-1, index(519))
        list.performScrollToIndex(399)
        compose.waitUntil("newer page loaded", 8000) { index(479) == 400 }
        await("窗口 438")
        assertEquals(-1, index(40))
        list.performScrollToIndex(100)
        compose.onNodeWithContentDescription("回到最新").performClick()
        await("窗口 519")
    }

    @Test fun bottomStaysPinnedWhenBottomSpaceShrinks() {
        val cid = populate()
        var inset by mutableStateOf(0.dp)
        composeScreen(cid) { inset }
        await("第 47 条消息")
        assertPinnedAboveComposer()
        compose.runOnIdle { inset = 320.dp }
        compose.waitForIdle()
        assertPinnedAboveComposer()
    }

    @Test fun historyKeepsAnchorWhenBottomSpaceShrinks() {
        val cid = populate()
        var inset by mutableStateOf(0.dp)
        composeScreen(cid) { inset }
        await("第 47 条消息")
        val list = compose.onNode(hasScrollToIndexAction())
        // 先真实手势上滑离开跟随态，再定位到中段。
        list.performTouchInput { swipeDown(startY = centerY, endY = centerY + 120f, durationMillis = 400) }
        compose.waitForIdle()
        list.performScrollToIndex(10)
        compose.waitForIdle()
        val anchor = compose.onNodeWithText("第 17 条消息").assertIsDisplayed()
        val before = anchor.fetchSemanticsNode().boundsInRoot
        compose.onNodeWithContentDescription("回到最新").assertIsDisplayed()
        compose.runOnIdle { inset = 320.dp }
        compose.waitForIdle()
        assertEquals(before, compose.onNodeWithText("第 17 条消息").assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithContentDescription("回到最新").assertIsDisplayed()
    }

    @Test fun nearBottomWithinToleranceSnapsBackWhenBottomSpaceShrinks() {
        val cid = populate()
        var inset by mutableStateOf(0.dp)
        composeScreen(cid) { inset }
        await("第 47 条消息")
        val list = compose.onNode(hasScrollToIndexAction())
        val near = with(compose.density) { 75.dp.toPx() }
        list.performTouchInput { swipeDown(startY = centerY, endY = centerY + near, durationMillis = 500) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("回到最新").assertIsDisplayed()
        compose.runOnIdle { inset = 320.dp }
        compose.waitForIdle()
        assertPinnedAboveComposer()
    }

    @Test fun multilineComposerKeepsBottomPinned() {
        val cid = populate()
        var inset by mutableStateOf(0.dp)
        composeScreen(cid) { inset }
        await("第 47 条消息")
        val before = compose.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot.height
        compose.onNode(hasSetTextAction()).performTextInput("多行草稿".repeat(40))
        compose.waitForIdle()
        val after = compose.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot.height
        assertTrue("输入胶囊应随多行草稿变高", after > before)
        assertPinnedAboveComposer()
    }
}
