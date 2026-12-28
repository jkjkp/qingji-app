package cn.jkp.qingji.ui.chat

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.AppUiPacks
import cn.jkp.qingji.data.conversation.session.ChatSlice
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.ui.theme.QingjiTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class V2DraftPresentationTest {
    @get:Rule val compose = createComposeRule()
    private val cid = "00000000-0000-4000-8000-000000000090"
    private val card = SessionInteraction(
        id = 6, conversationId = cid, turnId = 42, messageId = 8, blockId = "demo", type = "proposal",
        blocking = false, decisionStatus = "pending", executionStatus = "idle", batchId = "range",
        definition = "{}", createdTime = 1, updatedTime = 1)
    private val row = SessionProposal(id = 7, conversationId = cid, turnId = 42,
        requestId = "demo", tool = "propose_task", targetType = "task", status = "placed", batchId = "range",
        createTime = 1, updateTime = 1, payload = """{"after":{"title":"去 YONEX 取拍子","note":"下午三点穿好，三点后再去",
        "startDate":"2026-12-27","startTime":"15:00","dueDate":"2026-12-27","dueTime":"19:00",
        "startReminder":true,"dueReminder":true}}""")
    private val other = row.copy(id = 8, requestId = "other", payload = """{"after":{"title":"带杯子"}}""")
    private var revision by mutableStateOf(card)
    private var changed by mutableStateOf(row)
    private var selection: Set<Long>? = null
    private var sent: Pair<String, DraftTarget?>? = null
    private lateinit var state: ChatStateHolder
    private lateinit var hideKeyboard: () -> Unit
    private lateinit var keyboardHidden: () -> Boolean
    private val restore = StateRestorationTester(compose)
    private fun field(name: String) = compose.onNodeWithTag("draft-field-$name")

    @Composable
    private fun Content(batch: Boolean = false, width: Int = 420) {
        state = rememberSaveable(saver = ChatStateHolder.Saver) { ChatStateHolder(cid) }
        val rows = if (batch) listOf(changed, other) else listOf(changed)
        val drafts = ChatSlice(interactions = listOf(revision), cards = rows).chatDrafts(cid)
        val items = rows.map { ProposalItem(it.id, describe(it), it.tool, it.targetType) }
        val block = ChatBlock.Proposal("demo", revision, rows, items)
        val actions = ChatActions(
            send = { sent = it to state.reference },
            confirm = { target, ids -> assertEquals(revision, target); selection = ids },
            cancel = { error("不应取消") }, respond = { _, _ -> error("不应回答") },
            edit = { _, _, _ -> error("不应直接保存") }, retry = {}, open = { _, _ -> },
            reference = { state.reference = it },
        )
        Surface(Modifier.widthIn(max = width.dp).fillMaxSize().testTag("draft-screen")) {
            Column {
                ChatTopBar("取拍子", false, rememberLazyListState(), {}, {})
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(12.dp)) {
                    ChatMessageItem(ChatEntry(7, "user", "明天去 YONEX 取拍子，下午三点到七点", null, emptyList(), 0),
                        busy = false, blocked = false, actions = actions)
                    Spacer(Modifier.height(8.dp))
                    ChatMessageItem(ChatEntry(8, "assistant", null, null, listOf(block), 1),
                        busy = false, blocked = false, actions = actions)
                }
                ChatComposer({ state.draft }, { state.draft = it }, false, true, false, actions.send, {},
                    modifier = Modifier.padding(12.dp), reference = state.reference, drafts = drafts,
                    clearReference = { state.reference = null })
            }
        }
    }

    private fun show(batch: Boolean = false) {
        restore.setContent {
            val keyboard = LocalSoftwareKeyboardController.current
            val view = LocalView.current
            val ime = WindowInsets.ime
            val density = LocalDensity.current
            hideKeyboard = { keyboard?.hide() }
            keyboardHidden = {
                ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime()) == false &&
                    ime.getBottom(density) == 0
            }
            QingjiTheme(darkTheme = false) { Content(batch) }
        }
    }

    private fun capture(name: String) {
        val image = compose.onNodeWithTag("draft-screen").captureToImage().asAndroidBitmap()
        val dir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        File(dir, "v2-draft-$name.png").outputStream().use {
            assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    @Test fun allRegisteredPacksInBothModesAndLargeTextAt320dp() {
        var pack by mutableStateOf(AppUiPacks.all.first())
        var dark by mutableStateOf(false)
        var narrow by mutableStateOf(false)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, if (narrow) 1.5f else 1f)) {
                QingjiTheme(darkTheme = dark, spec = pack.themeSpec(dark), overrides = pack.componentOverrides) {
                    Content(width = if (narrow) 320 else 420)
                }
            }
        }
        assertTrue(AppUiPacks.all.isNotEmpty())
        assertEquals(AppUiPacks.all.size, AppUiPacks.all.map { it.meta.id }.distinct().size)
        for ((index, current) in AppUiPacks.all.withIndex()) {
            for (night in listOf(false, true)) {
                compose.runOnIdle { pack = current; dark = night }
                compose.onAllNodesWithText("草稿", substring = true).assertCountEquals(0)
                compose.onNodeWithText("要添加这条待办吗？").assertExists()
                compose.onNodeWithText("确认添加").assertHasClickAction()
                compose.onAllNodesWithText("2026-12-27").assertCountEquals(1)
                field("startTime").assertHasClickAction().assertContentDescriptionContains("开始时间，15:00")
                field("dueTime").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
                capture("pack-$index-" + if (night) "dark" else "light")
            }
        }
        compose.runOnIdle { narrow = true }
        field("dueTime").performScrollTo().assertIsDisplayed()
        assertEquals(field("startTime").fetchSemanticsNode().boundsInRoot.top,
            field("dueTime").fetchSemanticsNode().boundsInRoot.top, 1f)
        capture("320-large")
        compose.onNodeWithText("确认添加").performScrollTo().assertIsDisplayed()
    }

    @Test fun referenceSwitchRecreationAndSendTargetsExactlyOneField() {
        show()
        field("startTime").performClick()
        compose.onNode(hasSetTextAction()).assertIsFocused().performTextInput("改成八点")
        field("dueTime").performScrollTo().performClick()
        restore.emulateSavedInstanceStateRestore()
        // 仅收起输入法，保持输入焦点和真实引用，避免窗口平移时截出被裁剪的卡片。
        compose.runOnIdle { hideKeyboard() }
        compose.waitUntil("等待键盘收起", 5_000) { compose.runOnUiThread { keyboardHidden() } }
        compose.onNodeWithContentDescription("选择对话").assertIsDisplayed()
        field("title").assertIsDisplayed()
        compose.onNodeWithText("去 YONEX 取拍子 · 截止时间").assertIsDisplayed()
        compose.onNodeWithContentDescription("移除引用").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).assertIsFocused().assertTextContains("改成八点")
        capture("reference")
        compose.onNodeWithContentDescription("发送").performClick()
        assertEquals("改成八点" to DraftTarget.from(card, row.id, "dueTime"), sent)
        assertNull(selection)
    }

    @Test fun staleVersionBlocksSendUntilRemovedAndPreservesText() {
        show()
        field("title").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("新标题")
        compose.runOnIdle { revision = card.copy(revision = card.revision + 1) }
        compose.onNodeWithText("内容已变化，请重新选择或移除引用").assertExists()
        compose.onNodeWithContentDescription("发送").assertIsNotEnabled()
        compose.onNodeWithContentDescription("移除引用").assertTouchHeightIsEqualTo(48.dp).performClick()
        compose.onNode(hasSetTextAction()).assertTextContains("新标题")
        compose.onNodeWithContentDescription("发送").assertIsEnabled().performClick()
        assertEquals("新标题" to null, sent)
    }

    @Test fun liveBatchSelectionSurvivesSuspensionThenHistoryIsReadOnly() {
        show(batch = true)
        compose.onNodeWithContentDescription("第 2 项").performScrollTo().performClick()
        compose.onNodeWithText("确认所选（1）").assertExists()
        compose.runOnIdle { revision = card.copy(revision = 2, definition = """{"suspended":true}""") }
        compose.onNodeWithText("继续").assertHasClickAction()
        compose.onNodeWithText("编辑").assertDoesNotExist()
        compose.onNodeWithText("确认所选（1）").assertDoesNotExist()
        field("title").assertDoesNotExist()
        compose.runOnIdle { revision = card.copy(revision = 3) }
        compose.onNodeWithText("确认所选（1）").performScrollTo().performClick()
        assertEquals(setOf(row.id), selection)
        compose.runOnIdle {
            revision = card.copy(revision = 4, decisionStatus = "confirmed", executionStatus = "succeeded",
                response = """{"selected":[7]}""")
        }
        compose.onNodeWithText("已跳过").assertExists()
        compose.onNodeWithText("编辑").assertDoesNotExist()
        field("title").assertDoesNotExist()
        compose.onNodeWithText("草稿 1").assertDoesNotExist()
        compose.onNodeWithText("收起明细").performScrollTo().performClick()
        compose.onNodeWithText("展开本批 2 项 ›").performClick()
        compose.onNodeWithText("已跳过").assertExists()
    }

    @Test fun foregroundDiffEmphasizesOnlyChangedEndpointThenExpires() {
        show()
        val updated = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "已更新")
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { changed = row.copy(payload = row.payload.replace("19:00", "20:00")) }
        compose.mainClock.advanceTimeBy(100)
        compose.onNode(updated and hasTestTag("draft-field-dueTime")).assertExists()
        compose.onAllNodes(updated).assertCountEquals(1)
        compose.mainClock.advanceTimeBy(1800)
        compose.onAllNodes(updated).assertCountEquals(0)
        compose.mainClock.autoAdvance = true
    }

    @Test fun crossDayShowsBothDatesAndCanEditOnlyOneDate() {
        changed = row.copy(payload = row.payload.replace("\"dueDate\":\"2026-12-27\"", "\"dueDate\":\"2026-12-28\""))
        show()
        field("startDate").assertTextContains("2026-12-27")
        field("dueDate").assertTextContains("2026-12-28").performScrollTo().performClick()
        assertEquals(DraftTarget.from(card, row.id, "dueDate"), state.reference)
    }

    @Test fun editorRefusesAnotherVersionWhileOpen() {
        show()
        compose.onNodeWithText("编辑").performClick()
        compose.runOnIdle { revision = card.copy(revision = 5) }
        compose.onNodeWithText("内容已变化，请关闭后重新核对。").assertExists()
        compose.onNodeWithText("保存修改").assertDoesNotExist()
        compose.onNodeWithText("关闭").performClick()
        assertNull(sent)
        assertNull(selection)
    }
}
