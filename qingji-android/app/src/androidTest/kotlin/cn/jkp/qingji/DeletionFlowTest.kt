package cn.jkp.qingji

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.pressBack
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.idea.IdeaInput
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.ui.components.deletion.DeleteNotices
import cn.jkp.qingji.ui.components.deletion.LocalFeedbackHosted
import cn.jkp.qingji.ui.ideas.IdeaScreen
import cn.jkp.qingji.ui.labels.LabelScreen
import cn.jkp.qingji.ui.labels.LabelTab
import cn.jkp.qingji.ui.ledger.LedgerScreen
import cn.jkp.qingji.ui.search.SearchScreen
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class DeletionFlowTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
    private val app = AppContainer(context, databaseFactory = { db })
    private val now = SystemTimeProvider.nowMillis()

    @After fun close() = db.close()

    private fun render(content: @Composable () -> Unit) {
        compose.setContent {
            QingjiTheme {
                CompositionLocalProvider(LocalAppContainer provides app, LocalFeedbackHosted provides true) {
                    Box(Modifier.fillMaxSize()) {
                        content()
                        DeleteNotices()
                    }
                }
            }
        }
    }

    private fun waitText(text: String) {
        compose.waitUntil(8000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun startSelection(label: String = "多选") {
        compose.onNodeWithText(label).assertIsDisplayed().performClick()
        compose.onNodeWithText("已选择 0 项").assertIsDisplayed()
        compose.onNodeWithTag("deleteSelection").assertIsNotEnabled().assertContentDescriptionEquals("删除选中的 0 项")
    }

    private fun selectTwo(text: String, label: String = "多选") {
        waitText(text)
        startSelection(label)
        compose.onNodeWithText(text).performClick()
        compose.onNodeWithText("已选择 1 项").assertExists()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText(text).performTouchInput { longClick() }
        compose.onNodeWithText("已选择 1 项").assertExists()
        compose.onNodeWithText("全选").performClick()
        compose.onNodeWithText("已选择 2 项").assertExists()
        compose.onNodeWithTag("deleteSelection").assertContentDescriptionEquals("删除选中的 2 项").performClick()
    }

    private fun confirmAndUndo(check: () -> Boolean) {
        compose.confirmDeletion()
        compose.awaitUndo()
        assertTrue(check())
        compose.onNodeWithText("撤销").performClick()
        compose.waitUntil(5000) { !check() }
    }

    @Test fun tasksCancelKeepsSelectionAndNavigationReturnsAfterDelete() {
        runBlocking {
            app.tasks.create("采购甲", "")
            app.tasks.create("采购乙", "")
            app.tasks.setCompleted(app.tasks.create("已完成的", ""), true)
        }
        compose.setContent {
            QingjiTheme { CompositionLocalProvider(LocalAppContainer provides app) { QingjiScreen() } }
        }
        waitText("采购甲")
        compose.onNodeWithText("采购甲").performTouchInput { longClick() }
        compose.onNode(hasText("多选") and hasAnyAncestor(isPopup())).assertDoesNotExist()
        compose.onNodeWithText("编辑").assertIsDisplayed()
        compose.onNodeWithText("删除").assertIsDisplayed()
        pressBack()
        val entry = compose.onNodeWithText("多选").fetchSemanticsNode().boundsInRoot
        val tab = compose.onNodeWithText("已完成").fetchSemanticsNode().boundsInRoot
        assertTrue(entry.left >= tab.right && entry.center.y in tab.top..tab.bottom)
        startSelection()
        compose.onNodeWithText("采购甲").performClick()
        compose.onNodeWithText("已选择 1 项").assertExists()
        compose.onNodeWithTag("bottomNavigation").assertDoesNotExist()
        compose.onNodeWithText("全选").performClick()
        compose.onNodeWithTag("deleteSelection").performClick()
        waitText("删除选中的 2 项待办？")
        pressBack()
        compose.onNodeWithText("已选择 2 项").assertExists()
        assertEquals(3, runBlocking { app.tasks.observeTasks().first().size })
        compose.onNodeWithTag("deleteSelection").performClick()
        confirmAndUndo { runBlocking { app.tasks.observeTasks().first().size == 1 } }
        compose.onNodeWithTag("bottomNavigation").assertExists()
        waitText("采购甲")
        waitText("采购乙")
    }

    @Test fun ideaBatchAndCancelSingle() {
        runBlocking { for (s in listOf("甲想法", "乙想法")) app.ideas.save(null, IdeaInput(s, now, emptySet(), emptyList())) }
        render { IdeaScreen() }
        waitText("甲想法")
        compose.onNodeWithText("甲想法").performClick()
        compose.onNodeWithText("选择").assertDoesNotExist()
        compose.onNodeWithContentDescription("删除想法").performClick()
        waitText("删除这条想法？")
        compose.onNode(hasText("甲想法", substring = true) and hasAnyAncestor(isDialog())).assertDoesNotExist()
        compose.onNodeWithText("删除后将从想法列表和搜索结果中移除，保留标签。").assertIsDisplayed()
        compose.onNodeWithTag("confirmDeletion").assertTextEquals("删除")
        compose.onNode(hasText("取消") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(2, runBlocking { app.ideas.observeIdeas().first().size })
        pressBack()
        selectTwo("甲想法", "选择")
        waitText("「甲想法」")
        compose.onNodeWithText("「乙想法」").assertIsDisplayed()
        confirmAndUndo { runBlocking { app.ideas.observeIdeas().first().isEmpty() } }
        waitText("乙想法")
    }

    @Test fun ledgerBatchOnlyTouchesShownMonth() {
        runBlocking {
            val category = app.ledger.addCategory("通勤")
            listOf("地铁", "公交", "上一年").forEachIndexed { i, s ->
                app.ledger.save(null, LedgerInput("expense", false, "2.50", category, s, if (i == 2) 100 else now))
            }
        }
        render { LedgerScreen() }
        selectTwo("地铁", "选择")
        confirmAndUndo { runBlocking { app.ledger.observeEntries(0, Long.MAX_VALUE).first().size == 1 } }
        waitText("公交")
    }

    @Test fun labelsSupportBatchRestore() {
        runBlocking { app.ideas.addTag("甲组"); app.ideas.addTag("乙组") }
        render { LabelScreen() }
        selectTwo("甲组")
        confirmAndUndo { runBlocking { app.ideas.observeTags().first().all { it.isDeleted } } }
        waitText("乙组")
    }

    @Test fun categoriesSupportBatchRestore() {
        runBlocking { app.ledger.addCategory("甲类"); app.ledger.addCategory("乙类") }
        render { LabelScreen(initialTab = LabelTab.Category) }
        selectTwo("甲类")
        confirmAndUndo { runBlocking { app.ledger.observeCategories().first().all { it.isDeleted } } }
        waitText("乙类")
    }

    @Test fun ideaSearchEditsDeletesAndUndoesWithoutLosingFilter() {
        runBlocking { app.ideas.save(null, IdeaInput("原来的记录", now, emptySet(), listOf("复盘"))) }
        render {
            SearchScreen(initialKind = cn.jkp.qingji.domain.search.SearchKind.IDEA, locked = true,
                detailHost = { target, close -> RecordDetailHost(target, onClose = close, manual = true) })
        }
        waitText("复盘")
        compose.onNodeWithText("复盘").performClick()
        waitText("原来的记录")
        compose.onNodeWithText("原来的记录").performClick()
        waitText("保存")
        compose.onNodeWithContentDescription("想法内容").performTextReplacement("修改后的记录")
        compose.onNodeWithText("保存").performClick()
        waitText("已保存")
        compose.onNodeWithContentDescription("想法内容").assertTextEquals("修改后的记录")
        pressBack()
        waitText("修改后的记录")
        compose.onNodeWithText("修改后的记录").performClick()
        waitText("保存")
        compose.onNodeWithContentDescription("删除想法").performClick()
        compose.confirmDeletion()
        compose.awaitUndo()
        waitText("还没有记录想法")
        compose.onNodeWithText("撤销").performClick()
        waitText("修改后的记录")
        compose.onNodeWithContentDescription("移除复盘").assertExists()
    }

    @Test fun searchOffersNoBatchActionsEvenWhenPaginated() {
        runBlocking { repeat(35) { app.tasks.create("分页项目$it", "") } }
        render { SearchScreen() }
        compose.onNodeWithTag("searchInput").performTextInput("分页项目")
        waitText("共 35 条")
        compose.onNodeWithText("多选").assertDoesNotExist()
        compose.onNodeWithTag("globalResults").performScrollToNode(hasText("分页项目0"))
        compose.onNodeWithTag("deleteSelection").assertDoesNotExist()
        assertEquals(35, runBlocking { app.tasks.observeTasks().first().size })
    }

    @Test fun calendarEditorConfirmsBeforeDeleting() {
        runBlocking { app.tasks.create("日历待办", "") }
        render { cn.jkp.qingji.ui.tasks.StoredTasksScreen() }
        waitText("日历待办")
        compose.onNodeWithContentDescription("切换到周视图").performClick()
        compose.onNodeWithText("多选").assertDoesNotExist()
        waitText("未安排 · 1")
        compose.onNodeWithText("未安排 · 1").performClick()
        compose.onNodeWithText("日历待办").performClick()
        waitText("待办详情")
        compose.onNodeWithText("编辑").performClick()
        waitText("编辑待办")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithContentDescription("删除待办").assertIsDisplayed().performClick()
        waitText("删除这项待办？")
        confirmAndUndo { runBlocking { app.tasks.observeTasks().first().isEmpty() } }
        waitText("未安排 · 1")
    }

    @Test fun ledgerDeleteAndUndoRestoreSearch() {
        runBlocking {
            val category = app.ledger.addCategory("外出")
            app.ledger.save(null, LedgerInput("expense", false, "23", category, "商务午餐", now))
        }
        render {
            SearchScreen(detailHost = { target, close -> RecordDetailHost(target, onClose = close, manual = true) })
        }
        compose.onNodeWithTag("searchInput").performTextInput("商务")
        waitText("商务午餐")
        compose.onNodeWithText("商务午餐").performClick()
        waitText("编辑账目")
        compose.onNodeWithText("保存").assertIsNotEnabled()
        compose.onNodeWithContentDescription("删除账目").performClick()
        compose.confirmDeletion()
        compose.awaitUndo()
        compose.onNodeWithTag("searchInput").assert(hasText("商务"))
        compose.onNodeWithText("撤销").performClick()
        waitText("商务午餐")
        assertEquals(1, runBlocking { app.ledger.observeEntries(0, Long.MAX_VALUE).first().size })
    }

    @Test fun taskSearchDetailReturnsToResultsWithUndo() {
        runBlocking { app.tasks.create("找回计划", "") }
        render {
            SearchScreen(detailHost = { target, close -> RecordDetailHost(target, onClose = close, manual = true) })
        }
        compose.onNodeWithTag("searchInput").performTextInput("找回")
        waitText("找回计划")
        compose.onNodeWithText("找回计划").performClick()
        waitText("编辑待办")
        compose.onNodeWithContentDescription("删除待办").assertIsDisplayed().performClick()
        compose.confirmDeletion()
        compose.awaitUndo()
        compose.onNodeWithTag("searchInput").assertExists()
        compose.onNodeWithText("撤销").performClick()
        waitText("找回计划")
        assertEquals(1, runBlocking { app.tasks.observeTasks().first().size })
    }

    @Test fun searchSameIdsAcrossTypesDoNotMix() {
        runBlocking {
            app.tasks.create("红苹果", "")
            app.tasks.create("青苹果", "")
            app.ideas.save(null, IdeaInput("苹果想法", now, emptySet(), emptyList()))
        }
        render { SearchScreen(detailHost = { target, close -> RecordDetailHost(target, onClose = close) }) }
        compose.onNode(hasSetTextAction()).performTextInput("苹果")
        waitText("共 3 条")
        compose.onNodeWithText("多选").assertDoesNotExist()
        compose.onNodeWithText("红苹果").assert(
            SemanticsMatcher.keyNotDefined(androidx.compose.ui.semantics.SemanticsActions.OnLongClick)
        ).performTouchInput { longClick() }
        // 普通点击区域长按松手仍打开当前记录，不切换选择模式。
        waitText("编辑待办")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        pressBack()
        waitText("苹果想法")
        compose.onNodeWithText("苹果想法").assertIsEnabled()
        compose.onNodeWithTag("deleteSelection").assertDoesNotExist()
        compose.onNodeWithText("全选").assertDoesNotExist()
        assertEquals(2, runBlocking { app.tasks.observeTasks().first().size })
        assertEquals(1, runBlocking { app.ideas.observeIdeas().first().size })
    }
}
