package cn.jkp.qingji.data.search

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.task.TaskEntity
import cn.jkp.qingji.domain.search.*
import cn.jkp.qingji.domain.time.TimeProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class TaskSearchDatabaseTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = LocalDateTime.parse("2026-12-31T10:00").atZone(zone).toInstant().toEpochMilli()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
    private val repo = SearchRepository(db, TimeProvider { now }, { zone })
    @After fun close() = db.close()

    @Test fun statusAndDueDatesMatchRowsAndCounts() = runBlocking {
        fun add(name: String, due: String?, time: String? = null, done: Boolean = false) {
            db.tasks().insert(TaskEntity(title = "会议$name", note = "资料", startDate = "2026-12-28",
                dueDate = due, dueTime = time, completedTime = if (done) now else null,
                createTime = now, updateTime = now))
        }
        add("甲", "2026-12-31", "10:00")
        add("乙", "2026-12-31")
        add("丙", null)
        add("丁", "2026-12-30", done = true)
        add("戊", "2027-01-01")
        add("己", "2027-01-04")
        add("庚", "2026-12-30")
        add("辛", "2026-12-31", "10:01")
        suspend fun check(expected: String, status: TodoStatus? = null, due: TimePreset? = null, none: Boolean = false) {
            val query = SearchQuery("会议 资料", setOf(SearchKind.TODO),
                SearchFilters(time = due?.let { TimeFilter(it) }, todoStatus = status, noDeadline = none))
            assertEquals(expected.length, repo.counts(query, locked = true)[SearchKind.TODO] ?: 0)
            assertEquals(expected, repo.search(query).joinToString("") { it.title.takeLast(1) })
        }
        check("乙丙戊己辛", TodoStatus.IN_PROGRESS)
        check("甲庚", TodoStatus.OVERDUE)
        check("甲乙丙戊己庚辛", TodoStatus.OPEN)
        check("甲", TodoStatus.OVERDUE, TimePreset.TODAY)
        check("丁", TodoStatus.DONE, TimePreset.YESTERDAY)
        check("丙", none = true)
        check("", TodoStatus.OVERDUE, none = true)
        check("戊", due = TimePreset.TOMORROW)
        check("己", due = TimePreset.NEXT_WEEK)
    }
}
