package cn.jkp.qingji

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.closeSoftKeyboard
import androidx.test.espresso.Espresso.pressBack
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.idea.IdeaInput
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.domain.time.TimeProvider
import cn.jkp.qingji.ui.search.SearchScreen
import cn.jkp.qingji.ui.theme.QingjiTheme
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test

class GlobalSearchTest : KeyboardTouchFixture() {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
    private val now = LocalDateTime.parse("2026-12-25T14:30").atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val app = AppContainer(context, TimeProvider { now }, databaseFactory = { db })
    private val restore = StateRestorationTester(compose)
    private val input get() = compose.onNodeWithTag("searchInput")

    @After fun close() = db.close()

    private fun render(scale: Float = 1f) {
        runBlocking {
            app.tasks.create("买充电线", "")
            val category = app.ledger.addCategory("购物")
            app.ledger.save(null, LedgerInput("expense", false, "14", category, "购买充电线", now))
            app.ideas.save(null, IdeaInput("下次买一根长一点的充电线", now, emptySet(), listOf("出行")))
            app.ideas.save(null, IdeaInput("整理旅行清单", now - 14 * 86400000L, emptySet(), listOf("旅行")))
        }
        restore.setContent {
            QingjiTheme(darkTheme = scale > 1f) {
                CompositionLocalProvider(LocalAppContainer provides app,
                    LocalDensity provides Density(LocalDensity.current.density, scale)) {
                    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                        Box(Modifier.safeDrawingPadding().imePadding().wrapContentSize(androidx.compose.ui.Alignment.TopStart)
                            .widthIn(max = if (scale > 1f) 320.dp else 900.dp)) {
                            SearchScreen(detailHost = { target, close ->
                                RecordDetailHost(target, onClose = close, manual = true)
                            })
                        }
                    }
                }
            }
        }
    }

    private fun waitFor(label: String) {
        compose.waitUntil(8000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun idle() {
        text("多选").assertDoesNotExist()
        listOf("taskResults", "ideaResults", "globalResults", "deleteSelection").forEach {
            compose.onNodeWithTag(it).assertDoesNotExist()
        }
        compose.onAllNodesWithText("充电线", substring = true).assertCountEquals(0)
    }

    @Test fun tabsOnlyNarrowScopeAndShowTheirOwnShortcuts() {
        render()
        closeSoftKeyboard()
        waitFor("本周想法")
        idle()
        text("待办").performClick()
        waitFor("今天到期")
        text("状态").assertExists()
        text("金额").assertDoesNotExist()
        idle()
        text("账目").performClick()
        waitFor("本月退款")
        text("金额").assertExists()
        text("状态").assertDoesNotExist()
        idle()
        text("想法").performClick()
        waitFor("按标签查找")
        text("收支").assertDoesNotExist()
        idle()
        text("全部").performClick()
        text("本周想法").performClick()
        waitFor("找到 1 条想法")
        text("整理旅行清单").assertDoesNotExist()
        text("重置").performClick()
        waitFor("按标签查找")
        idle()
    }

    @Test fun keywordSurvivesTabsAndClearKeepsKeyboard() {
        render()
        input.ime(true)
        input.performTextInput("充电线")
        waitFor("共 3 条")
        text("下次买一根长一点的充电线").assertExists()
        text("多选").assertDoesNotExist()
        for (kind in listOf("待办", "账目", "想法")) {
            touch(text(kind).point())
            input.ime(true)
            waitFor("找到 1 条$kind")
            input.assert(hasText("充电线"))
            text("多选").assertDoesNotExist()
        }
        touch(action("清空关键词").point())
        input.ime(true)
        waitFor("按标签查找")
        idle()
        touch(text("账目").point())
        touch(text("今日支出").point())
        input.ime(false)
        waitFor("购买充电线")
        text("购买充电线").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnLongClick))
        touch(text("购买充电线").point())
        waitFor("编辑账目")
        closeSoftKeyboard()
        pressBack()
        waitFor("购买充电线")
        input.assertIsNotFocused()
        action("移除今天").assertExists()
    }

    @Test fun filtersAndKeywordSurviveConflictAndRestore() {
        render()
        closeSoftKeyboard()
        text("本月支出").performClick()
        waitFor("购买充电线")
        input.performTextInput("充电线")
        text("待办").performClick()
        text("取消").performClick()
        action("移除支出").assertExists()
        text("想法").performClick()
        text("移除条件").performClick()
        waitFor("找到 1 条想法")
        input.assert(hasText("充电线"))
        action("移除本月").assertExists()
        action("移除支出").assertDoesNotExist()
        restore.emulateSavedInstanceStateRestore()
        waitFor("找到 1 条想法")
        input.assert(hasText("充电线"))
        action("清空关键词").performClick()
        waitFor("找到 2 条想法")
        text("整理旅行清单").assertExists()
        action("移除本月").performClick()
        waitFor("按标签查找")
        idle()
    }

    @Test fun tagMatchesInAllAndCanBeRemovedExplicitly() {
        render()
        input.performTextInput("出行")
        waitFor("共 1 条")
        text("下次买一根长一点的充电线").assertExists()
        action("清空关键词").performClick()
        closeSoftKeyboard()
        text("想法").performClick()
        waitFor("按标签查找")
        text("出行").performClick()
        waitFor("找到 1 条想法")
        text("账目").performClick()
        text("移除条件").performClick()
        waitFor("本月收入")
        idle()
    }

    @Test fun secondPageSurvivesDetailAndStateRestore() {
        runBlocking { repeat(42) { app.tasks.create("清点第${it}项", "") } }
        render()
        input.performTextInput("清点")
        waitFor("共 42 条")
        closeSoftKeyboard()
        val list = compose.onNodeWithTag("globalResults")
        list.performScrollToIndex(30)
        compose.waitUntil(8000) {
            list.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.IndexForKey]("TODO-35") == 35
        }
        list.performScrollToIndex(35)
        text("清点第34项").assertIsDisplayed().performClick()
        waitFor("编辑待办")
        closeSoftKeyboard()
        pressBack()
        waitFor("清点第34项")
        input.assertIsNotFocused()
        restore.emulateSavedInstanceStateRestore()
        waitFor("清点第34项")
        text("清点第34项").assertIsDisplayed()
    }

    @Test fun moreFiltersShowTheEffectiveScopeAndResetToAll() {
        render()
        closeSoftKeyboard()
        text("更多筛选").performClick()
        text("支出").performScrollTo().performClick()
        waitFor("购买充电线")
        text("已按账目条件筛选，只显示账目").assertExists()
        text("全部").assertIsSelected()
        action("移除支出").performClick()
        waitFor("本周账目")
        idle()
    }

    @Test fun narrowDarkLayoutAndEmptyResultRecovery() {
        render(1.5f)
        closeSoftKeyboard()
        text("账目").performClick()
        text("本月收入").performScrollTo().performClick()
        waitFor("没有找到相关账目")
        action("移除收入").assertIsDisplayed().performClick()
        waitFor("购买充电线")
        action("移除本月").performClick()
        waitFor("今日支出")
        idle()
    }
}
