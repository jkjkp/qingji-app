package cn.jkp.qingji

import android.content.ActivityNotFoundException
import android.provider.Settings
import cn.jkp.qingji.ui.components.launchBatterySettings
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.reminder.ReminderTestScheduler
import cn.jkp.qingji.reminder.alertStore
import cn.jkp.qingji.reminder.scheduledAlerts
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class ReminderHealthScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun openHealth() {
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithTag("mineOverview").performScrollToNode(hasText("设置"))
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithTag("settingsList").performScrollToNode(hasText("提醒保障"))
        compose.onNodeWithText("提醒保障").performClick()
    }

    @Test fun blockedSystemPagesFallBackToApplicationThenSettings() {
        val visited = mutableListOf<String?>()
        launchBatterySettings(compose.activity) {
            visited.add(it.action)
            when (it.action) {
                Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS -> throw SecurityException()
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS -> throw ActivityNotFoundException()
            }
        }
        assertEquals(listOf(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS,
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Settings.ACTION_SETTINGS), visited)
    }

    @Test fun guideSurvivesRecreationAndReturnsToSettings() {
        openHealth()
        compose.onNodeWithText("自启动与后台活动").performScrollTo().performClick()
        compose.onNodeWithText("切换品牌").performClick()
        compose.onNodeWithText("荣耀").performScrollTo().performClick()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("荣耀").assertExists()
        compose.onNodeWithText("应用启动管理", substring = true).assertExists()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("待办提醒通知").assertExists()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithTag("settingsList").assertExists()
    }

    @Test fun isolatedStartAndCancelDoesNotChangeTaskAlarms() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("isolatedHealth") == "yes")
        val ctx = compose.activity.applicationContext
        val before = runBlocking { ctx.alertStore.data.first()[scheduledAlerts] }
        openHealth()
        compose.onNodeWithText("开始测试").performScrollTo().performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("取消测试").fetchSemanticsNodes().isNotEmpty() }
        val trial = runBlocking { checkNotNull(ReminderTestScheduler.latest(ctx).first()) }
        compose.activityRule.scenario.recreate()
        compose.waitUntil(5000) { compose.onAllNodesWithText("取消测试").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("取消测试").performScrollTo().performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("开始测试").fetchSemanticsNodes().isNotEmpty() }
        runBlocking {
            ReminderTestScheduler.fire(ctx, trial.id, trial.planned)
            assertNull(ReminderTestScheduler.latest(ctx).first())
            assertEquals(before, ctx.alertStore.data.first()[scheduledAlerts])
        }
    }
}
