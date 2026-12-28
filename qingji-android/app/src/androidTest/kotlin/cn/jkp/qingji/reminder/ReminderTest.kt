package cn.jkp.qingji.reminder

import android.app.Notification
import android.app.NotificationManager
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.task.*
import cn.jkp.qingji.domain.time.TimeProvider
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.domain.task.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import java.time.*

class ReminderTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val zone = ZoneId.systemDefault()
    private val hour = LocalTime.of(9,0)

    @Test fun repeatReminders() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context,QingjiDatabase::class.java).build()
        try {
            val day = LocalDate.of(2026,12,12)
            val now = day.atStartOfDay(zone).toInstant().toEpochMilli()
            val repo = TaskRepository(db,TimeProvider { now })
            val rule = RepeatRule(PeriodKind.DAILY,day,times=setOf(LocalTime.of(8,0),LocalTime.NOON,LocalTime.of(18,0)),end=day)
            val input = TaskDetailsInput("测试","","","","","",dueReminder=true,repeatRule=rule.encode())
            repo.save(null,input)
            val task = repo.observeTasks().first().single()
            suspend fun list() = repo.plan(repo.observeTasks().first().single(),
                repo.completions().first().map { it.slot }.toSet(),now,zone,hour,emptySet())
            val slots = rule.slots(day)
            repo.mark(task.id,slots[1],true)
            assertEquals(listOf(slots.first(),slots.last()),list().map { it.occurrence })
            repo.mark(task.id,slots[0],true)
            repo.mark(task.id,slots[2],true)
            assertTrue(list().isEmpty())
            repo.save(task.id,input.copy(repeatRule=RepeatRule(PeriodKind.WEEKLY,day,quota=1).encode()))
            assertEquals("Q:$day",list().first().occurrence)
            repo.quota(task.id,"q")
            assertEquals("Q:2026-12-14",list().first().occurrence)
        } finally { db.close() }
    }

    @Test fun editAndCancel() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context,QingjiDatabase::class.java).build()
        try {
            val repo = TaskRepository(db)
            val input = TaskDetailsInput("测试","","2027-01-01","","2027-01-02","12:30")
            repo.save(null,input)
            suspend fun alerts() = repo.observeTasks().first().flatMap { it.alerts(hour,zone) }
            val id = repo.observeTasks().first().single().id
            assertTrue(alerts().isEmpty())
            repo.save(id,input.copy(startReminder=true,dueReminder=true))
            val pair = alerts()
            assertEquals(2,pair.size)
            assertEquals(hour, Instant.ofEpochMilli(pair.first().time).atZone(zone).toLocalTime())
            repo.save(id,input.copy(dueReminder=true,dueTime="12:31"))
            assertEquals(pair.last().time+60000,alerts().single().time)
            repo.setCompleted(id,true)
            assertTrue(alerts().isEmpty())
            repo.setCompleted(id,false)
            assertEquals(1,alerts().size)
            repo.delete(id)
            assertTrue(alerts().isEmpty())
        } finally { db.close() }
    }

    @Test fun sameInstantStartAndDueMergeWhileDistinctTimesFireTwice() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        try {
            val day = LocalDate.of(2027, 1, 1)
            val now = day.atStartOfDay(zone).toInstant().toEpochMilli()
            val repo = TaskRepository(db, TimeProvider { now })
            val sameDay = TaskDetailsInput("同刻", "", "2027-01-01", "", "2027-01-01", "", startReminder = true, dueReminder = true)
            val id = checkNotNull(repo.saveRecord(null, sameDay))
            val merged = repo.observeTasks().first().single().alerts(hour, zone)
            assertEquals(1, merged.size)
            assertEquals("开始与截止", merged.single().kind)

            repo.save(id, sameDay.copy(startTime = "09:00", dueTime = "11:00"))
            val distinct = repo.observeTasks().first().single().alerts(hour, zone)
            assertEquals(listOf("开始", "截止"), distinct.map { it.kind })

            val rule = RepeatRule(PeriodKind.DAILY, day, times = setOf(LocalTime.of(10, 0)), end = day)
            repo.save(id, sameDay.copy(startDate = "2027-01-01", dueDate = "2027-01-01", repeatRule = rule.encode()))
            val repeatPlanned = repo.plan(repo.observeTasks().first().single(), emptySet(), now, zone, hour, emptySet())
            assertEquals(1, repeatPlanned.size)
            assertEquals("开始与截止", repeatPlanned.single().kind)
        } finally { db.close() }
    }

    /** 仅用于临时创建的空白验收模拟器。 */
    @Test fun deviceAlarm() = runBlocking<Unit> {
        val phase = InstrumentationRegistry.getArguments().getString("isolatedAlarm")
        Assume.assumeTrue(phase != null)
        val repo = TaskRepository(QingjiDatabase.getInstance(context))
        val notifications = context.getSystemService(NotificationManager::class.java)
        val title = "轻记独立设备验收"
        if (phase == "repeat") {
            val row = repo.observeTasks().first().single()
            require(row.title == title)
            val at = Instant.ofEpochMilli(SystemTimeProvider.nowMillis()).atZone(zone).plusMinutes(1).withSecond(0).withNano(0)
            val rule = RepeatRule(PeriodKind.DAILY,at.toLocalDate(),times=setOf(at.toLocalTime()))
            repo.setCompleted(row.id,false)
            repo.save(row.id,TaskDetailsInput(title,"","","","","",dueReminder=true,repeatRule=rule.encode()))
            Reminders.sync(context)
        } else if (phase == "advance") {
            val row = repo.observeTasks().first().single()
            require(row.title == title && row.repeatRule != null)
            val posted = notifications.activeNotifications.single { it.tag?.startsWith("${row.id}/") == true }
            posted.notification.actions[0].actionIntent.send()
            kotlinx.coroutines.withTimeout(10000) { repo.completions().first { it.any { mark -> mark.taskId == row.id } } }
            Reminders.sync(context)
            assertNull(repo.findActive(row.id)?.completedTime)
            assertTrue(notifications.activeNotifications.none { it.tag == posted.tag })
        } else if (phase == "schedule") {
            val existing = repo.observeTasks().first()
            check(existing.isEmpty() || existing.single().title == title)
            val at = Instant.ofEpochMilli(SystemTimeProvider.nowMillis()).atZone(zone).plusMinutes(1).withSecond(0).withNano(0)
            repo.save(existing.singleOrNull()?.id,TaskDetailsInput(title,"","","",at.toLocalDate().toString(),at.toLocalTime().toString(),dueReminder=true))
            Reminders.sync(context)
            println("ALARM_TIME=" + at.toInstant().toEpochMilli())
        } else {
            val task = repo.observeTasks().first().single()
            check(task.title == title)
            if (phase == "verify") {
                val notification = notifications.activeNotifications.single { it.tag == task.alerts(hour,zone).single().key }.notification
                assertEquals(title,notification.extras.getString("android.title"))
                assertNotNull(notification.contentIntent)
                assertEquals(Notification.VISIBILITY_PUBLIC, notification.visibility)
                assertEquals(Notification.CATEGORY_ALARM, notification.category)
                if (android.os.Build.VERSION.SDK_INT < 34 || notifications.canUseFullScreenIntent()) {
                    assertNotNull(notification.fullScreenIntent)
                }
                assertEquals(3, notification.actions.size)
                assertEquals("更多", notification.actions[2].title.toString())
                assertNotNull(notification.actions[2].actionIntent)
                notification.actions[1].actionIntent.send()
                val field = androidx.datastore.preferences.core.longPreferencesKey(task.alerts(hour,zone).single().key)
                kotlinx.coroutines.withTimeout(10000) { context.alertStore.data.first { (it[field] ?: 0L) > 0L } }
                Reminders.sync(context)
                assertTrue(notifications.activeNotifications.none { it.tag == task.alerts(hour,zone).single().key })
            } else if (phase == "later") {
                val key = task.alerts(hour,zone).single().key
                val next = context.alertStore.data.first()[androidx.datastore.preferences.core.longPreferencesKey(key)]
                val remaining = checkNotNull(next) - SystemTimeProvider.nowMillis()
                assertTrue("remaining=$remaining", remaining in 810000L..900000L)
            } else if (phase == "complete") assertNotNull(task.completedTime)
            else if (phase == "tap") {
                notifications.activeNotifications.single { it.tag == task.alerts(hour,zone).single().key }.notification.actions[0].actionIntent.send()
                kotlinx.coroutines.withTimeout(10000) { repo.observeTasks().first { it.single().completedTime != null } }
            }
        }
    }
}
