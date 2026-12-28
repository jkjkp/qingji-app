package cn.jkp.qingji.data.task

import cn.jkp.qingji.data.database.QingjiDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class TaskDatabaseTest {
    @Test
    fun dataSurvivesReopenAndSupportsCompletionAndUndo() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "test-task-${UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder(context, QingjiDatabase::class.java, name).build()
        var db = open()
        try {
            val dao = db.tasks()
            val firstId = dao.insert(TaskEntity(title = "date only", dueDate = "2026-12-09", createTime = 100, updateTime = 100))
            val secondId = dao.insert(TaskEntity(title = "no date", createTime = 101, updateTime = 101))
            assertNotEquals(firstId, secondId)
            val task = requireNotNull(dao.findById(firstId))
            assertEquals(null, task.dueTime)
            assertEquals(1, dao.update(task.copy(completedTime = 200, updateTime = 200)))
            assertEquals(200L, dao.findById(firstId)?.completedTime)
            assertEquals(1, dao.update(task.copy(isDeleted = true, deleteTime = 300, updateTime = 300)))
            assertEquals(listOf(secondId), dao.findActive().map { it.id })
            assertEquals(1, dao.update(task.copy(updateTime = 400)))
            db.close()
            db = open()
            assertEquals(listOf(firstId, secondId), db.tasks().findActive().map { it.id })
            assertEquals("date only", db.tasks().findById(firstId)?.title)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }
}
