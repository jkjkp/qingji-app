package cn.jkp.qingji.ui.chat

import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.AppContainer
import cn.jkp.qingji.LocalAppContainer
import cn.jkp.qingji.data.conversation.session.DraftFixture
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class DiagnosticScreenTest : DraftFixture() {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val app = AppContainer(ctx, timeProvider = clock, databaseFactory = { db })
    private val previous = runBlocking { app.lastChatStore.id.first() }

    @After fun restoreSession() = runBlocking {
        if (previous==null) app.lastChatStore.clear() else app.lastChatStore.set(previous)
    }
    private fun await(label: String) {
        compose.waitUntil(label,9000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun diagnosticsNeverSendTheCommandOrChangeTheDraft() {
        val card=runBlocking { newDraft("取书") }
        val before=runBlocking { events(card) }
        val cid=card.conversationId
        val trace=app.agentRuntime.diagnostics
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides app) {
                QingjiTheme(darkTheme=false) { Surface { StoredChatScreen(Modifier,cid) } }
            }
        }
        await("确认添加")
        assertFalse(trace.enabled(cid))
        for (label in listOf("开启诊断","关闭并清除")) {
            compose.onNode(hasSetTextAction()).performTextReplacement("/诊断")
            compose.onNodeWithContentDescription("发送").performClick()
            await(label)
            compose.onNodeWithText(label).performClick()
            compose.waitForIdle()
            assertEquals(label=="开启诊断",trace.enabled(cid))
            if (trace.enabled(cid)) runBlocking { trace.received(turns.turn(cid,card.turnId!!),false) }
            runBlocking {
                assertEquals(before,events(card))
                assertEquals(card,current(card))
                assertTrue(saved().isEmpty())
            }
            // 生产发送按钮有系统双击保护，第二次输入应视作独立手势。
            android.os.SystemClock.sleep(android.view.ViewConfiguration.getDoubleTapTimeout().toLong()+10)
        }
        assertTrue(trace.snapshot(cid).isEmpty())
    }
}
