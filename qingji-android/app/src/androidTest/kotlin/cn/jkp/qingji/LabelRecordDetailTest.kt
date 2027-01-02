package cn.jkp.qingji

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.closeSoftKeyboard
import androidx.test.espresso.Espresso.pressBack
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.idea.IdeaInput
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.ui.components.deletion.DeleteNotices
import cn.jkp.qingji.ui.components.deletion.LocalFeedbackHosted
import cn.jkp.qingji.ui.navigation.MineRoute
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LabelRecordDetailTest {
    @get:Rule val compose = createComposeRule()
    private val restore = StateRestorationTester(compose)
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
    private val app = AppContainer(context, databaseFactory = { db })

    @After fun close() = db.close()

    private fun text(value: String) = compose.onNodeWithText(value)
    private fun waitText(value: String) {
        compose.waitUntil(5000) { compose.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun openGroup(name: String, category: Boolean = false) {
        restore.setContent {
            QingjiTheme {
                CompositionLocalProvider(LocalAppContainer provides app, LocalFeedbackHosted provides true) {
                    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                        MineHost("system", {}, Modifier.fillMaxSize(), initialRoute = MineRoute.Labels)
                        DeleteNotices()
                    }
                }
            }
        }
        if (category) text("记账类别").performClick()
        waitText(name)
        text(name).performClick()
    }

    @Test fun ideaEditsStayOpenAndRemoveOnlyDetachesTag() {
        val id = runBlocking {
            val tag = app.ideas.addTag("阅读")
            app.ideas.save(null, IdeaInput("旧摘要", 1000L, setOf(tag), emptyList(), "读书笔记"))
        }
        openGroup("阅读")
        waitText("旧摘要")
        compose.onNodeWithTag("tagMember-$id").performTouchInput { click(Offset(width * 0.6f, height / 2f)) }
        val field = compose.onNodeWithContentDescription("想法内容")
        compose.waitUntil(5000) { compose.onAllNodesWithContentDescription("想法内容").fetchSemanticsNodes().isNotEmpty() }
        field.assertIsNotFocused().assertTextEquals("旧摘要").performTextReplacement("新摘要")
        closeSoftKeyboard()
        text("保存").performClick()
        waitText("已保存")
        compose.onNodeWithContentDescription("返回").performClick()
        waitText("新摘要")
        text("标签详情").assertIsDisplayed()
        text("移除").performTouchInput { click() }
        waitText("0 条想法")
        text("还没有想法").assertIsDisplayed()
        assertEquals("新摘要", runBlocking { app.ideas.findWithTags(id)?.idea?.content })
    }

    @Test fun restoredIdeaCanLeaveItsTagWithoutClosingEditor() {
        runBlocking {
            app.ideas.save(null, IdeaInput("看日落", 1000L, emptySet(), listOf("海边")))
        }
        openGroup("海边")
        waitText("看日落")
        text("看日落").performClick()
        waitText("保存")
        restore.emulateSavedInstanceStateRestore()
        waitText("保存")
        compose.onNodeWithContentDescription("编辑标签").performClick()
        compose.onNodeWithContentDescription("从这条想法移除海边").performClick()
        text("完成").performClick()
        text("保存").performClick()
        waitText("已保存")
        pressBack()
        waitText("0 条想法")
        text("标签详情").assertIsDisplayed()
        text("还没有想法").assertIsDisplayed()
    }

    @Test fun ledgerAmountOpensEntryAndChangingCategoryLeavesEmptyGroup() {
        val id = runBlocking {
            val food = app.ledger.addCategory("餐饮")
            app.ledger.addCategory("交通")
            app.ledger.save(null, LedgerInput("expense", false, "16", food, "午餐", 1000L))
        }
        openGroup("餐饮", category = true)
        waitText("午餐")
        compose.onNodeWithText("−¥16.00", useUnmergedTree = true).performTouchInput { click() }
        waitText("编辑账目")
        compose.onNodeWithContentDescription("金额（元）").assertIsNotFocused().performTextReplacement("28.50")
        closeSoftKeyboard()
        text("保存").performClick()
        waitText("−¥28.50")
        assertEquals(2850L, runBlocking { app.ledger.findEntry(id)?.amountFen })
        text("午餐").performClick()
        waitText("编辑账目")
        text("类别").performClick()
        text("交通").performClick()
        text("保存").performClick()
        waitText("0 笔账目")
        text("还没有账目").assertIsDisplayed()
        pressBack()
        text("当前类别").assertIsDisplayed()
    }

    @Test fun systemBackKeepsPositionAndDeleteCanBeUndoneFromCategory() {
        runBlocking {
            val food = app.ledger.addCategory("餐饮")
            repeat(36) {
                app.ledger.save(null, LedgerInput("expense", false, "8", food, "早餐$it", 10000L - it))
            }
        }
        openGroup("餐饮", category = true)
        waitText("36 笔账目")
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(21)
        val row = text("早餐20").assertIsDisplayed()
        val y = row.fetchSemanticsNode().boundsInRoot.top
        row.performTouchInput { click(Offset(width * 0.6f, height / 2f)) }
        waitText("编辑账目")
        pressBack()
        waitText("类别详情")
        assertEquals(y, row.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top, 1f)
        row.performClick()
        waitText("编辑账目")
        compose.onNodeWithContentDescription("删除账目").performClick()
        compose.confirmDeletion()
        compose.awaitUndo()
        text("类别详情").assertIsDisplayed()
        compose.waitUntil(5000) { compose.onAllNodesWithText("早餐20").fetchSemanticsNodes().isEmpty() }
        text("撤销").performClick()
        waitText("早餐20")
    }
}
