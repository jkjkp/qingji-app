package cn.jkp.qingji.data.task

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.domain.time.TimeProvider
import cn.jkp.qingji.domain.task.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class RepeatTest {
    @Test fun quotaCycles() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext,QingjiDatabase::class.java).build()
        try {
            var day = LocalDate.of(2026,12,13)
            val repo = TaskRepository(db,TimeProvider { day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() })
            for (period in listOf(PeriodKind.WEEKLY,PeriodKind.MONTHLY,PeriodKind.YEARLY)) {
                val rule = RepeatRule(period,day,quota=2)
                repo.save(null,TaskDetailsInput(period.name,"","","","","",repeatRule=rule.encode()))
                val id = repo.observeTasks().first().first { it.title == period.name }.id
                assertTrue(repo.quota(id,"1"))
                assertFalse(repo.quota(id,"1"))
                assertTrue(repo.quota(id,"2"))
                assertFalse(repo.quota(id,"3"))
                assertEquals(rule.nextCycle(day),rule.quotaDate(day,repo.quotaCount(id,rule,day)))
                assertTrue(repo.quota(id,"2",true))
                assertEquals(1,repo.quotaCount(id,rule,day))
                day = rule.nextCycle(day)
                assertEquals(0,repo.quotaCount(id,rule,day))
                assertTrue(repo.quota(id,"3"))
            }
        } finally { db.close() }
    }

    @Test fun independentMarks() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext,QingjiDatabase::class.java).build()
        try {
            var now = 1L
            val repo = TaskRepository(db,TimeProvider { now })
            val day = LocalDate.of(2026,1,1)
            val rule = RepeatRule(PeriodKind.DAILY,day,times=setOf(LocalTime.NOON,LocalTime.of(8,0)))
            val input = TaskDetailsInput("测试","","","","","",repeatRule=rule.encode())
            repo.save(null,input)
            val task = repo.observeTasks().first().single()
            val slots = rule.slots(day)
            repo.mark(task.id,slots.first(),true)
            repo.mark(task.id,slots.first(),true)
            assertEquals(1L,repo.completions().first().single().completedAt)
            repo.save(task.id,input.copy(repeatRule=rule.copy(end=day).encode()))
            now++
            repo.mark(task.id,slots.last(),true)
            assertEquals(2,repo.completions().first().size)
            repo.mark(task.id,slots.first(),false)
            assertEquals(2L,repo.completions().first().single().completedAt)
            assertFalse(repo.setCompleted(task.id,true))
        } finally { db.close() }
    }
}
