package cn.jkp.qingji

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.idea.IdeaInput
import cn.jkp.qingji.data.idea.IdeaRepository
import cn.jkp.qingji.ui.ideas.IdeaScreen
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class IdeaTagSheetTest {
    @get:Rule val compose = createComposeRule()
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(), QingjiDatabase::class.java,
    ).build()
    private val repo = IdeaRepository(db)
    private val restore = StateRestorationTester(compose)
    private val at = 1_800_000_023_456L
    private fun text(s: String) = compose.onNodeWithText(s)
    private fun action(s: String) = compose.onNodeWithContentDescription(s)
    private fun search(s: String) = action("搜索或新建标签").performTextReplacement(s)

    @After fun close() = db.close()

    private fun open(): Long {
        val id = runBlocking {
            repo.addTag("旅行")
            repo.save(null, IdeaInput("看日落", at, emptySet(), listOf("海边")))
        }
        restore.setContent { QingjiTheme { IdeaScreen(suppliedRepository = repo) } }
        compose.waitUntil(5000) { compose.onAllNodesWithText("看日落").fetchSemanticsNodes().isNotEmpty() }
        text("看日落").performClick()
        text("保存").assertIsNotEnabled()
        return id
    }

    @Test fun selectionAndCreationAreDraftsUntilSave() {
        val id = open()
        action("编辑标签").performClick()
        action("从这条想法移除海边").performClick()
        text("取消").performClick()
        text("海边").assertExists()
        text("保存").assertIsNotEnabled()
        action("编辑标签").performClick()
        action("从这条想法移除海边").performClick()
        search(" 旅行 ")
        text("新建并选用「旅行」").assertDoesNotExist()
        text("旅行").performClick()
        search("  摄影  ")
        text("新建并选用「摄影」").performClick()
        restore.emulateSavedInstanceStateRestore()
        action("从这条想法移除摄影").assertExists()
        text("完成").performClick()
        assertEquals(2, runBlocking { repo.observeTags().first().size })
        action("返回").performClick()
        text("继续编辑").performClick()
        saveAndStay()
        action("返回").performClick()
        awaitList()
        val row = runBlocking { repo.findWithTags(id)!! }
        assertEquals(at, row.idea.occurredTime)
        assertEquals(setOf("摄影", "旅行"), row.tags.map { it.name }.toSet())
        assertEquals(3, runBlocking { repo.observeTags().first().size })
    }

    @Test fun discardDoesNotRestoreTagsOrChangeBody() {
        val hidden = runBlocking { repo.addTag("胶片").also { repo.deleteTag(it) } }
        val id = open()
        action("想法内容").performTextReplacement("新的正文")
        action("编辑标签").performClick()
        search("胶片")
        text("恢复并选用「胶片」").performClick()
        text("完成").performClick()
        action("返回").performClick()
        text("放弃修改").performClick()
        awaitList()
        assertEquals("看日落", runBlocking { repo.findWithTags(id)!!.idea.content })
        assertTrue(runBlocking { repo.observeTags().first().single { it.id == hidden }.isDeleted })
        text("看日落").performClick()
        action("编辑标签").performClick()
        search("胶片")
        text("恢复并选用「胶片」").performClick()
        text("完成").performClick()
        saveAndStay()
        action("返回").performClick()
        awaitList()
        assertTrue(runBlocking { repo.findWithTags(id)!!.tags.any { it.tagId == hidden && !it.tagDeleted } })
    }

    @Test fun canChangeDateWithoutClearingRequiredTime() {
        val id = open()
        compose.onNode(hasContentDescription("发生时间", substring = true)).performClick()
        text("清除时刻").assertDoesNotExist()
        text("明天").performClick()
        text("确定").performClick()
        saveAndStay()
        action("返回").performClick()
        awaitList()
        assertNotEquals(at, runBlocking { repo.findWithTags(id)!!.idea.occurredTime })
    }

    private fun saveAndStay() {
        text("保存").assertIsEnabled().performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("已保存").fetchSemanticsNodes().isNotEmpty() }
        text("已保存").assertIsNotEnabled()
        action("删除想法").assertIsDisplayed()
        action("想法内容").assertIsDisplayed().assertIsNotFocused()
    }

    @Test fun consecutiveSavesReuseNewIdeaAndDiscardOnlyLatestDraft() {
        restore.setContent { QingjiTheme { IdeaScreen(suppliedRepository = repo) } }
        action("新增想法").performClick()
        action("想法内容").performTextInput("初稿")
        action("编辑标签").performClick()
        search("生活")
        text("新建并选用「生活」").performClick()
        text("完成").performClick()
        saveAndStay()
        val first = runBlocking { repo.observeIdeas().first().single() }
        restore.emulateSavedInstanceStateRestore()
        text("已保存").assertIsNotEnabled()
        action("想法内容").performTextReplacement("第二稿")
        saveAndStay()
        val second = runBlocking { repo.observeIdeas().first().single() }
        assertEquals(first.idea.id, second.idea.id)
        assertEquals("第二稿", second.idea.content)
        assertEquals(first.tags.single().tagId, second.tags.single().tagId)
        action("编辑标签").performClick()
        action("从这条想法移除生活").performClick()
        text("完成").performClick()
        action("返回").performClick()
        text("继续编辑").performClick()
        text("保存").assertIsEnabled()
        action("返回").performClick()
        text("放弃修改").performClick()
        awaitList()
        assertEquals(second, runBlocking { repo.findWithTags(first.idea.id) })
    }

    @Test fun failedSaveKeepsDraftForRetry() {
        val id = open()
        action("想法内容").performTextReplacement("保留这次修改")
        val deleted = runBlocking { repo.delete(id) }
        text("保存").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("想法已删除").fetchSemanticsNodes().isNotEmpty() }
        action("想法内容").assertTextEquals("保留这次修改")
        text("已保存").assertDoesNotExist()
        runBlocking { repo.restore(deleted) }
        saveAndStay()
        text("想法已删除").assertDoesNotExist()
        assertEquals("保留这次修改", runBlocking { repo.findWithTags(id)!!.idea.content })
    }

    private fun awaitList() = compose.waitUntil(5000) {
        compose.onAllNodesWithContentDescription("新增想法").fetchSemanticsNodes().isNotEmpty()
    }
}
