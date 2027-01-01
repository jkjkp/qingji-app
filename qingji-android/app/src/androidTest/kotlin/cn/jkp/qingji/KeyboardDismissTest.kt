package cn.jkp.qingji

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.data.ledger.LedgerCategoryEntity
import cn.jkp.qingji.data.task.TaskDetailsInput
import cn.jkp.qingji.data.task.TaskEntity
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.ui.components.QingjiPasswordField
import cn.jkp.qingji.ui.ledger.LedgerDetailEditor
import cn.jkp.qingji.ui.search.AmountFilterSheet
import cn.jkp.qingji.ui.chat.ChatComposer
import cn.jkp.qingji.ui.components.QingjiTextField
import cn.jkp.qingji.ui.ideas.IdeaEditor
import cn.jkp.qingji.ui.ideas.IdeaTagSheet
import cn.jkp.qingji.ui.tasks.TaskEditor
import org.junit.Assert.*
import org.junit.Test

class KeyboardDismissTest : KeyboardTouchFixture() {
    @Test fun switchFieldAndSaveOnFirstTap() {
        var saved = 0
        show {
            var first by remember { mutableStateOf("") }
            var second by remember { mutableStateOf("") }
            Column {
                QingjiTextField(first, { first = it }, "标题")
                QingjiTextField(second, { second = it }, "备注")
                Button({ saved++ }) { Text("保存") }
            }
        }
        val first = text("标题")
        val second = text("备注")
        touch(first.point())
        first.ime(true)
        first.performTextInput("保留草稿")
        touch(first.point(.2f))
        first.ime(true)
        touch(second.point())
        first.assertIsNotFocused()
        text("保留草稿").assertExists()
        second.ime(true)
        second.performTextInput("新增备注")
        touch(text("保存").point())
        second.ime(false)
        text("新增备注").assertExists()
        assertEquals(1, saved)
    }

    @Test fun chatSendsOnceAndLeavesClearingDraftToTheSender() {
        val sent = mutableListOf<String>()
        show {
            var draft by remember { mutableStateOf("") }
            ChatComposer({ draft }, { draft = it }, false, true, false, { sent.add(it) }, {})
        }
        val field = compose.onNode(hasSetTextAction())
        touch(field.point())
        field.ime(true)
        field.performTextInput("第一条消息")
        touch(action("发送").point())
        field.ime(false)
        field.assertTextEquals("第一条消息")
        assertEquals(listOf("第一条消息"), sent)
    }

    @Test fun ideaWhitespaceDismissesButTagOpensImmediately() {
        show {
            IdeaEditor(true, "", "", SystemTimeProvider.nowMillis(), emptyList(), emptyList(), false, {}, {}, Modifier.fillMaxSize())
        }
        val body = action("想法内容")
        body.ime(true)
        body.performTextInput("散步")
        touch(body.point(y = .85f))
        body.ime(false)
        body.assertTextEquals("散步")
        touch(body.point(y = .05f))
        body.ime(true)
        touch(action("编辑标签").point())
        val search = action("搜索或新建标签")
        search.assertIsDisplayed().ime(false)
        body.assertTextEquals("散步")
    }

    @Test fun ideaSaveWithKeyboardSubmitsOnceAndKeepsSelection() {
        val at = SystemTimeProvider.nowMillis()
        val writes = mutableListOf<String>()
        show {
            IdeaEditor(true, "", "", at, emptyList(), emptyList(), false, {},
                { writes += it.content }, Modifier.fillMaxSize())
        }
        val body = action("想法内容")
        body.ime(true)
        val draft = "散步时的记录\n".repeat(60) + "最后一行"
        body.performTextInput(draft)
        touch(text("保存").assertIsEnabled().point())
        body.ime(false)
        body.assertTextEquals(draft)
        assertEquals(TextRange(draft.length), body.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        assertEquals(listOf(draft), writes)
    }

    @Test fun tagSheetScrimKeepsSearchThenDismisses() {
        var closed = false
        show { IdeaTagSheet(emptyList(), emptyList(), emptyList(), { closed = true }) { _, _ -> } }
        val field = action("搜索或新建标签")
        touch(field.point())
        field.ime(true)
        field.performTextInput("待选标签")
        val scrim = text("编辑标签").point().let { Offset(it.x, it.y * .5f) }
        touch(scrim)
        field.ime(false)
        assertFalse(closed)
        text("新建并选用「待选标签」").assertExists()
        touch(scrim)
        compose.waitUntil(5000) { closed }
    }

    @Test fun dialogScrimKeepsDraftThenDismisses() {
        var closed = false
        val value = TextFieldState()
        show {
            AlertDialog(onDismissRequest = { closed = true },
                text = { QingjiPasswordField(value, "名称") },
                confirmButton = { TextButton({ closed = true }) { Text("完成") } })
        }
        val field = text("名称")
        touch(field.point())
        field.ime(true)
        field.performTextInput("未提交")
        val outside = field.point().let { Offset(it.x, it.y * .4f) }
        touch(outside)
        field.ime(false)
        assertFalse(closed)
        assertEquals("未提交", value.text.toString())
        touch(outside)
        compose.waitUntil(5000) { closed }
    }

    @Test fun outsideScrollKeepsInputActive() {
        val state = ScrollState(0)
        show {
            var value by remember { mutableStateOf("") }
            Column {
                QingjiTextField(value, { value = it }, "输入")
                Column(Modifier.verticalScroll(state)) {
                    repeat(40) { Text("第${it}行", Modifier.height(48.dp)) }
                }
            }
        }
        val field = text("输入")
        touch(field.point())
        field.ime(true)
        touch(text("第3行").point(), text("第0行").point())
        field.ime(true)
        assertTrue("滑动后应有实际偏移", compose.runOnIdle { state.value > 0 })
    }

    @Test fun ledgerSwitchAndSaveEachTakeOneTap() {
        var saved: LedgerInput? = null
        val at = SystemTimeProvider.nowMillis()
        val entry = LedgerInput("expense", false, "20", 1, "", at)
        val category = LedgerCategoryEntity(1, "午餐", createTime = at, updateTime = at)
        show { LedgerDetailEditor(entry, listOf(category), false, {}, { saved = it }, onDelete = {}) }
        val amount = action("金额（元）")
        touch(amount.point())
        amount.ime(true)
        amount.performTextReplacement("31.20")
        touch(text("收入").point())
        amount.ime(false)
        text("这是退款").assertIsDisplayed()
        text("31.20").assertExists()
        touch(action("备注").point())
        action("备注").ime(true)
        action("备注").performTextInput("两人")
        touch(text("保存").point())
        action("备注").ime(false)
        assertEquals(entry.copy(type = "income", amount = "31.20", note = "两人"), saved)
    }

    @Test fun amountKeyboardDoneOnlyDismissesAndBottomSaveSavesOnce() {
        val at = SystemTimeProvider.nowMillis()
        val entry = LedgerInput("expense", false, "20", 1, "", at)
        val category = LedgerCategoryEntity(1, "午餐", createTime = at, updateTime = at)
        val writes = mutableListOf<LedgerInput>()
        var busy by mutableStateOf(false)
        show {
            LedgerDetailEditor(entry, listOf(category), busy, {}, { writes += it; busy = true }, {})
        }
        val amount = action("金额（元）")
        touch(amount.point())
        amount.ime(true)
        amount.performTextReplacement("0")
        touch(text("保存").assertIsNotEnabled().point())
        amount.ime(true)
        amount.performTextReplacement("23")
        amount.performImeAction()
        amount.ime(false)
        assertTrue(writes.isEmpty())
        touch(amount.point())
        amount.ime(true)
        touch(text("保存").point())
        action("正在保存").assertIsDisplayed()
        action("删除账目").assertIsNotEnabled()
        assertEquals(listOf(entry.copy(amount = "23")), writes)
    }

    @Test fun taskDetailSaveStaysAboveKeyboardAndSavesOnce() {
        val writes = mutableListOf<TaskDetailsInput>()
        val task = TaskEntity(id = 1, title = "原事项", note = "", createTime = 1, updateTime = 1)
        show { TaskEditor(task, false, {}, { input, _ -> writes += input }, {}, fullPage = true) }
        val title = text("标题")
        touch(title.point())
        title.ime(true)
        title.performTextReplacement("改好")
        val view = (title.fetchSemanticsNode().root as ViewRootForTest).view
        fun keyboardTop(): Int? = compose.runOnIdle {
            val insets = ViewCompat.getRootWindowInsets(view)
            if (insets?.isVisible(WindowInsetsCompat.Type.ime()) == true) view.height - insets.getInsets(WindowInsetsCompat.Type.ime()).bottom else null
        }
        compose.waitUntil(5000) {
            val top = keyboardTop() ?: return@waitUntil false
            text("保存").fetchSemanticsNode().boundsInWindow.bottom <= top + 1f
        }
        touch(text("保存").point())
        title.ime(false, checkFocus = false)
        assertEquals(1, writes.size)
        assertEquals("改好", writes.single().title)
    }

    @Test fun ledgerBackAndDeleteProtectNoteDraft() {
        val at = SystemTimeProvider.nowMillis()
        val entry = LedgerInput("expense", false, "20", 1, "", at)
        val category = LedgerCategoryEntity(1, "午餐", createTime = at, updateTime = at)
        show { LedgerDetailEditor(entry, listOf(category), false, {}, {}, {}) }
        val note = action("备注")
        touch(note.point())
        note.ime(true)
        note.performTextInput("午餐")
        touch(action("返回").point())
        note.ime(false)
        text("放弃修改").assertDoesNotExist()
        touch(note.point())
        note.ime(true)
        touch(action("删除账目").point())
        note.ime(false)
        note.assert(hasText("午餐"))
        touch(action("返回").point())
        text("继续编辑").performClick()
        text("保存").assertIsEnabled()
    }

    @Test fun searchAmountSwitchesAndAppliesOnFirstTap() {
        var applied = false
        show { AmountFilterSheet(null, {}, { applied = true }) }
        val min = text("最小（元）")
        val max = text("最大（元）")
        touch(min.point())
        min.ime(true)
        min.performTextInput("12")
        touch(max.point())
        min.assertIsNotFocused()
        text("12").assertExists()
        max.ime(true)
        max.performTextInput("10")
        touch(text("应用").point())
        max.ime(true)
        assertFalse(applied)
        text("最小金额不能大于最大金额").assertExists()
        max.performTextReplacement("20")
        touch(text("应用").point())
        max.ime(false)
        assertTrue(applied)
    }
}
