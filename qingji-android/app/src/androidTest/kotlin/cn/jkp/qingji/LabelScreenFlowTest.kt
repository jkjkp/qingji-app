package cn.jkp.qingji

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.closeSoftKeyboard
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.idea.IdeaInput
import cn.jkp.qingji.data.idea.IdeaRepository
import cn.jkp.qingji.data.idea.addTagToIdeas
import cn.jkp.qingji.data.idea.observeTagUsage
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.ui.ideas.IdeaScreen
import cn.jkp.qingji.ui.labels.LabelScreen
import cn.jkp.qingji.ui.labels.LabelTab
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 标签管理页的新增流程：撞名合并、已删除区恢复、标签详情成员管理、想法列表批量加标签。 */
class LabelScreenFlowTest {
    @get:Rule val compose = createComposeRule()

    private fun withDb(block: (IdeaRepository) -> Unit) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        try {
            block(IdeaRepository(db))
        } finally {
            db.close()
        }
    }

    @Test fun renameConflictMergesAndDeletedTagCanBeRestored() = withDb { repo ->
        val source = runBlocking {
            val s = repo.addTag("读书")
            repo.addTag("笔记")
            val idea = repo.save(null, IdeaInput("正在读的书", 1_000L, emptySet(), emptyList()))
            repo.addTagToIdeas(s, listOf(idea))
            s
        }
        compose.setContent { QingjiTheme { LabelScreen(suppliedIdeaRepository = repo) } }
        compose.waitUntil(5000) { compose.onAllNodesWithText("读书").fetchSemanticsNodes().isNotEmpty() }

        compose.onNode(hasContentDescription("更多操作：读书")).performClick()
        compose.onNodeWithText("修改标签").performClick()
        compose.onNode(hasSetTextAction() and hasText("读书")).performTextReplacement("笔记")
        closeSoftKeyboard()
        compose.onNodeWithText("保存名称").performClick()
        compose.onNodeWithText("合并标签").assertExists()
        compose.onNodeWithText("合并").performClick()
        compose.waitUntil(5000) { runBlocking { repo.observeTags().first().any { it.name == "读书" && it.isDeleted } } }
        val target = runBlocking { repo.observeTags().first().first { it.name == "笔记" } }
        assertEquals(1, runBlocking { repo.tagUsage(target.id) })

        compose.onNodeWithText("已删除标签（1）").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("恢复").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("恢复").performClick()
        compose.waitUntil(5000) { runBlocking { !repo.observeTags().first().first { it.id == source }.isDeleted } }
    }

    @Test fun tagDetailAddsAndRemovesMembers() = withDb { repo ->
        runBlocking {
            repo.addTag("读书")
            repo.save(null, IdeaInput("第一条想法", 1_000L, emptySet(), emptyList()))
        }
        compose.setContent { QingjiTheme { LabelScreen(suppliedIdeaRepository = repo) } }
        compose.waitUntil(5000) { compose.onAllNodesWithText("读书").fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithText("读书").performClick()
        compose.onNodeWithText("标签详情").assertDoesNotExist()
        compose.onNode(hasContentDescription("更多操作：读书")).performClick()
        compose.onNodeWithText("查看想法（0 条）").performClick()
        compose.onNodeWithText("0 条想法").assertExists()
        compose.onNodeWithText("＋ 添加想法").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("第一条想法").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("第一条想法").performClick()
        compose.onNodeWithText("添加 1 条想法").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("1 条想法").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("移除").performClick()
        compose.waitUntil(5000) { runBlocking { repo.observeTagUsage().first().values.all { it == 0 } } }
        compose.onNodeWithText("0 条想法").assertExists()
    }

    @Test fun categoryCardsAreNotTappable() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        val repo = LedgerRepository(db)
        try {
            val id = runBlocking { repo.addCategory("餐饮") }
            compose.setContent { QingjiTheme { LabelScreen(initialTab = LabelTab.Category, suppliedLedgerRepository = repo) } }
            compose.waitUntil(5000) { compose.onAllNodesWithTag("categoryRow-$id", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodes(
                hasClickAction() and hasAnyAncestor(hasTestTag("categoryRow-$id")), useUnmergedTree = true,
            ).assertCountEquals(1)
            compose.onNodeWithText("餐饮").performClick()
            compose.onNodeWithContentDescription("新建类别").assertExists()
        } finally {
            db.close()
        }
    }

    @Test fun ideaListBatchAddsTag() = withDb { repo ->
        val tagId = runBlocking {
            val tag = repo.addTag("读书")
            repo.save(null, IdeaInput("第一条想法", 1_000L, emptySet(), emptyList()))
            tag
        }
        compose.setContent { QingjiTheme { IdeaScreen(suppliedRepository = repo) } }
        compose.waitUntil(5000) { compose.onAllNodesWithText("第一条想法").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("选择").performClick()
        compose.onNodeWithText("第一条想法").performClick()
        compose.onNodeWithText("加标签").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("添加 1 个标签").fetchSemanticsNodes().isNotEmpty() || compose.onAllNodesWithText("添加").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("读书").onLast().performClick()
        compose.onNodeWithText("添加 1 个标签").performClick()
        compose.waitUntil(5000) { runBlocking { repo.observeTagUsage().first()[tagId] == 1 } }
        assertTrue(runBlocking { repo.observeTagUsage().first()[tagId] == 1 })
        assertEquals(0, compose.onAllNodesWithTag("deleteSelection").fetchSemanticsNodes().size)
    }

    @Test fun addFabStaysReachableWithManyTags() = withDb { repo ->
        runBlocking { (1..20).forEach { repo.addTag("标签$it") } }
        compose.setContent { QingjiTheme { LabelScreen(suppliedIdeaRepository = repo) } }
        compose.waitUntil(5000) { compose.onAllNodesWithContentDescription("新建标签").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasScrollAction()).onFirst().performTouchInput { swipeUp() }
        compose.onNodeWithContentDescription("新建标签").assertExists().performClick()
        compose.onNodeWithText("标签名称").assertExists()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("多选").performClick()
        compose.onNodeWithContentDescription("新建标签").assertDoesNotExist()
    }
}
