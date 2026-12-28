package cn.jkp.qingji.reminder

import android.app.Notification
import android.app.NotificationManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.MainActivity
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.task.TaskDetailsInput
import cn.jkp.qingji.data.task.TaskRepository
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.ReminderSpec
import cn.jkp.qingji.domain.time.SystemTimeProvider
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** 必须显式选择隔离包。只操作本例创建的记录和通知，不调整设备时钟或其他待办。 */
class ReminderInteractionTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val manager = ctx.getSystemService(NotificationManager::class.java)
    private fun now() = SystemTimeProvider.nowMillis()

    private suspend fun notification(alert: Alert, active: Boolean): Notification? {
        fun current() = manager.activeNotifications.firstOrNull { it.tag == alert.key }?.notification
        var value = current()
        val observed = withTimeoutOrNull(8_000L) {
            while ((value != null) != active) {
                delay(80)
                value = current()
            }
            true
        }
        check(observed == true) { "等待通知 active=$active 超时，投递状态 ${state(alert)}" }
        return value
    }

    private suspend fun state(alert: Alert) = DeliveryProgress(ctx.alertStore.data.first())[alert]

    private suspend fun openMore(alert: Alert) {
        // 通知移除时，广播可能还在重排并持久化上一次的稍后时间。先等同一把锁释放，
        // 否则测试直接写入的模拟到期时刻会被上一轮重排覆盖。
        Reminders.sync(ctx)
        // 仅提前此条测试闹钟，实际提交、动作及重排走原路径。
        ctx.alertStore.edit { it[longPreferencesKey(alert.key)] = now() }
        Reminders.sync(ctx)
        val action = checkNotNull(notification(alert, true)).actions.single { it.title.toString() == "更多" }
        compose.runOnIdle { action.actionIntent.send() }
        // 切换到提醒 Activity 的一帧内，旧窗口已移除，新窗口可能还没有 Compose 根节点。
        compose.waitUntil(8_000L) {
            compose.onAllNodesWithText("稍后提醒").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        assertTrue(compose.onAllNodesWithText(alert.task.title).fetchSemanticsNodes().isNotEmpty())
    }

    private suspend fun waitForAction(alert: Alert, action: String): DeliveryState {
        val prefs = withTimeoutOrNull(8_000L) {
            ctx.alertStore.data.first { !DeliveryProgress(it)[alert].automatic }
        } ?: error("等待 $action 写入超时，投递状态 ${state(alert)}")
        notification(alert, false)
        return DeliveryProgress(prefs)[alert]
    }

    @Test fun moreSchedulesFiveMinutesCustomAndStopWithoutMovingOrCompletingTheTask() = runBlocking<Unit> {
        assumeTrue(ctx.packageName != "cn.jkp.qingji" &&
            InstrumentationRegistry.getArguments().getString("isolatedDelivery") == "true")
        assumeTrue(ctx.reminderHealth().canNotify)
        val repo = TaskRepository(QingjiDatabase.getInstance(ctx))
        val zone = ZoneId.systemDefault()
        val at = Instant.ofEpochMilli(now()).atZone(zone).plusDays(1).withSecond(0).withNano(0).toLocalDateTime()
        val plan = ReminderPlan(listOf(ReminderSpec("fixed", at = at.toString())), 30, 3)
        val id = checkNotNull(repo.saveRecord(null,
            TaskDetailsInput("多提醒动作验证", "", "", "", "", "", reminderPlan = plan.encode())))
        try {
            val before = checkNotNull(repo.findActive(id))
            val alert = before.alerts(LocalTime.of(9, 0), zone).single()
            openMore(alert)
            compose.onNodeWithText("5 分钟后").performScrollTo().performClick()
            val short = waitForAction(alert, "5 分钟后")
            assertTrue(short.fire - now() in 270_000L..300_000L)

            openMore(alert)
            compose.onNodeWithText("指定日期和时间").performScrollTo().performClick()
            compose.onNodeWithText("确定").performClick()
            val custom = waitForAction(alert, "指定日期和时间")
            assertTrue(custom.fire - now() in 3_400_000L..3_600_000L)

            openMore(alert)
            compose.onNodeWithText("停止本次持续提醒").performScrollTo().performClick()
            assertEquals(-1L, waitForAction(alert, "停止本次持续提醒").fire)
            assertEquals(before, repo.findActive(id))
            Reminders.sync(ctx)
            assertEquals(-1L, DeliveryProgress(ctx.alertStore.data.first())[alert].fire)
        } finally {
            repo.delete(id)
            Reminders.sync(ctx)
        }
    }
}
