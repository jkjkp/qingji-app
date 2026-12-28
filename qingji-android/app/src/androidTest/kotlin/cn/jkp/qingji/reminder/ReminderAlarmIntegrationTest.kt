package cn.jkp.qingji.reminder

import android.app.NotificationManager
import androidx.test.platform.app.InstrumentationRegistry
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
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** 仅临时包显式运行。让 AlarmManager 实际唤起 Receiver，测试期间不改系统时钟或设备设置。 */
class ReminderAlarmIntegrationTest {
    @Test fun independentAlarmFiresAndCompletingFromNotificationCancelsAllLaterAlerts() = runBlocking<Unit> {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(ctx.packageName.endsWith(".flexremindqa") &&
            InstrumentationRegistry.getArguments().getString("isolatedDelivery") == "true")
        assertTrue(ctx.reminderHealth().canNotify)
        val repo = TaskRepository(QingjiDatabase.getInstance(ctx))
        val manager = ctx.getSystemService(NotificationManager::class.java)
        val zone = ZoneId.systemDefault()
        val first = Instant.ofEpochMilli(SystemTimeProvider.nowMillis()).atZone(zone).plusSeconds(68)
            .withSecond(0).withNano(0).toLocalDateTime()
        val plan = ReminderPlan(listOf(ReminderSpec("fixed", at = first.toString()),
            ReminderSpec("fixed", at = first.plusMinutes(30).toString())), 10, 2)
        val id = requireNotNull(repo.saveRecord(null,
            TaskDetailsInput("完成即停", "", "", "", "", "", reminderPlan = plan.encode())))
        try {
            val expected = checkNotNull(repo.findActive(id)).alerts(LocalTime.NOON, zone)
            val keys = expected.map { it.key }.toSet()
            Reminders.sync(ctx)
            assertEquals(2, keys.size)
            assertTrue(ctx.alertStore.data.first()[scheduledAlerts].orEmpty().containsAll(keys))
            val key = expected.first().key
            withTimeout(150_000L) {
                while (manager.activeNotifications.none { it.tag == key }) delay(150)
            }
            val posted = manager.activeNotifications.single { it.tag == key }
            assertEquals(NORMAL_TASK_CHANNEL, posted.notification.channelId)
            assertTrue(posted.postTime >= expected.first().time - FIRE_GRACE_MS)
            posted.notification.actions.single { it.title.toString() == "完成" }.actionIntent.send()
            withTimeout(12_000L) {
                ctx.alertStore.data.first { prefs -> prefs[scheduledAlerts].orEmpty().none { it in keys } }
                while (manager.activeNotifications.any { it.tag in keys }) delay(100)
            }
            val task = requireNotNull(repo.findActive(id))
            assertNotNull(task.completedTime)
            assertNull(task.startDate)
            assertNull(task.dueDate)
            assertEquals(plan.encode(), task.reminderPlan)
        } finally {
            repo.delete(id)
            Reminders.sync(ctx)
        }
    }
}
