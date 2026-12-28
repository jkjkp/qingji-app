package cn.jkp.qingji

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.idea.IdeaInput
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.data.task.TaskEntity
import cn.jkp.qingji.domain.time.TimeProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class BatchDeletionTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
    private val app = AppContainer(context, TimeProvider { 1000 }, databaseFactory = { db })
    private val tasks = app.tasks
    private val ledger = app.ledger
    private val ideas = app.ideas

    @After fun close() = db.close()

    private suspend fun count() = app.activity.observeHeat().first().values.sum()

    @Test fun stalePreviewAndStaleReceiptDoNotPartiallyWrite() = runBlocking {
        val a = tasks.create("一", "")
        val b = tasks.create("二", "")
        val ids = linkedSetOf(a, b)
        val plan = tasks.deletions.prepare(ids)
        assertTrue(tasks.rename(b, "改名"))
        assertTrue(runCatching { plan.confirm() }.isFailure)
        assertEquals(ids, tasks.observeTasks().first().map { it.id }.toSet())
        val initial = count()
        val undo = tasks.deletions.prepare(ids).confirm()
        assertEquals(initial + 2, count())
        assertTrue(tasks.restore(b))
        val recent = tasks.deletions.prepare(setOf(b)).confirm()
        assertTrue(runCatching { undo() }.isFailure)
        assertEquals(0, tasks.observeTasks().first().size)
        assertEquals(initial + 2, count())
        recent()
        assertNotNull(tasks.findActive(b))
    }

    @Test fun laterWriteFailureRollsBackEarlierRowsAndActivity() = runBlocking {
        val a = tasks.create("甲", "")
        val b = tasks.create("乙", "")
        val initial = count()
        db.withTransaction {
            db.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER stop_second BEFORE UPDATE ON task WHEN OLD.id=$b BEGIN SELECT RAISE(ABORT,'stop'); END",
            )
        }
        val plan = tasks.deletions.prepare(linkedSetOf(a, b))
        assertTrue(runCatching { plan.confirm() }.isFailure)
        assertEquals(2, tasks.observeTasks().first().size)
        assertEquals(initial, count())
    }

    @Test fun moneyTotalsAndCategoryHistorySurviveUndo() = runBlocking {
        val c = ledger.addCategory("餐饮")
        val d = ledger.addCategory("其他")
        val a = ledger.save(null, LedgerInput("expense", false, "18.01", c, "午饭", 100))
        val b = ledger.save(null, LedgerInput("income", true, "3.13", d, "退款", 120))
        val initial = count()
        val totals = ledger.observeTotals(0, 200).first()
        val labels = ledger.labelDeletions.prepare(setOf(c, d)).confirm()
        assertEquals(totals, ledger.observeTotals(0, 200).first())
        assertEquals(initial, count())
        labels()
        val plan = ledger.deletions.prepare(setOf(a, b))
        assertTrue(plan.impact.contains("支出 ¥18.01，收入 ¥3.13（含退款 ¥3.13）"))
        val undo = plan.confirm()
        assertEquals(0L, ledger.observeTotals(0, 200).first().count)
        assertEquals(initial + 2, count())
        undo()
        assertEquals(totals, ledger.observeTotals(0, 200).first())
        assertEquals(initial, count())
    }

    @Test fun ideasKeepLabelsAndStaleLabelUndoIsAtomic() = runBlocking {
        val a = ideas.addTag("工作")
        val b = ideas.addTag("家庭")
        val ids = setOf("一", "二").map { ideas.save(null, IdeaInput(it, 100, setOf(a, b), emptyList())) }.toSet()
        val initial = count()
        val restoreTags = ideas.labelDeletions.prepare(linkedSetOf(a, b)).confirm()
        assertTrue(ideas.observeIdeas().first().all { row -> row.tags.size == 2 && row.tags.all { it.tagDeleted } })
        assertEquals(b, ideas.addTag("家庭"))
        assertTrue(runCatching { restoreTags() }.isFailure)
        assertTrue(ideas.observeTags().first().single { it.id == a }.isDeleted)
        val undo = ideas.deletions.prepare(ids).confirm()
        assertEquals(initial + 2, count())
        assertTrue(ideas.observeIdeas().first().isEmpty())
        undo()
        assertEquals(initial, count())
        assertEquals(2, ideas.observeIdeas().first().size)
    }

    @Test fun repeatedTaskRetainsCompletionsAndReminderAfterUndo() = runBlocking {
        val day = java.time.LocalDate.of(2026, 12, 17)
        val rule = cn.jkp.qingji.domain.task.RepeatRule(
            cn.jkp.qingji.domain.task.PeriodKind.DAILY, day, times = setOf(java.time.LocalTime.NOON),
        )
        val input = cn.jkp.qingji.data.task.TaskDetailsInput(
            "提醒", "", "", "", "", "", dueReminder = true, repeatRule = rule.encode(),
        )
        val id = checkNotNull(tasks.saveRecord(null, input))
        val slot = rule.slots(day).first()
        tasks.mark(id, slot, true)
        val plan = tasks.deletions.prepare(setOf(id))
        assertTrue(plan.impact.contains("1 项重复待办"))
        val undo = plan.confirm()
        assertNull(tasks.findActive(id))
        undo()
        assertTrue(tasks.findActive(id)!!.dueReminder)
        assertEquals(rule.encode(), tasks.findActive(id)!!.repeatRule)
        assertEquals(slot, tasks.completions().first().single().slot)
    }

    @Test fun largeBatchCrossesSqlVariableLimitAndLeavesNewRowsAlone() = runBlocking {
        val ids = db.withTransaction {
            (1..1500).mapTo(linkedSetOf()) {
                db.tasks().insert(TaskEntity(title = "测量$it", createTime = 1000, updateTime = 1000))
            }
        }
        val start = SystemClock.elapsedRealtime()
        val plan = tasks.deletions.prepare(ids)
        val ready = SystemClock.elapsedRealtime()
        assertEquals(3, plan.samples.size)
        val extra = tasks.create("不在确认范围", "")
        val before = SystemClock.elapsedRealtime()
        val undo = plan.confirm()
        val end = SystemClock.elapsedRealtime()
        assertEquals(extra, tasks.observeTasks().first().single().id)
        assertEquals(1501, count())
        val undoStart = SystemClock.elapsedRealtime()
        undo()
        val restored = SystemClock.elapsedRealtime()
        Log.i("DeleteScale", "1500 preview=${ready-start}ms delete=${end-before}ms undo=${restored-undoStart}ms")
        assertEquals(1, count())
        assertEquals(1501, tasks.observeTasks().first().size)
    }
}
