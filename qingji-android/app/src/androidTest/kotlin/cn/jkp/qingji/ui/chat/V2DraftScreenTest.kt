package cn.jkp.qingji.ui.chat

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.AppContainer
import cn.jkp.qingji.LocalAppContainer
import cn.jkp.qingji.RecordDetailHost
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.V2DraftFixture
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*

/** 真实会话仓库、窗口与操作协调器。仅用隔离目录、合成提案与本地操作，无网络调用。 */
class V2DraftScreenTest : V2DraftFixture() {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val app = AppContainer(ctx, timeProvider = clock, databaseFactory = { db })
    private val previous = runBlocking { app.lastChatStore.id.first() }

    @After fun restoreSession() = runBlocking {
        if (previous == null) app.lastChatStore.clear() else app.lastChatStore.set(previous)
    }

    private fun open(card: SessionInteraction, initial: SemanticsMatcher = hasTestTag("proposal-card")) {
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides app) {
                QingjiTheme(darkTheme = false) {
                    Surface(Modifier.fillMaxSize()) {
                        StoredChatScreen(Modifier.fillMaxSize(), card.conversationId, detailHost = { target, back ->
                            RecordDetailHost(target, onClose = back)
                        })
                    }
                }
            }
        }
        await(initial)
        noManagement()
    }

    private fun noManagement() {
        for (label in listOf("草稿", "已暂存", "继续修改", "返回原处", "定位")) {
            compose.onAllNodesWithText(label, substring = true).assertCountEquals(0)
        }
        compose.onNodeWithTag("chat-draft-panel").assertDoesNotExist()
        compose.onNodeWithContentDescription("返回原处").assertDoesNotExist()
    }

    private fun await(matcher: SemanticsMatcher) {
        compose.waitUntil("等待 $matcher", 9_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
    }

    private fun inMessage(card: SessionInteraction, label: String) =
        hasAnyAncestor(hasTestTag("chat-assistant-${card.messageId}")) and hasText(label)

    private fun clickEnabled(card: SessionInteraction, label: String) {
        val button = inMessage(card, label) and isEnabled()
        await(button)
        compose.onNode(button).performClick()
    }

    @Test fun continueAndCancelAtTheTwoOriginalQuestionsWithoutWriting() {
        val first = runBlocking { proposals.suspendDraft(newDraft("带杯子")) }
        val second = runBlocking { newDraft("去取拍子", first.conversationId) }
        val before = runBlocking { events(first).map { it.id } }
        open(first)
        compose.onAllNodesWithTag("proposal-card").assertCountEquals(2)
        clickEnabled(first, "继续")
        await(inMessage(first, "确认添加") and isEnabled())
        runBlocking {
            assertFalse(current(first).draftSuspended)
            assertEquals(before, events(first).map { it.id })
            assertTrue(saved().isEmpty())
        }
        clickEnabled(first, "取消")
        await(inMessage(first, "已取消"))
        runBlocking {
            assertEquals("cancelled", current(first).decisionStatus)
            assertEquals("pending", current(second).decisionStatus)
            assertEquals(1, events(first).drop(before.size).count { it.role == "user" })
        }
        clickEnabled(second, "取消")
        await(inMessage(second, "已取消"))
        noManagement()
        runBlocking {
            assertEquals("cancelled", current(second).decisionStatus)
            assertTrue(saved().isEmpty())
        }
    }

    @Test fun conflictRemainsSuspendedAndShowsActualValue() {
        val draft = runBlocking {
            val id = tasks.create("旧标题", "")
            val original = place(start("改标题"), call("拟改标题", id))
            val parked = proposals.suspendDraft(original)
            now += 1000
            assertTrue(tasks.rename(id, "详情手改标题"))
            parked
        }
        open(draft)
        clickEnabled(draft, "继续")
        await(hasText("详情手改标题", substring = true))
        compose.onNode(inMessage(draft, "继续")).assertExists()
        noManagement()
        runBlocking {
            assertEquals(draft, current(draft))
            assertEquals(listOf("详情手改标题"), saved())
        }
    }

    @Test fun readOriginalByOrdinaryPagingThenReturnToLatestAtSameOffset() {
        val draft = runBlocking {
            val card = newDraft("远处的原卡")
            val turn = start("查看记录", card.conversationId)
            turns.checkpoint(turn, "terminal", List(425) { i ->
                JSONObject().put("role", "assistant").put("content", "阅读原文 第 $i 条")
            })
            card
        }
        val original = runBlocking { events(draft).map { it.id } }
        open(draft, hasText("阅读原文 第 424 条"))
        val end = compose.onNodeWithText("阅读原文 第 424 条")
        val y = end.fetchSemanticsNode().boundsInRoot.top
        compose.onNodeWithTag("proposal-card").assertDoesNotExist()
        val list = compose.onNode(hasScrollToIndexAction())
        compose.waitUntil("向上阅读直到原消息出现", 30_000) {
            list.performScrollToIndex(0)
            compose.onAllNodesWithTag("proposal-card").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("proposal-card").assertIsDisplayed()
        noManagement()
        await(hasContentDescription("回到最新"))
        compose.onNodeWithContentDescription("回到最新").performClick()
        await(hasText("阅读原文 第 424 条"))
        compose.onNodeWithTag("proposal-card").assertDoesNotExist()
        assertEquals(y, end.fetchSemanticsNode().boundsInRoot.top, 2f)
        runBlocking { assertEquals(original, events(draft).map { it.id }) }
    }

    @Test fun editUpdatesOriginalAndAddsNoNavigation() {
        val draft = runBlocking { newDraft("去取拍子") }
        val before = runBlocking { events(draft).map { it.id } }
        open(draft)
        compose.onNodeWithText("编辑").performClick()
        await(hasText("编辑内容"))
        compose.onAllNodes(hasSetTextAction() and hasAnyAncestor(isDialog()))[0].performTextReplacement("去 YONEX 取拍子")
        compose.onNodeWithText("保存修改").performClick()
        compose.onNodeWithText("查看待办").assertDoesNotExist()
        await(hasTestTag("draft-field-title") and hasText("去 YONEX 取拍子"))
        compose.onAllNodesWithTag("proposal-card").assertCountEquals(1)
        noManagement()
        runBlocking {
            val after = events(draft)
            assertEquals(before, after.take(before.size).map { it.id })
            assertEquals(1, after.size - before.size)
            assertEquals("assistant", after.last().role)
            assertEquals(draft.messageId, after.last().replyToMessageId)
            assertTrue(current(draft).revision > draft.revision)
            assertTrue(saved().isEmpty())
        }
    }

    @Test fun optionalFieldReferenceCanBeRemovedWithoutLosingTypedText() {
        val draft = runBlocking { newDraft("买球线") }
        open(draft)
        compose.onNodeWithTag("draft-field-title").performClick()
        await(hasContentDescription("移除引用"))
        compose.onNode(hasSetTextAction()).performTextInput("加上红色")
        compose.onNodeWithContentDescription("移除引用").performClick()
        compose.onNode(hasSetTextAction()).assertTextContains("加上红色")
        compose.onNodeWithContentDescription("移除引用").assertDoesNotExist()
        compose.onNodeWithTag("draft-field-title").performClick()
        await(hasText("买球线 · 标题"))
        compose.onNodeWithContentDescription("新对话").performClick()
        compose.onNodeWithContentDescription("移除引用").assertDoesNotExist()
        compose.onNodeWithText("草稿 1").assertDoesNotExist()
        compose.onNodeWithText("加上红色").assertDoesNotExist()
    }

    @Test fun parkedDraftDoesNotHideIndependentPauseOrConsumeItsAction() {
        val draft = runBlocking {
            val parked = proposals.suspendDraft(newDraft("检查门窗"))
            val pause = start("核对本月支出", parked.conversationId)
            turns.checkpoint(pause, "waiting_user", error = "已处理 8 步")
            parked
        }
        open(draft)
        await(hasText("继续本轮"))
        compose.onNodeWithText("结束本轮").performClick()
        await(hasText("本次处理已结束", substring = true))
        await(inMessage(draft, "继续"))
        noManagement()
        runBlocking {
            assertEquals(draft, current(draft))
            assertEquals("结束本轮", events(draft).last { it.role == "user" }.content)
        }
    }

    @Test fun unrelatedStoredRecordOpensAndReturnsWithoutResolvingOriginalDraft() {
        val draft = runBlocking {
            val savedId = tasks.create("带杯子", "")
            val original = newDraft("去取拍子")
            val parked = proposals.suspendDraft(original)
            val query = start("查一下杯子", parked.conversationId)
            turns.checkpoint(query, "terminal", listOf(
                JSONObject().put("role", "assistant").put("content", "已找到杯子的待办。")
                    .put("recordType", "task").put("recordLink", savedId),
            ))
            parked
        }
        val original = runBlocking { events(draft).map { it.id } }
        open(draft)
        await(hasText("查看待办"))
        compose.onAllNodesWithText("查看待办").assertCountEquals(1)
        val link = compose.onNodeWithText("查看待办")
        val offset = link.fetchSemanticsNode().boundsInRoot.top
        link.performClick()
        await(hasText("编辑待办"))
        compose.onNodeWithText("带杯子").assertIsDisplayed()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        await(hasText("查看待办"))
        assertEquals(offset, link.fetchSemanticsNode().boundsInRoot.top, 2f)
        compose.onNode(inMessage(draft, "继续")).assertExists()
        noManagement()
        runBlocking {
            assertEquals(original, events(draft).map { it.id })
            assertEquals(draft, current(draft))
            assertEquals(listOf("带杯子"), saved())
        }
    }
}
