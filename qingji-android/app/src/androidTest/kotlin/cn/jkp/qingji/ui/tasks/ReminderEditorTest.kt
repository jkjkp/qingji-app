package cn.jkp.qingji.ui.tasks

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.datastore.preferences.core.edit
import cn.jkp.qingji.domain.task.TaskSchedule
import cn.jkp.qingji.reminder.alertStore
import cn.jkp.qingji.reminder.defaultTime
import org.junit.Assume.assumeTrue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.test.core.app.ApplicationProvider
import cn.jkp.qingji.data.settings.reminderDefaults
import cn.jkp.qingji.data.settings.setReminderDefaults
import cn.jkp.qingji.domain.task.CalendarDraft
import cn.jkp.qingji.ui.settings.DefaultTimeSetting
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.jkp.qingji.data.task.TaskDetailsInput
import cn.jkp.qingji.data.task.TaskEntity
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.ReminderSpec
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.ui.components.ReminderPlanSheet
import cn.jkp.qingji.ui.theme.QingjiTheme
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReminderEditorTest {
    @get:Rule val compose = createComposeRule()
    private val tomorrow get() = Instant.ofEpochMilli(SystemTimeProvider.nowMillis()).atZone(ZoneId.systemDefault())
        .toLocalDate().plusDays(1)
    private var saved: ReminderPlan? = null

    private fun tap(text: String) {
        compose.onNodeWithText(text).performScrollTo().performClick()
    }

    private fun confirm(): ReminderPlan {
        compose.onNodeWithTag("confirmReminderPlan").performClick()
        return compose.runOnIdle { requireNotNull(saved) }
    }

    @Test fun presetsRelativeStrengthAndPersistenceCanBeCombined() {
        compose.setContent { QingjiTheme {
            ReminderPlanSheet(ReminderPlan(), start = true, due = true, title = "项目会议", onDismiss = {}) { saved = it }
        } }
        compose.onNodeWithText("推荐").assertExists()
        tap("开始前 15 分钟")
        tap("普通")
        compose.onNodeWithText("重要 · 优先通知").performClick()
        tap("截止时")
        tap("自定义提前或延后")
        compose.onNodeWithText("延后").performClick()
        compose.onNodeWithTag("时长").performTextReplacement("45")
        compose.onNodeWithText("确定").performClick()
        compose.onNodeWithContentDescription("持续提醒开关").performScrollTo().performClick()
        compose.onNodeWithTag("间隔（分钟）").performTextReplacement("20")
        compose.onNodeWithTag("最多再提醒次数").performTextReplacement("31")
        compose.onNodeWithText("确定").assertIsNotEnabled()
        compose.onNodeWithTag("最多再提醒次数").performTextReplacement("2")
        compose.onNodeWithText("确定").performClick()
        assertEquals(ReminderPlan(listOf(
            ReminderSpec("start", -15, strength = "important"),
            ReminderSpec("due"),
            ReminderSpec("start", 45),
        ), intervalMinutes = 20, maxRepeats = 2), confirm())
    }

    @Test fun independentFixedTimeCanBeAddedWithoutAnEndpoint() {
        compose.setContent { QingjiTheme {
            ReminderPlanSheet(ReminderPlan(), start = false, due = false, onDismiss = {}) { saved = it }
        } }
        compose.onNodeWithText("自定义提前或延后").assertDoesNotExist()
        tap("指定日期和时间")
        compose.onNodeWithText("明天").performClick()
        compose.onNodeWithText("确定").assertIsNotEnabled()
        tap("添加")
        compose.onNode(hasText("确定") and isEnabled()).performClick()
        compose.onNodeWithText("确定").performClick()
        val item = confirm().items.single()
        assertEquals("fixed", item.anchor)
        assertEquals(tomorrow.toString(), item.at.substringBefore('T'))
    }

    @Test fun fixedTimeSupportsEditingAndRemovingIndividualRules() {
        val initial = ReminderPlan(listOf(ReminderSpec("fixed", at = "${tomorrow}T18:00", strength = "strong"), ReminderSpec("due")))
        compose.setContent { QingjiTheme {
            ReminderPlanSheet(initial, start = false, due = true, repeating = true, onDismiss = {}) { saved = it }
        } }
        tap("$tomorrow 18:00")
        compose.onNodeWithText("后天").performClick()
        compose.onNodeWithText("确定").performClick()
        compose.onNodeWithContentDescription("移除提醒 截止时").performScrollTo().performClick()
        assertEquals(ReminderSpec("fixed", at = "${tomorrow.plusDays(1)}T18:00", strength = "strong"), confirm().items.single())
    }

    @Test fun defaultCombinationDoesNotOfferAbsoluteTimesAndSupportsReset() {
        compose.setContent { QingjiTheme {
            ReminderPlanSheet(ReminderPlan(), start = true, due = true, defaults = true, onDismiss = {}) { saved = it }
        } }
        compose.onNodeWithText("指定日期和时间").assertDoesNotExist()
        tap("截止前 30 分钟")
        tap("恢复默认组合")
        assertEquals(ReminderPlan.legacy(true, true), confirm())
    }

    @Test fun startOnlyTaskKeepsTheStartAndIndependentReminderWhenDismissingEdits() {
        val plan = ReminderPlan(listOf(ReminderSpec("fixed", at = "${tomorrow}T18:00")))
        val task = TaskEntity(id = 1, title = "取拍子", startDate = tomorrow.toString(), startTime = "15:00",
            reminderPlan = plan.encode(), createTime = 1, updateTime = 1)
        var output: TaskDetailsInput? = null
        compose.setContent { QingjiTheme {
            TaskEditor(task, false, {}, { input, _ -> output = input }, null, fullPage = true)
        } }
        tap("提醒")
        tap("开始时")
        compose.onNodeWithContentDescription("取消提醒设置").performClick()
        compose.onNodeWithText("保存").assertIsNotEnabled()
        compose.onNodeWithText("取拍子").performTextReplacement("取拍子2")
        compose.waitUntil(5000) { compose.onAllNodes(hasText("保存") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("保存").performClick()
        val result = compose.runOnIdle { requireNotNull(output).validated() }
        assertEquals("15:00", result.startTime)
        assertEquals("", result.dueDate)
        assertEquals(plan, ReminderPlan.decode(requireNotNull(result.reminderPlan)))
    }

    @Test fun collapsingThenReopeningARangeRestoresEachAnchor() {
        val first = ReminderSpec("start", -10)
        val last = ReminderSpec("due", -10, strength = "important")
        val fixed = ReminderSpec("fixed", at = "${tomorrow}T18:00")
        val plan = ReminderPlan(listOf(first, last, fixed))
        val task = TaskEntity(id = 1, title = "取拍子", startDate = tomorrow.toString(), startTime = "15:00",
            dueDate = tomorrow.toString(), dueTime = "16:00", reminderPlan = plan.encode(), createTime = 1, updateTime = 1)
        var result: TaskDetailsInput? = null
        compose.setContent { QingjiTheme {
            TaskEditor(task, false, {}, { input, _ -> result = input }, null, fullPage = true)
        } }
        tap("改为单点时间")
        compose.onNodeWithText("提前 10 分钟、$tomorrow 18:00").assertExists()
        tap("+ 设为时间段（起止）")
        compose.onNodeWithText("保存").assertIsNotEnabled()
        compose.onNodeWithText("取拍子").performTextReplacement("取拍子2")
        compose.waitUntil(5000) { compose.onAllNodes(hasText("保存") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("保存").performClick()
        assertEquals(plan, compose.runOnIdle { ReminderPlan.decode(requireNotNull(result?.reminderPlan)) })
    }

    @Test fun settingsCombinationIsUsedForNewSinglePoint() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assumeTrue(context.packageName == "cn.jkp.qingji.flexremindqa")
        val original = runBlocking { context.reminderDefaults.first() }
        val editor = mutableStateOf(false)
        val draft = CalendarDraft(null, tomorrow.atTime(17, 0))
        var result: TaskDetailsInput? = null
        try {
            runBlocking { context.setReminderDefaults(null) }
            compose.setContent { QingjiTheme {
                if (editor.value) TaskEditor(null, false, {}, { input, _ -> result = input }, null,
                    fullPage = true, draft = draft)
                else Column { DefaultTimeSetting {} }
            } }
            fun awaitText(text: String) = compose.waitUntil(5_000) {
                compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
            }
            awaitText("开始时、截止时")
            compose.onNodeWithText("默认提醒组合").performClick()
            tap("不提醒")
            tap("截止前 30 分钟")
            compose.onNodeWithTag("confirmReminderPlan").performClick()
            awaitText("截止前 30 分钟")
            val expected = ReminderPlan(listOf(ReminderSpec("due", -30)))
            assertEquals(expected, runBlocking { context.reminderDefaults.first() })
            compose.runOnIdle { editor.value = true }
            awaitText("提前 30 分钟")
            compose.onNodeWithText("标题").performTextInput("开会")
            compose.onNodeWithText("保存").performClick()
            assertEquals(expected, compose.runOnIdle { ReminderPlan.decode(requireNotNull(result?.reminderPlan)) })
        } finally {
            runBlocking { context.setReminderDefaults(original) }
        }
    }

    @Test fun previewShowsEveryRuleRatherThanJustBoundarySwitches() {
        val plan = ReminderPlan(listOf(ReminderSpec("fixed", at = "${tomorrow}T18:00"), ReminderSpec("start", -30)), 10, 3)
        compose.setContent { QingjiTheme {
            TaskTitlePreview(TaskSample(1, "取拍子", "明天", "15:00", reminderPlan = plan.encode(),
                schedule = TaskSchedule.parse(tomorrow.toString(), "15:00", null, null)), {}, {})
        } }
        compose.onNodeWithText("$tomorrow 18:00").assertExists()
        compose.onNodeWithText("开始前 30 分钟").assertExists()
        compose.onNodeWithText("$tomorrow 14:30").assertExists()
        compose.onNodeWithText("每 10 分钟，最多再提醒 3 次").assertExists()
    }

    @Test fun editorSheetPreviewsActualTimeAndFlagsPastAndMergedReminders() {
        val yesterday = tomorrow.minusDays(2)
        val plan = ReminderPlan(listOf(ReminderSpec("start", -30), ReminderSpec("due", -60),
            ReminderSpec("fixed", at = "${tomorrow}T18:00")))
        val task = TaskEntity(id = 1, title = "取拍子", startDate = yesterday.toString(), startTime = "15:00",
            dueDate = tomorrow.toString(), dueTime = "19:00", reminderPlan = plan.encode(), createTime = 1, updateTime = 1)
        compose.setContent { QingjiTheme { TaskEditor(task, false, {}, { _, _ -> }, null, fullPage = true) } }
        tap("提醒")
        compose.onNodeWithText("$yesterday 14:30 · 已过").assertExists()
        compose.onNodeWithText("$tomorrow 18:00 · 同刻合并").assertExists()
        compose.onAllNodesWithText("$tomorrow 18:00").assertCountEquals(1)
        compose.onNodeWithContentDescription("移除提醒 $tomorrow 18:00").performScrollTo().performClick()
        compose.onNodeWithText("$tomorrow 18:00").assertExists()
        compose.onNodeWithText("同刻合并", substring = true).assertDoesNotExist()
    }

    @Test fun allDayPreviewSubtractsFromConfiguredTimeAcrossMidnight() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assumeTrue(context.packageName == "cn.jkp.qingji.flexremindqa")
        val previous = runBlocking { context.alertStore.data.first()[defaultTime] }
        try {
            runBlocking { context.alertStore.edit { it[defaultTime] = "00:10" } }
            val schedule = TaskSchedule.parse(null, null, tomorrow.plusDays(1).toString(), null)
            val plan = ReminderPlan(listOf(ReminderSpec("due", -30)))
            compose.setContent { QingjiTheme {
                ReminderPlanSheet(plan, false, true, singleMode = true, schedule = schedule, onDismiss = {}) {}
            } }
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("$tomorrow 23:40").fetchSemanticsNodes().size == 1
            }
        } finally {
            runBlocking { context.alertStore.edit {
                if (previous == null) it.remove(defaultTime) else it[defaultTime] = previous
            } }
        }
    }

    @Test fun repeatingRulesOmitSingleOccurrencePreview() {
        val schedule = TaskSchedule.parse(null, null, tomorrow.toString(), "17:00")
        val plan = ReminderPlan(listOf(ReminderSpec("due", -10)))
        compose.setContent { QingjiTheme {
            ReminderPlanSheet(plan, false, true, repeating = true, schedule = schedule, onDismiss = {}) {}
        } }
        compose.onNodeWithText("截止前 10 分钟").assertExists()
        compose.onNodeWithText("$tomorrow 16:50").assertDoesNotExist()
    }
}
