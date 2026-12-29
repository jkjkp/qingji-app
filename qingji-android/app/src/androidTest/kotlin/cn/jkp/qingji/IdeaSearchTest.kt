package cn.jkp.qingji

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.closeSoftKeyboard
import androidx.test.espresso.Espresso.pressBack
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.idea.IdeaInput
import cn.jkp.qingji.domain.search.SearchKind
import cn.jkp.qingji.ui.search.SearchScreen
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test

class IdeaSearchTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
    private val app = AppContainer(context, databaseFactory = { db })
    private val restore = StateRestorationTester(compose)

    @After fun close() = db.close()

    private fun seed(text: String, vararg tags: String) = runBlocking {
        app.ideas.save(null, IdeaInput(text, app.timeProvider.nowMillis(), emptySet(), tags.toList()))
    }

    private fun seedTitled(title: String, text: String, vararg tags: String) = runBlocking {
        app.ideas.save(null, IdeaInput(text, app.timeProvider.nowMillis(), emptySet(), tags.toList(), title))
    }

    private fun show(scale: Float = 1f) {
        restore.setContent {
            QingjiTheme(darkTheme = scale > 1f) {
                CompositionLocalProvider(
                    LocalAppContainer provides app,
                    LocalDensity provides Density(LocalDensity.current.density, scale),
                ) {
                    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                            SearchScreen(initialKind = SearchKind.IDEA, locked = true,
                                detailHost = { target, close -> RecordDetailHost(target, onClose = close, manual = true) })
                        }
                    }
                }
            }
        }
    }

    private fun waitText(text: String) {
        compose.waitUntil(8000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun idleRelatedTagDetailAndClear() {
        seed("在洱海旁住上一周", "旅行", "生活")
        seed("下次旅行去云南", "计划")
        seed("试试手冲咖啡")
        show()
        waitText("快捷查找")
        compose.onNodeWithText("在洱海旁住上一周").assertDoesNotExist()
        compose.onNodeWithText("多选").assertDoesNotExist()
        compose.onNodeWithTag("searchInput").performTextInput("旅行")
        waitText("找到 2 条想法")
        compose.onNodeWithText("多选").assertDoesNotExist()
        compose.onNodeWithText("在洱海旁住上一周")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnLongClick))
            .assertHeightIsEqualTo(96.dp)
        compose.onNode(hasText("旅行") and hasClickAction() and hasAnySibling(hasText("相关标签"))).performClick()
        waitText("找到 1 条想法")
        compose.onNodeWithText("在洱海旁住上一周").performClick()
        waitText("保存")
        closeSoftKeyboard()
        pressBack()
        waitText("找到 1 条想法")
        compose.onNodeWithTag("searchInput").assertIsNotFocused()
        compose.onNodeWithContentDescription("移除旅行").performClick()
        waitText("快捷查找")
        compose.onNodeWithText("无标签").performClick()
        waitText("试试手冲咖啡")
    }

    @Test fun tagDraftIntersectionTimeRestoreAndEmptyActions() {
        seed("出行清单", "旅行", "生活")
        seed("工作安排", "工作", "生活")
        show()
        waitText("快捷查找")
        compose.onNodeWithText("标签").performClick()
        compose.onNode(hasText("工作") and isToggleable()).performClick()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("快捷查找").assertExists()
        compose.onNodeWithText("全部标签").performClick()
        compose.onNodeWithContentDescription("搜索标签").performTextInput("旅")
        compose.onNode(hasText("旅行") and isToggleable()).performClick()
        compose.onNode(hasText("生活") and isToggleable()).performClick()
        compose.onNodeWithText("完成").performClick()
        waitText("找到 1 条想法")
        compose.onNodeWithText("时间").performClick()
        compose.onNodeWithText("今天").performClick()
        waitText("出行清单")
        restore.emulateSavedInstanceStateRestore()
        waitText("找到 1 条想法")
        compose.onNodeWithContentDescription("移除标签 · 2").assertExists()
        compose.onNodeWithContentDescription("移除今天").assertExists()
        compose.onNodeWithTag("searchInput").performTextInput("不存在的词")
        waitText("没有找到相关想法")
        compose.onNodeWithText("移除标签条件").performClick()
        waitText("移除时间条件")
        compose.onNodeWithText("移除时间条件").performClick()
        waitText("换个关键词试试")
        compose.onNodeWithContentDescription("清空关键词").performClick()
        waitText("快捷查找")
    }

    @Test fun largeTextKeepsLongFilterRemovable() {
        val longName = "散步时想到的产品设计灵感"
        seed("关于产品设计的想法和一些需要验证的细节", longName, "读书", "灵感", "生活")
        show(2f)
        waitText("快捷查找")
        closeSoftKeyboard()
        compose.onNodeWithText(longName).performClick()
        waitText("找到 1 条想法")
        compose.onNodeWithContentDescription("移除$longName").assertIsDisplayed()
            .assertTouchWidthIsEqualTo(48.dp)
        compose.onNodeWithText("时间").assertIsDisplayed()
        compose.onNodeWithText("重置").performClick()
        waitText("快捷查找")
    }

    @Test fun pagingAndRecreationKeepTheDeepResult() {
        repeat(42) { seed("分页第${it}条", "阅读") }
        show()
        waitText("快捷查找")
        closeSoftKeyboard()
        compose.onNodeWithText("阅读").performClick()
        waitText("找到 42 条想法")
        val list = compose.onNodeWithTag("ideaResults")
        list.performScrollToIndex(28)
        // 等待第二页加入列表后再验证深页恢复。
        list.performScrollToIndex(35)
        val first = compose.onAllNodesWithText("分页第", substring = true).fetchSemanticsNodes()
            .first { it.boundsInRoot.height > 0f }.config[androidx.compose.ui.semantics.SemanticsProperties.Text]
            .first { "分页第" in it.text }.text
        compose.onNodeWithText(first).performClick()
        waitText("保存")
        pressBack()
        waitText(first)
        restore.emulateSavedInstanceStateRestore()
        waitText(first)
        compose.onNodeWithText(first).assertIsDisplayed()
    }

    @Test fun systemBackReturnsToSameIdeaListPosition() {
        repeat(24) { seed("列表想法第${it}条") }
        compose.setContent {
            QingjiTheme { CompositionLocalProvider(LocalAppContainer provides app) { QingjiScreen() } }
        }
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithTag("mineOverview").performScrollToNode(hasText("想法"))
        compose.onNodeWithText("想法").performClick()
        waitText("列表想法第23条")
        compose.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("列表想法第23条"))).performScrollToIndex(14)
        val row = compose.onNodeWithText("列表想法第9条")
        val before = row.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        compose.onNodeWithContentDescription("搜索想法").performClick()
        waitText("快捷查找")
        closeSoftKeyboard()
        pressBack()
        org.junit.Assert.assertEquals(before, row.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top, 1f)
    }

    @Test fun titleKeywordShowsTitleAboveContentOnCompactCard() {
        seedTitled("年度书单", "整理今年读过的书", "阅读")
        seed("随手记一条书单想法")
        show()
        waitText("快捷查找")
        compose.onNodeWithTag("searchInput").performTextInput("书单")
        waitText("找到 2 条想法")
        compose.onNodeWithText("年度书单").assertExists()
        compose.onNodeWithText("整理今年读过的书").assertHeightIsEqualTo(96.dp)
        compose.onNodeWithText("随手记一条书单想法").assertExists()
        compose.onNodeWithTag("searchInput").performTextReplacement("年度")
        waitText("找到 1 条想法")
        compose.onNodeWithText("年度书单").assertExists()
        compose.onNodeWithText("整理今年读过的书").assertExists()
    }

    @Test fun noIdeasHasIndependentPrompt() {
        show()
        waitText("还没有记录想法")
        compose.onNodeWithText("多选").assertDoesNotExist()
        compose.onNodeWithTag("ideaResults").assertDoesNotExist()
    }
}
