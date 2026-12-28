package cn.jkp.qingji.data.task

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.domain.time.TimeProvider
import cn.jkp.qingji.reminder.alerts
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class TaskObservationTest {
    @Test
    fun renameOnlyChangesTitleAndRejectsDeletedRecord() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), QingjiDatabase::class.java).build()
        try {
            val repo = TaskRepository(db, TimeProvider { 123L })
            assertTrue(repo.save(null, TaskDetailsInput("原事项", "保留备注", "", "", "2026-12-10", "09:30")))
            val id = repo.observeTasks().first().single().id
            assertTrue(repo.setCompleted(id, true))
            assertTrue(repo.rename(id, "  新事项  "))
            val task = repo.observeTasks().first().single()
            assertEquals("新事项", task.title)
            assertEquals("保留备注", task.note)
            assertEquals("2026-12-10", task.dueDate)
            assertEquals("09:30", task.dueTime)
            assertEquals(123L, task.completedTime)
            assertTrue(repo.delete(id))
            assertFalse(repo.rename(id, "不应保存"))
        } finally { db.close() }
    }
    @Test
    fun saveAndEditKeepsDatePrecisionAndCompletion() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), QingjiDatabase::class.java).build()
        try {
            val repo = TaskRepository(db, TimeProvider { 123L })
            assertTrue(repo.save(null, TaskDetailsInput("待办", "备注", "2026-12-10", "", "2026-12-11", "09:30")))
            val id = repo.observeTasks().first().single().id
            assertTrue(repo.setCompleted(id, true))
            assertTrue(repo.save(id, TaskDetailsInput("已修改", "", "2026-12-10", "", "2026-12-12", "")))
            val task = repo.observeTasks().first().single()
            assertEquals("已修改", task.title)
            assertEquals("2026-12-10", task.startDate)
            assertNull(task.startTime)
            assertEquals("2026-12-12", task.dueDate)
            assertNull(task.dueTime)
            assertEquals(123L, task.completedTime)
        } finally { db.close() }
    }
    @Test
    fun observingTasksExcludesDeletedRecords() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), QingjiDatabase::class.java,
        ).build()
        try {
            val dao = db.tasks()
            val first = dao.insert(TaskEntity(title = "保留", createTime = 1, updateTime = 1))
            dao.insert(TaskEntity(title = "删除", isDeleted = true, deleteTime = 2, createTime = 1, updateTime = 2))
            assertEquals(listOf(first), TaskRepository(db).observeTasks().first().map { it.id })
        } finally {
            db.close()
        }
    }

    @Test
    fun recordOperationsPreserveOtherRecordsAndRejectMissingTargets() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), QingjiDatabase::class.java,
        ).build()
        try {
            val repo = TaskRepository(db, TimeProvider { 123L })
            val first = repo.create("  事项 A  ", "备注")
            val second = repo.create("事项 B", "")
            assertTrue(repo.setCompleted(first, true))
            assertTrue(repo.delete(first))
            assertFalse(repo.editText(first, "已删除", ""))
            assertTrue(repo.editText(second, "修改后", ""))
            assertTrue(repo.restore(first))
            assertFalse(repo.restore(first))
            assertFalse(repo.delete(-1))
            val results = repo.observeTasks().first().associateBy { it.id }
            assertEquals("事项 A", results[first]?.title)
            assertEquals(123L, results[first]?.completedTime)
            assertEquals("修改后", results[second]?.title)
            assertTrue(repo.setCompleted(first, false))
            assertNull(repo.observeTasks().first().first { it.id == first }.completedTime)
        } finally {
            db.close()
        }
    }

    @Test
    fun postponeOverdueMovesDeadlinesToTodayAndPreservesTime() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), QingjiDatabase::class.java).build()
        try {
            val fixedNow = 1_700_000_000_000L
            val today = Instant.ofEpochMilli(fixedNow).atZone(ZoneId.systemDefault()).toLocalDate()
            val repo = TaskRepository(db, TimeProvider { fixedNow })
            // 仅日期已过、昨天带时刻 → 推迟到今天并保留原时刻；已完成、未到期、无截止 → 不动。
            assertTrue(repo.save(null, TaskDetailsInput("仅日期逾期", "", "", "", today.minusDays(2).toString(), "")))
            assertTrue(repo.save(null, TaskDetailsInput("昨天带时刻", "", "", "", today.minusDays(1).toString(), "23:30")))
            assertTrue(repo.save(null, TaskDetailsInput("今天时刻已过", "", "", "", today.toString(), "00:30")))
            val finished = repo.create("已完成的逾期", "")
            assertTrue(repo.setCompleted(finished, true))
            assertTrue(repo.save(finished, TaskDetailsInput("已完成的逾期", "", "", "", today.minusDays(1).toString(), "")))
            assertTrue(repo.save(null, TaskDetailsInput("未到期", "", "", "", today.plusDays(5).toString(), "")))
            assertTrue(repo.save(null, TaskDetailsInput("无截止", "", "", "", "", "")))
            assertEquals(3, repo.postponeOverdueToToday())
            val tasks = repo.observeTasks().first().associateBy { it.title }
            assertEquals(today.toString(), tasks["仅日期逾期"]?.dueDate)
            assertNull(tasks["仅日期逾期"]?.dueTime)
            assertEquals(today.toString(), tasks["昨天带时刻"]?.dueDate)
            assertEquals("23:30", tasks["昨天带时刻"]?.dueTime)
            assertEquals(today.toString(), tasks["今天时刻已过"]?.dueDate)
            assertEquals("00:30", tasks["今天时刻已过"]?.dueTime)
            assertEquals(today.minusDays(1).toString(), tasks["已完成的逾期"]?.dueDate)
            assertEquals(today.plusDays(5).toString(), tasks["未到期"]?.dueDate)
            assertNull(tasks["无截止"]?.dueDate)
        } finally { db.close() }
    }

    @Test
    fun postponeSingleTaskUpdatesDueAndSupportsUndoWithoutActivityEvent() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), QingjiDatabase::class.java).build()
        try {
            val fixedNow = 1_700_000_000_000L
            val today = Instant.ofEpochMilli(fixedNow).atZone(ZoneId.systemDefault()).toLocalDate()
            val yesterday = today.minusDays(1).toString()
            val tomorrow = today.plusDays(1).toString()
            val repo = TaskRepository(db, TimeProvider { fixedNow })
            assertTrue(repo.save(null, TaskDetailsInput("报销单", "", "", "", yesterday, "18:00")))
            val id = repo.observeTasks().first().single().id
            val latestBefore = db.activityEvents().latest()

            val snapshot = repo.postponeTask(id, tomorrow, null)
            assertEquals(yesterday, snapshot?.before?.dueDate.toString())
            assertEquals("18:00", snapshot?.before?.dueTime.toString())
            val updated = repo.observeTasks().first().single()
            assertEquals(tomorrow, updated.dueDate)
            assertEquals("18:00", updated.dueTime)
            assertEquals(latestBefore, db.activityEvents().latest())

            assertTrue(repo.restorePostponed(listOf(checkNotNull(snapshot))))
            val restored = repo.observeTasks().first().single()
            assertEquals(yesterday, restored.dueDate)
            assertEquals("18:00", restored.dueTime)
            assertEquals(latestBefore, db.activityEvents().latest())

            // 显式清空时刻时转为全天。
            val cleared = checkNotNull(repo.postponeTask(id, tomorrow, ""))
            assertNull(repo.observeTasks().first().single().dueTime)
            assertTrue(repo.restorePostponed(listOf(cleared)))

            assertTrue(repo.setCompleted(id, true))
            assertNull(repo.postponeTask(id, tomorrow, null))
        } finally { db.close() }
    }

    @Test fun postponeOvernightMovesBothDatesAndRestoresReminders() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), QingjiDatabase::class.java).build()
        try {
            val now = 1_700_000_000_000L
            val today = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
            val repo = TaskRepository(db, TimeProvider { now })
            val before = TaskDetailsInput("打电话", "", today.minusDays(3).toString(), "23:30",
                today.minusDays(1).toString(), "00:15", true, true)
            val id = checkNotNull(repo.saveRecord(null, before))
            val snapshot = checkNotNull(repo.postponeTask(id, today.plusDays(2).toString()))
            val moved = repo.observeTasks().first().single()
            assertEquals(today.plusDays(2).toString(), moved.startDate)
            assertEquals(today.plusDays(4).toString(), moved.dueDate)
            assertEquals("23:30", moved.startTime)
            assertEquals("00:15", moved.dueTime)
            assertTrue(moved.startReminder && moved.dueReminder)
            val zone = ZoneId.systemDefault()
            assertEquals(listOf(today.plusDays(2).atTime(23, 30), today.plusDays(4).atTime(0, 15)),
                moved.alerts(java.time.LocalTime.NOON, zone).map { Instant.ofEpochMilli(it.time).atZone(zone).toLocalDateTime() })
            assertTrue(repo.restorePostponed(listOf(snapshot)))
            val restored = repo.observeTasks().first().single()
            assertEquals(before.startDate, restored.startDate)
            assertEquals(before.dueDate, restored.dueDate)
            assertEquals(before.startTime, restored.startTime)
            assertEquals(before.dueTime, restored.dueTime)
        } finally { db.close() }
    }

    @Test fun batchRetainsOvernightSpanAndUndoDoesNotClobberNewDates() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), QingjiDatabase::class.java).build()
        try {
            val now = 1_700_000_000_000L
            val today = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
            val repo = TaskRepository(db, TimeProvider { now })
            val original = TaskDetailsInput("跨天", "", today.minusDays(2).toString(), "22:00",
                today.minusDays(1).toString(), "03:00")
            val id = checkNotNull(repo.saveRecord(null, original))
            val batch = repo.postponeOverdueToTodayWithUndo()
            val moved = repo.observeTasks().first().single()
            assertEquals(today.toString(), moved.startDate)
            assertEquals(today.plusDays(1).toString(), moved.dueDate)
            assertEquals("03:00", moved.dueTime)
            assertTrue(repo.restorePostponed(batch))
            val deadline = checkNotNull(repo.postponeTask(id, today.plusDays(3).toString(), deadlineOnly = true))
            assertEquals(original.startDate, repo.observeTasks().first().single().startDate)
            repo.save(id, original.copy(dueDate = today.plusDays(6).toString()))
            assertFalse(repo.restorePostponed(listOf(deadline)))
            assertEquals(today.plusDays(6).toString(), repo.observeTasks().first().single().dueDate)
        } finally { db.close() }
    }
}
