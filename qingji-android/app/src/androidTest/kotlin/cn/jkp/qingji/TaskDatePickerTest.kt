package cn.jkp.qingji

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.jkp.qingji.data.task.TaskDetailsInput
import cn.jkp.qingji.data.task.TaskEntity
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.ui.tasks.TaskEditor
import cn.jkp.qingji.ui.theme.QingjiTheme
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TaskDatePickerTest {
    @get:Rule val compose = createComposeRule()
    private fun today() = Instant.ofEpochMilli(SystemTimeProvider.nowMillis()).atZone(ZoneId.systemDefault()).toLocalDate()

    @Test fun fullPageUsesTheSameEditableTaskFields() {
        var saved: TaskDetailsInput? = null
        var returned = false
        val date = today().toString()
        val task = TaskEntity(id = 1, title = "原事项", note = "备注", dueDate = date, dueTime = "18:00", createTime = 1, updateTime = 1)
        compose.setContent { QingjiTheme {
            TaskEditor(task = task, saving = false, onDismiss = { returned = true }, onSave = { input, _ -> saved = input }, onDelete = null, fullPage = true)
        } }
        compose.onNodeWithText("标题").performTextReplacement("更新事项")
        compose.onNodeWithText("保存").performClick()
        compose.runOnIdle { assertEquals("更新事项", saved?.title); assertEquals(date, saved?.dueDate); assertEquals("18:00", saved?.dueTime) }
        compose.onNodeWithContentDescription("返回").performClick()
        compose.runOnIdle { check(returned) }
    }

    @Test fun fullPagePinsSaveBelowScrollingForm() {
        var saved: TaskDetailsInput? = null
        val task = TaskEntity(id = 1, title = "原事项", note = "备注", dueDate = today().toString(), dueTime = "18:00", createTime = 1, updateTime = 1)
        compose.setContent { QingjiTheme {
            Box(Modifier.testTag("editorBox").size(320.dp, 420.dp)) {
                TaskEditor(task, false, {}, { input, _ -> saved = input }, {}, fullPage = true)
            }
        } }
        val box = compose.onNodeWithTag("editorBox").getUnclippedBoundsInRoot()
        val save = compose.onNodeWithText("保存").assertIsDisplayed().assertIsNotEnabled()
        val before = save.getUnclippedBoundsInRoot()
        assertTrue(compose.onNode(hasScrollAction()).getUnclippedBoundsInRoot().bottom <= before.top + 0.5.dp)
        // 保存按钮紧贴页面底部，与页面底边保持 16dp 留白（文本下沿略高于按钮下沿）。
        assertTrue((box.bottom - before.bottom).value in 16f..24f)
        compose.onNodeWithText("重复").performScrollTo().assertIsDisplayed()
        assertEquals(before, save.assertIsDisplayed().assertIsNotEnabled().getUnclippedBoundsInRoot())
        compose.onNodeWithText("标题").performScrollTo().performTextReplacement("更新事项")
        compose.waitUntil(5000) {
            compose.onAllNodes(hasText("保存") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        save.performClick()
        compose.runOnIdle { assertEquals("更新事项", saved?.title) }
    }

    @Test fun savingDisablesDeleteIcon() {
        val task = TaskEntity(id = 1, title = "原事项", createTime = 1, updateTime = 1)
        compose.setContent { QingjiTheme {
            TaskEditor(task, saving = true, onDismiss = {}, onSave = { _, _ -> }, onDelete = {}, fullPage = true)
        } }
        compose.onNodeWithText("删除").assertDoesNotExist()
        compose.onNodeWithContentDescription("删除待办").assertIsDisplayed().assertIsNotEnabled()
    }

    @Test fun quickSinglePointDateRequiresConfirmationAndEnablesReminder() {
        var saved: TaskDetailsInput? = null
        compose.setContent { QingjiTheme {
            TaskEditor(task = null, saving = false, onDismiss = {}, onSave = { input, _ -> saved = input }, onDelete = null)
        } }
        compose.onNodeWithContentDescription("删除待办").assertDoesNotExist()
        compose.onNodeWithText("标题").performTextInput("整理计划")
        compose.onNodeWithContentDescription("时间，添加时间").performClick()
        compose.onNodeWithText("明天").performClick()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithContentDescription("时间，添加时间").assertExists().performClick()
        compose.onNodeWithText("明天").performClick()
        compose.onNodeWithText("确定").performClick()
        compose.onNodeWithText("提醒").assertExists()
        compose.onNodeWithText("保存").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals("", saved?.startDate)
            assertEquals(today().plusDays(1).toString(), saved?.dueDate)
            assertEquals("", saved?.dueTime)
            assertTrue(saved?.dueReminder == true)
        }
    }

    @Test fun clearingOneBoundaryCollapsesToSinglePointPreservingTheOther() {
        var saved: TaskDetailsInput? = null
        val date = today().toString()
        val task = TaskEntity(id = 1, title = "事项", startDate = date, startTime = "09:30", dueDate = date, dueTime = "18:00", startReminder = true, dueReminder = true, createTime = 1, updateTime = 1)
        compose.setContent { QingjiTheme {
            TaskEditor(task = task, saving = false, onDismiss = {}, onSave = { input, _ -> saved = input }, onDelete = null)
        } }
        compose.onNodeWithContentDescription("截止，${today().monthValue}月${today().dayOfMonth}日 · 18:00").performClick()
        compose.onNodeWithText("清除截止时间").performClick()
        compose.onNodeWithText("确定").performClick()
        compose.onNodeWithText("+ 设为时间段（起止）").assertExists()
        compose.onNodeWithText("保存").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals("", saved?.startDate)
            assertEquals("", saved?.startTime)
            assertEquals(date, saved?.dueDate)
            assertEquals("09:30", saved?.dueTime)
            assertTrue(saved?.dueReminder == true)
        }
    }
}
