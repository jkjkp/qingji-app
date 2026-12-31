package cn.jkp.qingji

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.closeSoftKeyboard
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.ui.labels.LabelScreen
import cn.jkp.qingji.ui.labels.LabelTab
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** 类别详情：点类别卡片进详情、查看该类别账目、顶部改名与撞名合并退回列表。 */
class CategoryDetailFlowTest {
    @get:Rule val compose = createComposeRule()

    private fun withLedger(block: (LedgerRepository) -> Unit) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        try {
            block(LedgerRepository(db))
        } finally {
            db.close()
        }
    }

    @Test fun categoryDetailListsItsEntries() = withLedger { repo ->
        runBlocking {
            val food = repo.addCategory("餐饮")
            val travel = repo.addCategory("交通")
            repo.save(null, LedgerInput("expense", false, "32.5", food, "午饭", 1_000L))
            repo.save(null, LedgerInput("expense", false, "12", travel, "地铁", 2_000L))
        }
        compose.setContent { QingjiTheme { LabelScreen(initialTab = LabelTab.Category, suppliedLedgerRepository = repo) } }
        compose.waitUntil(5000) { compose.onAllNodesWithText("餐饮").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("餐饮").performClick()
        compose.onNodeWithText("类别详情").assertExists()
        compose.onNodeWithText("1 笔账目").assertExists()
        compose.onNodeWithText("午饭").assertExists()
        compose.onNodeWithText("地铁").assertDoesNotExist()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("当前类别").assertExists()
    }

    @Test fun categoryCanBeRenamedFromDetailChip() = withLedger { repo ->
        val id = runBlocking { repo.addCategory("餐饮") }
        compose.setContent { QingjiTheme { LabelScreen(initialTab = LabelTab.Category, suppliedLedgerRepository = repo) } }
        compose.waitUntil(5000) { compose.onAllNodesWithText("餐饮").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("餐饮").performClick()
        compose.onNodeWithText("类别详情").assertExists()
        compose.onNodeWithTag("categoryDetailEdit").performClick()
        compose.onNodeWithText("修改类别名称").assertExists()
        compose.onNode(hasSetTextAction() and hasText("餐饮")).performTextReplacement("饮食")
        closeSoftKeyboard()
        compose.onNodeWithText("保存名称").performClick()
        compose.waitUntil(5000) { runBlocking { repo.observeCategories().first().first { it.id == id }.name == "饮食" } }
        compose.onNodeWithText("类别详情").assertExists()
        compose.onNodeWithText("饮食").assertExists()
        compose.onNodeWithText("餐饮").assertDoesNotExist()
    }

    @Test fun detailCategoryRenameConflictMergesAndReturnsToList() = withLedger { repo ->
        val source = runBlocking {
            val s = repo.addCategory("餐饮")
            repo.addCategory("饮食")
            repo.save(null, LedgerInput("expense", false, "32.5", s, "午饭", 1_000L))
            s
        }
        compose.setContent { QingjiTheme { LabelScreen(initialTab = LabelTab.Category, suppliedLedgerRepository = repo) } }
        compose.waitUntil(5000) { compose.onAllNodesWithText("餐饮").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("餐饮").performClick()
        compose.onNodeWithText("类别详情").assertExists()
        compose.onNodeWithTag("categoryDetailEdit").performClick()
        compose.onNode(hasSetTextAction() and hasText("餐饮")).performTextReplacement("饮食")
        closeSoftKeyboard()
        compose.onNodeWithText("保存名称").performClick()
        compose.onNodeWithText("合并类别").assertExists()
        compose.onNodeWithText("合并").performClick()
        compose.waitUntil(5000) { runBlocking { repo.observeCategories().first().first { it.id == source }.isDeleted } }
        compose.waitUntil(5000) { compose.onAllNodesWithText("类别详情").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("当前类别").assertExists()
        val target = runBlocking { repo.observeCategories().first().first { it.name == "饮食" } }
        assertEquals(1, runBlocking { repo.categoryUsage(target.id) })
    }
}
