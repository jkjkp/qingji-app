package cn.jkp.qingji

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.ledger.LedgerCategoryEntity
import cn.jkp.qingji.ui.ledger.LedgerDetailEditor
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.closeSoftKeyboard
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.ledger.LedgerEntryEntity
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.ui.ledger.LedgerScreen
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class LedgerDetailEditorTest {
    @get:Rule val compose = createComposeRule()

    private fun text(value: String) = compose.onNodeWithText(value)
    private fun field(value: String) = compose.onNodeWithContentDescription(value)
    private val restore = StateRestorationTester(compose)
    @Volatile private var closed = false
    private lateinit var root: android.view.View

    private fun edit(deleted: Boolean = false, test: () -> Unit): LedgerEntryEntity {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        val repo = LedgerRepository(db)
        val at = SystemTimeProvider.nowMillis() / 60000 * 60000 + 12345
        try {
            val id = runBlocking {
                val category = repo.addCategory("餐饮")
                repo.addCategory("交通")
                val id = repo.save(null, LedgerInput("expense", false, "20", category, "午餐", at))
                if (deleted) repo.deleteCategory(category)
                id
            }
            restore.setContent {
                root = LocalView.current.rootView
                QingjiTheme {
                    LedgerScreen(Modifier.safeDrawingPadding(), suppliedRepository = repo,
                        openEntryId = id, onClose = { closed = true })
                }
            }
            compose.waitUntil(5000) { compose.onAllNodesWithText("保存").fetchSemanticsNodes().isNotEmpty() }
            test()
            compose.waitUntil(5000) { closed }
            val saved = runBlocking { requireNotNull(repo.findEntry(id)) }
            assertEquals(at, saved.occurredTime)
            return saved
        } finally { db.close() }
    }

    @Test fun manualForeignAmountRequiresPreviewAndPersistsOriginal() {
        val saved = edit {
            text("用外币记账").performScrollTo().performClick()
            text("原币金额").performTextInput("68.8")
            closeSoftKeyboard()
            text("手动汇率").performClick()
            text("1 USD 折合人民币（元）").performTextInput("7.15")
            closeSoftKeyboard()
            text("换算").performClick()
            text("¥491.92").assertExists()
            text("使用此金额").performClick()
            text("保存").assertIsEnabled().performClick()
        }
        assertEquals(49192L, saved.amountFen)
        assertEquals("USD", cn.jkp.qingji.domain.ledger.ForeignMoney.decode(saved.fxSnapshot!!).currency)
    }

    @Test fun validateAmountChangeCategoryAndSaveRefund() {
        val saved = edit {
            val amount = field("金额（元）").assertIsNotFocused()
            text("保存").assertIsNotEnabled()
            amount.performTextReplacement("0")
            text("金额必须大于零").assertIsDisplayed()
            amount.performTextReplacement("20.001")
            text("保存").assertIsNotEnabled()
            amount.performTextReplacement("20.0")
            text("保存").assertIsNotEnabled()
            amount.performTextReplacement("30.25")
            closeSoftKeyboard()
            text("类别").performClick()
            text("交通").performClick()
            text("选择类别").assertDoesNotExist()
            text("交通").assertIsDisplayed()
            text("发生时间").performClick()
            text("清除时刻").assertDoesNotExist()
            text("清除发生时间").assertDoesNotExist()
            text("取消").performClick()
            text("收入").performClick()
            text("这是退款").performClick()
            text("支出").performClick()
            text("这是退款").assertDoesNotExist()
            text("收入").performClick()
            text("这是退款").assertIsOff().performClick()
            text("保存").assertIsEnabled().performClick()
        }
        assertEquals("income", saved.entryType)
        assertTrue(saved.isRefund)
        assertEquals(3025L, saved.amountFen)
        assertEquals(2L, saved.categoryId)
    }

    @Test fun onlyTitleChangesAndSurvivesRestore() {
        val saved = edit {
            field("标题").performScrollTo().performTextReplacement("  晚饭  ")
            closeSoftKeyboard()
            restore.emulateSavedInstanceStateRestore()
            text("保存").assertIsEnabled().performClick()
        }
        assertEquals("晚饭", saved.title)
        assertEquals("午餐", saved.note)
    }

    @Test fun draftSurvivesRestoreAndDiscardDoesNotWrite() {
        val saved = edit {
            field("备注").performTextReplacement("午餐\n两人")
            closeSoftKeyboard()
            restore.emulateSavedInstanceStateRestore()
            text("午餐\n两人").assertExists()
            field("返回").performClick()
            text("继续编辑").performClick()
            field("返回").performClick()
            text("放弃修改").performClick()
        }
        assertEquals("午餐", saved.note)
    }

    @Test fun keyboardKeepsSaveAboveImeAndFieldsVisible() {
        fun keyboardTop(): Int? = compose.runOnIdle {
            val insets = requireNotNull(ViewCompat.getRootWindowInsets(root))
            val ime = WindowInsetsCompat.Type.ime()
            if (insets.isVisible(ime)) root.height - insets.getInsets(ime).bottom else null
        }
        edit {
            assertNull(keyboardTop())
            val bar = text("编辑账目").fetchSemanticsNode().boundsInWindow
            val delete = field("删除账目").fetchSemanticsNode().boundsInWindow
            val initial = text("保存").fetchSemanticsNode().boundsInWindow
            assertTrue(delete.center.y in bar.top..bar.bottom && bar.right <= delete.left)
            assertTrue(initial.top >= bar.bottom)
            for (name in listOf("金额（元）", "备注")) {
                field(name).performClick()
                compose.waitUntil(8000) { keyboardTop() != null }
                if (name == "备注") field(name).performTextReplacement("分行备注\n".repeat(6))
                compose.waitUntil(5000) {
                    val save = text("保存").fetchSemanticsNode().boundsInWindow
                    val input = field(name).getUnclippedBoundsInRoot()
                    val top = keyboardTop() ?: return@waitUntil false
                    with(compose.density) {
                        save.bottom <= top + 1f && input.top.toPx() >= bar.bottom &&
                            input.bottom.toPx() <= save.top + 1f && input.bottom > input.top &&
                            input.bottom.toPx() <= top + 1f
                    }
                }
                closeSoftKeyboard()
                compose.waitUntil(5000) { keyboardTop() == null }
            }
            field("返回").performClick()
            text("放弃修改").performClick()
        }
    }

    @Test fun largeTextOnNarrowScreenKeepsActionsAndScrollIndependent() {
        val at = SystemTimeProvider.nowMillis()
        val entry = LedgerInput("expense", false, "128.00", 1, "午餐", at)
        val category = LedgerCategoryEntity(1, "餐饮", createTime = at, updateTime = at)
        compose.setContent {
            QingjiTheme(darkTheme = true) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    Box(Modifier.safeDrawingPadding().wrapContentSize().size(320.dp, 380.dp)) {
                        LedgerDetailEditor(entry, listOf(category), false, {}, {}, {})
                    }
                }
            }
        }
        val title = text("编辑账目").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val delete = field("删除账目").assertIsDisplayed()
            .assertTouchWidthIsEqualTo(48.dp).assertTouchHeightIsEqualTo(48.dp)
            .fetchSemanticsNode().boundsInRoot
        assertTrue(title.right <= delete.left)
        val save = text("保存").assertIsDisplayed().assertIsNotEnabled()
        val before = save.fetchSemanticsNode().boundsInRoot
        assertTrue(before.top >= delete.bottom)
        field("备注").performScrollTo().assertIsDisplayed().performTextReplacement("多行备注\n第二行")
        closeSoftKeyboard()
        assertEquals(before, save.assertIsEnabled().fetchSemanticsNode().boundsInRoot)
    }

    @Test fun noteOnlyEditKeepsDeletedCategoryAndExactTime() {
        val saved = edit(deleted = true) {
            text("餐饮（已删除）").assertExists()
            field("备注").performTextReplacement("午餐\n两人")
            text("保存").assertIsDisplayed().assertIsEnabled().performClick()
        }
        assertEquals("午餐\n两人", saved.note)
        assertEquals(1L, saved.categoryId)
    }
}
