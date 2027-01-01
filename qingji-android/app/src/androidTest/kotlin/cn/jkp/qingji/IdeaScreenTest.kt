package cn.jkp.qingji

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.closeSoftKeyboard
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.idea.IdeaInput
import cn.jkp.qingji.data.idea.IdeaRepository
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.ui.ideas.IdeaScreen
import cn.jkp.qingji.ui.labels.LabelScreen
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class IdeaScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun previewEllipsizesExplicitLineBreaks() {
        checkPreview("第一行\n第二行\n第三行\n点开后这里也要完整显示", shortTags = listOf("思想"))
    }

    @Test fun previewEllipsizesWrappedText() {
        checkPreview("在河边散步时记下今天的想法。".repeat(12))
    }

    private fun checkPreview(long: String, shortTags: List<String> = emptyList()) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        val repo = IdeaRepository(db)
        val short = "11111"
        val tags = List(5) { "这是一个很长的想法标签名称$it" }
        try {
            runBlocking {
                repo.save(null, IdeaInput(short, SystemTimeProvider.nowMillis(), emptySet(), shortTags))
                repo.save(null, IdeaInput(long, 200, emptySet(), tags))
            }
            compose.setContent { QingjiTheme { IdeaScreen(suppliedRepository = repo) } }
            compose.waitUntil(5000) { compose.onAllNodesWithText(short).fetchSemanticsNodes().isNotEmpty() }
            fun height(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().size.height
            fun layout(text: String): TextLayoutResult {
                val results = mutableListOf<TextLayoutResult>()
                compose.onNodeWithText(text, useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(results)) }
                return results.single()
            }

            assertEquals(height(short), height(long))
            if (compose.density.fontScale == 1f) {
                compose.onNodeWithText(short).assertHeightIsEqualTo(96.dp)
                shortTags.forEach { tag ->
                    val chip = compose.onNodeWithText(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                    val body = compose.onNodeWithText(short, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                    assertTrue(chip.bottom <= body.top && chip.left > body.right)
                }
            }
            assertFalse(layout(short).isLineEllipsized(0))
            val preview = layout(long)
            assertEquals(2, preview.lineCount)
            assertTrue(preview.isLineEllipsized(1))
            val visible = compose.onAllNodesWithText(
                "这是一个很长的想法标签名称", substring = true, useUnmergedTree = true,
            ).fetchSemanticsNodes()
            assertTrue(visible.size <= 3)
            if (compose.density.fontScale == 1f && context.resources.configuration.screenWidthDp >= 400) {
                assertEquals(3, visible.size)
            }
            if (visible.isNotEmpty()) assertTrue(layout(tags.first()).isLineEllipsized(0))
            val more = compose.onNodeWithText("+${tags.size - visible.size}", useUnmergedTree = true)
            more.assertIsDisplayed()
            assertTrue(more.fetchSemanticsNode().boundsInRoot.bottom <=
                compose.onNodeWithText(long, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top)
            compose.onNodeWithText(long).performClick()
            compose.onNode(hasSetTextAction() and hasText(long)).assertExists()
        } finally { db.close() }
    }

    @Test fun titledPreviewKeepsCompactHeightWithSingleLineTitleAndBody() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        val repo = IdeaRepository(db)
        val title = "年度阅读计划"
        val body = "第一行正文\n第二行正文\n第三行正文"
        try {
            runBlocking { repo.save(null, IdeaInput(body, SystemTimeProvider.nowMillis(), emptySet(), emptyList(), title)) }
            compose.setContent { QingjiTheme { IdeaScreen(suppliedRepository = repo) } }
            compose.waitUntil(5000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
            if (compose.density.fontScale == 1f) compose.onNodeWithText(title).assertHeightIsEqualTo(96.dp)
            val titleBounds = compose.onNodeWithText(title, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val bodyBounds = compose.onNodeWithText(body, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue(titleBounds.bottom <= bodyBounds.top)
            val layout = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(body, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layout)) }
            assertEquals(1, layout.single().lineCount)
            assertTrue(layout.single().isLineEllipsized(0))
        } finally { db.close() }
    }

    private fun saveAndReturn() {
        compose.onNodeWithText("保存").assertIsEnabled().performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("已保存").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("已保存").assertIsNotEnabled()
        compose.onNodeWithContentDescription("想法内容").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
    }

    @Test fun titleCanBeEnteredEditedAndCleared() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        val repo = IdeaRepository(db)
        val restore = StateRestorationTester(compose)
        try {
            restore.setContent { QingjiTheme { IdeaScreen(suppliedRepository = repo) } }
            compose.onNodeWithContentDescription("新增想法").performClick()
            compose.onNodeWithContentDescription("想法标题").performTextInput("夏天的计划")
            compose.onNodeWithContentDescription("想法内容").performTextInput("去海边看日落")
            closeSoftKeyboard()
            restore.emulateSavedInstanceStateRestore()
            compose.onNodeWithContentDescription("想法标题").assertTextEquals("夏天的计划")
            compose.onNodeWithContentDescription("想法内容").assertTextEquals("去海边看日落")
            saveAndReturn()
            compose.waitUntil(5000) {
                compose.onAllNodesWithContentDescription("新增想法").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("夏天的计划").fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals("夏天的计划", runBlocking { repo.observeIdeas().first().single().idea.title })
            compose.onNodeWithText("夏天的计划").performClick()
            compose.onNodeWithContentDescription("想法标题").performTextReplacement("")
            closeSoftKeyboard()
            saveAndReturn()
            compose.waitUntil(5000) {
                compose.onAllNodesWithContentDescription("新增想法").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("夏天的计划").fetchSemanticsNodes().isEmpty()
            }
            assertEquals(null, runBlocking { repo.observeIdeas().first().single().idea.title })
            assertEquals("去海边看日落", runBlocking { repo.observeIdeas().first().single().idea.content })
        } finally { db.close() }
    }

    @Test fun editorTitleIsLargerAndSeparatedFromBodyByDivider() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        val repo = IdeaRepository(db)
        try {
            compose.setContent { QingjiTheme { IdeaScreen(suppliedRepository = repo) } }
            compose.onNodeWithContentDescription("新增想法").performClick()
            compose.onNodeWithContentDescription("想法标题").performTextInput("租房合同")
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithContentDescription("想法标题")
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
            assertEquals(20.sp, layouts.single().layoutInput.style.fontSize)
            val title = compose.onNodeWithContentDescription("想法标题").fetchSemanticsNode().boundsInRoot
            val divider = compose.onNodeWithTag("ideaTitleDivider", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val body = compose.onNodeWithContentDescription("想法内容").fetchSemanticsNode().boundsInRoot
            assertTrue(title.bottom <= divider.top)
            assertTrue(body.top - divider.bottom >= with(compose.density) { 12.dp.toPx() } - 1f)
        } finally { db.close() }
    }

    @Test fun createEditSearchRestoreAndUndo() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        val repo = IdeaRepository(db)
        val restore = StateRestorationTester(compose)
        try {
            runBlocking { repo.save(null, IdeaInput("午饭不错", 100, emptySet(), emptyList())) }
            restore.setContent { QingjiTheme { IdeaScreen(suppliedRepository = repo) } }
            compose.onNodeWithContentDescription("新增想法").performClick()
            compose.onNodeWithContentDescription("想法内容").performTextInput("今天很累但完成了方案")
            closeSoftKeyboard()
            restore.emulateSavedInstanceStateRestore()
            compose.onNodeWithText("今天很累但完成了方案").assertExists()
            compose.onNodeWithContentDescription("编辑标签").performClick()
            compose.onNodeWithContentDescription("搜索或新建标签").performTextInput("生活")
            closeSoftKeyboard()
            compose.onNodeWithText("新建并选用「生活」").performClick()
            compose.onNodeWithText("完成").performClick()
            restore.emulateSavedInstanceStateRestore()
            compose.onNodeWithText("生活").assertExists()
            saveAndReturn()
            compose.waitUntil(5000) {
                compose.onAllNodesWithContentDescription("新增想法").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("今天很累但完成了方案").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("生活").assertExists()

            // 页内搜索框已移除，搜索走全局搜索页（入口见底部导航测试）。
            compose.onAllNodesWithText("搜索想法内容").assertCountEquals(0)
            compose.onAllNodesWithText("今天很累但完成了方案").filterToOne(hasClickAction()).performClick()
            compose.onNodeWithContentDescription("想法内容").performTextReplacement("今天还行")
            closeSoftKeyboard()
            saveAndReturn()
            compose.waitUntil(5000) {
                compose.onAllNodesWithContentDescription("新增想法").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("今天还行").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onAllNodesWithText("今天还行").filterToOne(hasClickAction()).performClick()
            compose.onNodeWithText("删除想法").assertDoesNotExist()
            compose.onNodeWithContentDescription("删除想法").performClick()
            compose.confirmDeletion()
            compose.awaitUndo()
            compose.onNodeWithText("撤销").assertExists()
            restore.emulateSavedInstanceStateRestore()
            compose.onNodeWithText("撤销").performClick()
            compose.waitUntil(5000) {
                compose.onAllNodesWithContentDescription("新增想法").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("今天还行").fetchSemanticsNodes().isNotEmpty()
            }
        } finally { db.close() }
    }

    @Test fun tagsCanBeAddedDeletedAndReactivated() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        val repo = IdeaRepository(db)
        try {
            compose.setContent { QingjiTheme { LabelScreen(suppliedIdeaRepository = repo) } }
            compose.onNodeWithContentDescription("新建标签").performClick()
            compose.onNodeWithTag("labelNameInput").performTextInput("生活")
            closeSoftKeyboard()
            compose.onNodeWithTag("labelNameConfirm").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("生活").fetchSemanticsNodes().isNotEmpty() }
            val id = runBlocking { repo.observeTags().first().single().id }
            compose.waitUntil(5000) { compose.onAllNodesWithTag("tagRow-$id", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            // 标签胶囊（查看想法）与「⋯」两个可点节点。
            compose.onAllNodes(
                hasClickAction() and hasAnyAncestor(hasTestTag("tagRow-$id")), useUnmergedTree = true,
            ).assertCountEquals(2)
            val rowMenu = hasContentDescription("更多操作：生活") and hasAnyAncestor(hasTestTag("tagRow-$id"))
            compose.onNode(rowMenu).performClick()
            compose.onNodeWithText("删除标签").performClick()
            compose.confirmDeletion()
            compose.waitUntil(5000) { runBlocking { repo.observeTags().first().single().isDeleted } }
            compose.onNodeWithContentDescription("新建标签").performClick()
            compose.onNodeWithTag("labelNameInput").performTextInput("生活")
            closeSoftKeyboard()
            compose.onNodeWithTag("labelNameConfirm").performClick()
            compose.waitUntil(5000) { runBlocking { !repo.observeTags().first().single { it.id == id }.isDeleted } }
            assertTrue(runBlocking { repo.observeTags().first().single { it.id == id }.name == "生活" })
        } finally { db.close() }
    }

    @Test fun tagCanBeRenamedFromManagement() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        val repo = IdeaRepository(db)
        try {
            val id = runBlocking { repo.addTag("生活") }
            compose.setContent { QingjiTheme { LabelScreen(suppliedIdeaRepository = repo) } }
            val rowMenu = hasContentDescription("更多操作：生活") and hasAnyAncestor(hasTestTag("tagRow-$id"))
            compose.waitUntil(5000) { compose.onAllNodes(rowMenu).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(rowMenu).performScrollTo().performClick()
            compose.onNodeWithText("修改标签").performClick()
            compose.onNode(hasSetTextAction() and hasText("生活")).performTextReplacement("日常")
            closeSoftKeyboard()
            compose.onNodeWithText("保存名称").performClick()
            compose.waitUntil(5000) { runBlocking { repo.observeTags().first().first { it.id == id }.name == "日常" } }
        } finally { db.close() }
    }
}
