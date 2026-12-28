package cn.jkp.qingji

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.*
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.idea.IdeaTagEntity
import cn.jkp.qingji.data.ledger.LedgerCategoryEntity
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.ui.ledger.LedgerEditor
import cn.jkp.qingji.domain.search.SearchKind
import cn.jkp.qingji.ui.chat.ChatComposer
import cn.jkp.qingji.ui.ideas.IdeaTagSheet
import cn.jkp.qingji.ui.search.ScopedSearchBar
import cn.jkp.qingji.ui.search.SearchKindTabs
import cn.jkp.qingji.ui.tasks.TaskEditor
import org.junit.Assert.*
import org.junit.Test

class KeyboardActionTest : KeyboardTouchFixture() {
    @Test fun chatDraftProtectsOtherActionsButAllowsTextModeAndInterrupt() {
        var other = 0
        val sent = mutableListOf<String>()
        show {
            var draft by remember { mutableStateOf("") }
            var amount by remember { mutableStateOf(true) }
            Column {
                Button({ other++ }) { Text("新对话") }
                ChatComposer({ draft }, { draft = it }, true, false, false, { sent.add(it) }, {},
                    amount = amount, onTextMode = { amount = false }, canInterrupt = true)
            }
        }
        val input = compose.onNode(hasSetTextAction())
        input.ime(true)
        input.performTextInput("15")
        touch(text("文字").point())
        input.ime(true)
        text("文字").assertDoesNotExist()
        input.performTextInput("元")
        touch(text("新对话").point())
        input.ime(false)
        assertEquals(0, other)
        input.assertTextEquals("15元")
        touch(input.point())
        input.ime(true)
        touch(text("停止并发送").point())
        input.ime(false)
        assertEquals(listOf("15元"), sent)
    }

    @Test fun tagsAllowConsecutiveSearchSelectionAndCreationBeforeDone() {
        var selected: Pair<List<Long>, List<String>>? = null
        val tags = listOf(IdeaTagEntity(8L, "生活", createTime = 1L, updateTime = 1L))
        show {
            IdeaTagSheet(tags, emptyList(), emptyList(), {}) { ids, pending -> selected = ids to pending }
        }
        val input = action("搜索或新建标签")
        touch(input.point())
        input.ime(true)
        input.performTextInput("生活")
        touch(compose.onNode(hasText("生活") and hasClickAction() and !hasSetTextAction()).point())
        input.ime(true)
        action("从这条想法移除生活").assertIsDisplayed()
        input.performTextInput("散步")
        touch(text("新建并选用「散步」").point())
        input.ime(true)
        action("从这条想法移除散步").assertIsDisplayed()
        assertNull(selected)
        touch(text("完成").point())
        input.ime(false)
        assertEquals(listOf(8L) to listOf("散步"), selected)
    }

    @Test fun taskEditorSwitchesFieldsAndOpensPickerWithoutReopeningKeyboard() {
        show { TaskEditor(null, false, {}, { _, _ -> }, null) }
        val title = text("标题")
        val note = text("备注（可选）")
        touch(title.point())
        title.ime(true)
        title.performTextInput("约好见面")
        touch(note.point())
        note.ime(true)
        note.performTextInput("带资料")
        touch(action("时间，添加时间").point())
        text("选择时刻").assertDoesNotExist()
        text("具体时间").assertIsDisplayed()
        touch(text("关闭").point())
        note.ime(false)
        text("带资料").assertExists()
        text("约好见面").assertExists()
    }

    @Test fun ideaSearchClearKeepsKeyboardAndReturnDismissesBeforeLeaving() {
        var closed = false
        show {
            cn.jkp.qingji.ui.search.ScopedSearchBar(
                androidx.compose.foundation.text.input.rememberTextFieldState(),
                remember { FocusRequester() }, { closed = true }, {}, "搜索想法内容或标签",
            )
        }
        val input = compose.onNodeWithTag("searchInput")
        touch(input.point())
        input.ime(true)
        input.performTextInput("旅行")
        touch(action("清空关键词").point())
        input.ime(true)
        text("旅行").assertDoesNotExist()
        touch(action("返回").point())
        input.ime(false)
        assertFalse(closed)
        touch(action("返回").point())
        assertTrue(closed)
    }

    @Test fun searchKeepsInputForTypeAndClearButOpensResultImmediately() {
        var selected: SearchKind? = null
        var opened = 0
        show {
            val value = rememberTextFieldState()
            Column(Modifier.padding(top = 4.dp)) {
                ScopedSearchBar(value, remember { FocusRequester() }, {}, {}, "搜索待办、账目、想法")
                SearchKindTabs(emptySet(), emptySet(), { selected = it }, {})
                Button({ opened++ }) { Text("查看记录") }
            }
        }
        val input = compose.onNodeWithTag("searchInput")
        touch(input.point())
        input.ime(true)
        input.performTextInput("周末")
        touch(text("待办").point())
        input.ime(true)
        assertEquals(SearchKind.TODO, selected)
        text("周末").assertExists()
        touch(action("清空关键词").point())
        input.ime(true)
        text("周末").assertDoesNotExist()
        input.performTextInput("出游")
        touch(text("查看记录").point())
        input.ime(false)
        assertEquals(1, opened)
        text("出游").assertExists()
    }

    @Test fun invalidAmountKeepsBothFieldsAndCanBeCorrectedWithoutAnotherTap() {
        var error: String? = null
        var saved: LedgerInput? = null
        val categories = listOf(LedgerCategoryEntity(1L, "午餐", createTime = 1, updateTime = 1))
        show {
            var amount by remember { mutableStateOf("") }
            var note by remember { mutableStateOf("") }
            LedgerEditor(
                "expense", false, amount, 1, "", note, "2026-12-20", "11:00", categories, null, false,
                {}, {}, { amount = it }, {}, {}, { note = it }, {}, {}, { saved = it }, { error = it },
            )
        }
        val amount = text("金额（元）")
        val note = text("备注（可选）")
        touch(amount.point())
        amount.ime(true)
        amount.performTextInput("1.111")
        touch(note.point())
        note.ime(true)
        note.performTextInput("两人")
        touch(text("保存账目").performScrollTo().point())
        amount.ime(true)
        assertNotNull(error)
        assertNull(saved)
        text("1.111").assertExists()
        text("两人").assertExists()
        amount.performTextReplacement("31.20")
        touch(text("保存账目").performScrollTo().point())
        amount.ime(false)
        assertEquals("31.20", saved?.amount)
        assertEquals("两人", saved?.note)
    }

    @Test fun chatStopAndBlankDoNotSubmitTheDraft() {
        var stopped = 0
        var sent = 0
        show {
            var draft by remember { mutableStateOf("") }
            Column {
                Text("消息正文", Modifier.height(48.dp))
                ChatComposer({ draft }, { draft = it }, true, false, false, { sent++ }, { stopped++ })
            }
        }
        val input = compose.onNode(hasSetTextAction())
        touch(input.point())
        input.ime(true)
        touch(text("消息正文").point())
        input.ime(false)
        touch(input.point())
        input.ime(true)
        input.performTextInput("还没写完")
        touch(action("停止").point())
        input.ime(false)
        input.assertTextEquals("还没写完")
        assertEquals(1, stopped)
        assertEquals(0, sent)
    }
}
