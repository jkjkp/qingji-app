package cn.jkp.qingji.ui.chat

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.AppContainer
import cn.jkp.qingji.LocalAppContainer
import cn.jkp.qingji.agent.loop.ConversationLoopFixture
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** 模型响应由夹具提供。金额键和原卡引用走真实会话页，不触发线上模型，只使用临时数据。 */
class QuestionInteractionTest : ConversationLoopFixture() {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val app = AppContainer(ctx, timeProvider = clock, databaseFactory = { db })
    private val previous = runBlocking { app.lastChatStore.id.first() }
    private lateinit var focus: FocusManager
    private val prompt = "这笔消费是多少？"

    @After fun restoreSession() = runBlocking {
        if (previous == null) app.lastChatStore.clear() else app.lastChatStore.set(previous)
    }

    private fun option(id: String, label: String, action: String = "select") =
        JSONObject().put("id", id).put("label", label).put("value", id).put("action", action)

    private suspend fun amountQuestion(cid: String? = null): SessionInteraction {
        val choices = JSONArray().put(option("manual", "其他金额", "enter_amount")).put(option("known", "18 元"))
        return card(respond(input("帮我记一笔午饭钱", cid),
            calls(call("ask_user", "question" to prompt, "options" to choices))))
    }

    private fun await(node: SemanticsMatcher) {
        compose.waitUntil("等待 $node", 9_000) { compose.onAllNodes(node).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
    }

    private fun open(q: SessionInteraction, initial: SemanticsMatcher = hasTestTag("chat-assistant-" + q.messageId)) {
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides app) {
                QingjiTheme(darkTheme = false) {
                    focus = LocalFocusManager.current
                    Surface(Modifier.fillMaxSize()) { StoredChatScreen(Modifier.fillMaxSize(), q.conversationId) }
                }
            }
        }
        await(initial)
    }

    @Test fun prefixWithQuestionAndDisplayStillAsksOnceOnOriginalMessage() = scenario {
        val display = JSONObject().put("version", 1).put("blocks", JSONArray().put(
            JSONObject().put("type", "heading").put("level", 2).put("title", "午饭记录")))
        val prefix = "还需要补充金额。"
        val ask = calls(call("ask_user", "question" to prompt, "display" to display))
            .copy(text = prefix + "\n" + prompt)
        val t = respond(input("帮我记一笔午饭钱"), ask)
        val q = card(t)
        db.sessions.store.trimCache()
        open(q)
        val owner = hasAnyAncestor(hasTestTag("chat-assistant-" + q.messageId))
        compose.onNode(hasText(prefix) and owner).assertIsDisplayed()
        compose.onNode(hasText("午饭记录") and owner).assertIsDisplayed()
        compose.onAllNodesWithText(prompt).assertCountEquals(1)
        compose.onNode(hasText(prompt) and owner).assertIsDisplayed()
        compose.onNode(hasText("跳过") and owner).assertIsEnabled()
        assertEquals(ask.text, messages(t).single { it.role == "assistant" }.content)
    }

    @Test fun ordinaryOptionNamedSkipAndLocalSkipAreDistinctActions() = scenario {
        val choices = JSONArray().put(option("pass-step", "跳过")).put(option("keep-step", "保留"))
        val t = respond(input("这一步怎么办？"), calls(call("ask_user",
            "question" to "下一步要怎么处理？", "options" to choices)))
        val q = card(t)
        val entry = MappedChat(t.conversationId, emptyList()).update(messages(t), listOf(q), emptyMap())
            .entries.single { it.id == q.messageId }
        val events = mutableListOf<String>()
        val actions = ChatActions(
            send = { error("不应发送文字") }, confirm = { _, _ -> error("不应确认") },
            cancel = { error("不应取消") }, edit = null, open = { _, _ -> }, retry = {},
            respond = { card, id -> assertEquals(q, card); events.add(id) },
            skip = { card -> assertEquals(q, card); events.add("local-skip") },
        )
        compose.setContent { QingjiTheme(darkTheme = false) { ChatMessageItem(entry, false, false, actions) } }
        compose.onAllNodesWithText("跳过").assertCountEquals(1)
        compose.onNodeWithText("跳过").performClick()
        compose.onNodeWithText("保留").performClick()
        compose.onNode(hasText("跳过", substring = true) and !hasText("跳过") and hasClickAction()).performClick()
        assertEquals(listOf("pass-step", "keep-step", "local-skip"), events)
    }

    @Test fun otherAmountRefocusesAfterKeyboardDismissalWithoutSubmitting() = scenario {
        val q = amountQuestion()
        open(q)
        compose.onNodeWithText("其他金额").performClick()
        await(hasSetTextAction() and isFocused())
        compose.onNodeWithText("输入金额（元）").assertIsDisplayed()
        compose.runOnIdle { focus.clearFocus(force = true) }
        compose.onNode(hasSetTextAction()).assertIsNotFocused()
        compose.onNodeWithText("其他金额").performClick()
        compose.waitForIdle()
        compose.onNode(hasSetTextAction()).assertIsFocused()
        assertEquals(q, interactions.byTurn(q.conversationId, requireNotNull(q.turnId)).single())
        assertEquals(1, turns.messages(q.conversationId).first().count { it.role == "user" })
        assertTrue(entries().isEmpty())
    }

    @Test fun changingKeyboardDoesNotDropActiveReferenceOrTypedText() = scenario {
        val p = posted(input("加个待办买杯子"), task("买杯子"))
        val q = amountQuestion(p.conversationId)
        val original = turns.messages(q.conversationId).first()
        open(q)
        val field = hasTestTag("draft-field-title")
        await(field)
        compose.onNode(field).performClick()
        await(hasContentDescription("移除引用"))
        val raw = "  改为买保温杯  "
        compose.onNode(hasSetTextAction()).performTextInput(raw)
        compose.runOnIdle { focus.clearFocus(force = true) }
        compose.onNodeWithText("其他金额").performClick()
        await(hasSetTextAction() and isFocused())
        compose.onNode(hasSetTextAction()).assertTextContains(raw)
        compose.onNodeWithContentDescription("移除引用").assertExists()
        compose.onNodeWithText("买杯子 · 标题").assertExists()
        assertEquals(original, turns.messages(q.conversationId).first())
        assertTrue(entries().isEmpty())
        assertTrue(taskList().isEmpty())
    }

    @Test fun linkedReviewBeyondWindowOpensLatestAndOnlyCommitsOnce() = scenario {
        val original = posted(input("买牛奶"),task("买牛奶"))
        val cid = original.conversationId
        val second = posted(input("取快递",cid),task("取快递"))
        val next = input("换个话题",cid)
        turns.checkpoint(next,"terminal",List(425) { i ->
            JSONObject().put("role","assistant").put("content","后续消息 $i")
        })
        val edit = input("牛奶改成两盒",cid)
        respond(edit,calls(patch(original,JSONObject().put("title","两盒牛奶"))))
        val latest = card(original)
        db.sessions.store.trimCache()
        val entry = hasText("查看并确认",substring=true) and hasClickAction()
        open(latest,entry)
        compose.onNodeWithTag("proposal-card").assertDoesNotExist()
        compose.onNode(entry).performClick()
        await(hasText("确认添加") and isEnabled())
        compose.onNodeWithTag("draft-field-title").assertTextContains("两盒牛奶")
        val button = compose.onNodeWithText("确认添加").assertIsDisplayed()
        val bottom = button.fetchSemanticsNode().boundsInRoot.bottom
        val inputTop = compose.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot.top
        assertTrue("按钮底边 $bottom，输入框顶边 $inputTop",bottom <= inputTop)
        button.performClick()
        compose.waitForIdle()
        compose.waitUntil("原卡写入",9000) { runBlocking { rows(original).single().status=="done" } }
        assertEquals("pending",card(second).decisionStatus)
        assertEquals(1,taskList().size)
        compose.waitUntil("已决定的入口只读",9000) { compose.onAllNodes(entry).fetchSemanticsNodes().isEmpty() }
    }

    @Test fun onlyVisibleCurrentVersionGivesComposerReviewEvidence() = scenario {
        val original = posted(input("订阅58.65元"),entry("58.65","title" to "订阅"))
        val draft = ChatDraft(card(original),rows(original))
        val review = ProposalReviewState()
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides app, LocalProposalReview provides review) {
                QingjiTheme(darkTheme = false) {
                    ProposalCard(draft.rows,false,revision=draft.card.revision) {}
                }
            }
        }
        await(hasText("确认记账"))
        compose.runOnIdle {
            assertEquals(0,review.snapshot(listOf(draft)).length())
            review.composerTop = Float.MAX_VALUE
        }
        compose.waitForIdle()
        val evidence = compose.runOnIdle { review.snapshot(listOf(draft)) }
        assertEquals(1,evidence.length())
        assertEquals(draft.rows.single().id,evidence.getJSONObject(0).getJSONArray("selected").getLong(0))
        val changed = draft.copy(card=draft.card.copy(revision=draft.card.revision+1))
        compose.runOnIdle { assertEquals(0,review.snapshot(listOf(changed)).length()) }
        assertTrue(entries().isEmpty())
    }

    @Test fun explicitShowRendersActionableCardInCurrentMessage() = scenario {
        val original = posted(input("午餐25元"),entry("25","title" to "午餐"))
        val before = card(original)
        val t = input("我没有看到，重新发",original.conversationId)
        respond(t,calls(call("show_proposal","interactionId" to before.id,"revision" to before.revision)))
        val current = hasAnyAncestor(hasTestTag("chat-assistant-"+messages(t).last().id))
        open(before,current and hasTestTag("proposal-card"))
        compose.onNode(current and hasText("确认记账")).assertIsEnabled()
        assertEquals(before,card(original))
        assertTrue(entries().isEmpty())
    }

    @Test fun ignoredQuestionSurvivesWindowEvictionAndSkipRemainsAtOriginalAnchor() = scenario {
        val q = amountQuestion()
        val cid = q.conversationId
        val newer = input("先不说午饭，换个话题。", cid)
        turns.checkpoint(newer, "terminal", List(425) { i ->
            JSONObject().put("role", "assistant").put("content", "新的话题第 $i 条")
        })
        val original = turns.messages(cid).first()
        db.sessions.store.trimCache()
        val end = "新的话题第 424 条"
        open(q, hasText(end))
        val owner = hasAnyAncestor(hasTestTag("chat-assistant-" + q.messageId))
        val question = hasText(prompt) and owner
        val list = compose.onNode(hasScrollToIndexAction())
        fun scrollBack() {
            compose.onNodeWithText(prompt).assertDoesNotExist()
            compose.waitUntil("翻过 400 条消息窗口找到原问卡", 30_000) {
                list.performScrollToIndex(0)
                compose.onAllNodes(question).fetchSemanticsNodes().isNotEmpty()
            }
            list.performScrollToIndex(0)
            compose.onNode(question).assertIsDisplayed()
            compose.onAllNodesWithText(prompt).assertCountEquals(1)
        }
        scrollBack()
        await(hasText("跳过") and owner and isEnabled())
        val anchor = compose.onNode(question).fetchSemanticsNode().boundsInRoot.top
        compose.onNode(hasText("跳过") and owner).performClick()
        await(hasText("已跳过") and owner)
        assertEquals(anchor, compose.onNode(question).fetchSemanticsNode().boundsInRoot.top, 2f)
        val after = turns.messages(cid).first()
        assertEquals(original, after.dropLast(1))
        val event = after.last()
        assertEquals("user", event.role)
        assertEquals(q.messageId, event.replyToMessageId)
        assertEquals(q.id, event.interactionId)
        assertEquals("question_skipped", JSONObject(requireNotNull(event.payload)).getString("type"))
        await(hasContentDescription("回到最新"))
        compose.onNodeWithContentDescription("回到最新").performClick()
        await(hasText(requireNotNull(event.content)) and hasTestTag("chat-user-message"))
        compose.onNodeWithText(end).assertIsDisplayed()
        scrollBack()
        compose.onNode(hasText("已跳过") and owner).assertIsDisplayed()
        compose.onNode(hasText("其他金额") and owner).assertHasNoClickAction()
        compose.onNode(hasText("跳过") and owner).assertDoesNotExist()
        assertEquals(after, turns.messages(cid).first())
        assertTrue(entries().isEmpty())
    }
}
