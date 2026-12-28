package cn.jkp.qingji.reminder

import android.app.Notification
import android.app.NotificationManager
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.MainDeepLinkIntents
import cn.jkp.qingji.data.task.TaskEntity
import cn.jkp.qingji.domain.time.SystemTimeProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** 只使用隔离包的系统通知，投递状态单独保存在内存，不读写已有任务。 */
class ReminderDeliveryDeviceTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val notifications = ctx.getSystemService(NotificationManager::class.java)
    private val task = TaskEntity(id = Long.MAX_VALUE - 17, title = "提醒投递验证", createTime = 0, updateTime = 0)
    private val now = SystemTimeProvider.nowMillis()

    private fun requireIsolation() {
        assumeTrue(ctx.packageName != "cn.jkp.qingji" || InstrumentationRegistry.getArguments().getString("isolatedDelivery") == "true")
        assumeTrue(ctx.reminderHealth().canNotify)
    }

    private suspend fun posted(alert: Alert, contains: String): Notification = withTimeout(5_000L) {
        var result: Notification? = null
        while (result == null) {
            result = notifications.activeNotifications.firstOrNull {
                it.tag == alert.key && it.notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains(contains)
            }?.notification
            if (result == null) delay(100)
        }
        result
    }

    @Test fun realNotificationActionsStrengthsAndMergedSubmission() = runBlocking {
        requireIsolation()
        val alert = Alert(task, "自定义", now, strength = "normal")
        val early = alert.copy(kind = "提前", time = now - 900_000L, strength = "important")
        val store = mutablePreferencesOf(scheduledAlerts to setOf(alert.key, early.key))
        try {
            val progress = DeliveryProgress(store)
            progress[early] = DeliveryState(now)
            val dispatcher = ReminderDispatch(ctx, progress, now, MainDeepLinkIntents)
            dispatcher.run(listOf(early, alert))
            val notification = posted(alert, "自定义")
            assertEquals(TASK_CHANNEL, notification.channelId)
            assertNull(notification.fullScreenIntent)
            assertEquals(Notification.CATEGORY_REMINDER, notification.category)
            assertEquals(listOf("完成", "稍后 15 分钟", "更多"), notification.actions.map { it.title.toString() })
            assertNotNull(notification.actions[2].actionIntent)
            assertEquals(-1L, progress[early].fire)
            assertEquals(-1L, progress[alert].fire)
            assertTrue(notifications.activeNotifications.none { it.tag == early.key })
        } finally {
            val cleanup = ReminderDispatch(ctx, DeliveryProgress(store), now, MainDeepLinkIntents)
            cleanup.run(emptyList())
        }
    }

    @Test fun realNormalChannelRepeatAndManualStopSurviveFreshDispatcher() = runBlocking {
        requireIsolation()
        val alert = Alert(task, "指定时间", now, strength = "normal", intervalMinutes = 30, maxRepeats = 2)
        val store = mutablePreferencesOf(scheduledAlerts to setOf(alert.key))
        fun sync(at: Long, stop: Boolean = false): DeliveryState {
            val state = DeliveryProgress(store)
            val dispatcher = ReminderDispatch(ctx, state, at, MainDeepLinkIntents)
            if (stop) {
                state[alert] = state[alert].stop()
                dispatcher.cancel(alert.key)
            }
            dispatcher.run(listOf(alert))
            state.persist(store, dispatcher.next, dispatcher.failed)
            return DeliveryProgress(store)[alert]
        }
        try {
            val first = sync(now)
            assertEquals(NORMAL_TASK_CHANNEL, posted(alert, "指定时间").channelId)
            assertEquals(DeliveryState(now + 1_800_000L, 0, true), first)
            assertEquals(first, sync(now + 10_000L))
            val next = sync(first.fire)
            posted(alert, "持续提醒 1/2")
            assertEquals(DeliveryState(now + 3_600_000L, 1, true), next)
            assertEquals(-1L, sync(first.fire, stop = true).fire)
            assertEquals(-1L, sync(next.fire).fire)
            withTimeout(5_000L) { while (notifications.activeNotifications.any { it.tag == alert.key }) delay(100) }
        } finally {
            ReminderDispatch(ctx, DeliveryProgress(store), now, MainDeepLinkIntents).run(emptyList())
        }
    }
}
