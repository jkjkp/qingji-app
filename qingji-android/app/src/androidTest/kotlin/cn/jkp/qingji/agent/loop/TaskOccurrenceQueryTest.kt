package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.data.task.TaskDetailsInput
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.ReminderSpec
import java.time.OffsetDateTime
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TaskOccurrenceQueryTest : ConversationLoopFixture() {
    private val date = "2026-12-25"
    private val twice = "DAILY|2026-12-24||08:00,19:00|2026-12-26|"
    private val allDay = "DAILY|2026-12-01||||"
    private suspend fun seed(rule: String = twice, title: String = "练琴", plan: String? = null) =
        requireNotNull(tasks.saveRecord(null,TaskDetailsInput(title,"乐谱","","","","",
            repeatRule=rule,reminderPlan=plan)))

    private fun query(vararg args: Pair<String,Any>) = call("query_tasks","date_field" to "occurrence",*args)
    private fun range(first: String = date, last: String = first, vararg args: Pair<String,Any>) =
        query("start" to first,"end" to last,*args)

    private fun JSONObject.results() = getJSONArray("items").let { rows ->
        List(rows.length()) { rows.getJSONObject(it) }
    }

    @Test fun oneMarkAndTwoRemindersAreNotTwoCompletedOccurrences() = scenario {
        val plan = ReminderPlan(listOf(ReminderSpec("due"),ReminderSpec("due",-30))).encode()
        val id = seed(plan=plan)
        tasks.create("练琴","单次任务")
        val early = "$date 08:00"
        assertTrue(tasks.mark(id,early,true))
        val fetched = read(range())
        assertEquals("occurrence",fetched.getString("date_field"))
        assertEquals("complete",fetched.getString("coverage"))
        assertEquals(2,fetched.getInt("count"))
        val rows = fetched.results()
        assertEquals(listOf(early,"$date 19:00"),rows.map { it.getString("slot") })
        assertEquals(listOf(true,false),rows.map { it.getBoolean("occurrence_completed") })
        assertTrue(rows.all { it.getLong("id")==id && !it.has("completed") && !it.has("version") })
        assertEquals(now,OffsetDateTime.parse(rows[0].getString("completed_at")).toInstant().toEpochMilli())
        assertFalse(rows[1].has("completed_at"))
        assertTrue(tasks.isOccurrenceMarked(id,early))
        assertTrue(tasks.mark(id,early,false))
        assertTrue(read(range()).results().none { it.getBoolean("occurrence_completed") })
    }

    @Test fun currentRuleInheritsMatchingSlotAndIncludesEndDateOnlyOnce() = scenario {
        val id = seed()
        val early = "$date 08:00"
        assertTrue(tasks.mark(id,early,true))
        val changed = "DAILY|2026-12-25||08:00|2026-12-26|"
        assertTrue(tasks.save(id,TaskDetailsInput("练琴","乐谱","","","","",repeatRule=changed)))
        val gone = seed()
        assertTrue(tasks.mark(gone,early,true))
        assertTrue(tasks.delete(gone))
        seed(title="晨跑")
        val rows = read(range("2026-12-24","2026-12-27","keyword" to "练琴")).results()
        assertEquals(listOf(early,"2026-12-26 08:00"),rows.map { it.getString("slot") })
        assertEquals(listOf(true,false),rows.map { it.getBoolean("occurrence_completed") })
    }

    @Test fun allDayAndMissingMonthDayFollowTheSavedRule() = scenario {
        seed("MONTHLY|2026-12-01|31|||")
        val dec = read(range("2026-12-01","2026-12-31")).results().single()
        assertEquals("2026-12-31",dec.getString("slot"))
        val feb = read(range("2027-02-01","2027-02-28"))
        assertEquals("complete",feb.getString("coverage"))
        assertEquals(0,feb.getInt("count"))
    }

    @Test fun quotaOnlyShowsRealInWindowMarksAndDoesNotLeakRequestKeys() = scenario {
        val id = seed("WEEKLY|2026-12-01||||5")
        now = millis("2026-12-24T23:59")
        assertTrue(tasks.quota(id,"outside-window"))
        now = millis("2026-12-25T00:00")
        assertTrue(tasks.quota(id,"internal-one"))
        assertTrue(tasks.quota(id,"internal-two"))
        assertTrue(tasks.quota(id,"internal-undone"))
        assertTrue(tasks.quota(id,"internal-undone",undo=true))
        now = millis("2026-12-26T00:00")
        assertTrue(tasks.quota(id,"next-window"))
        val result = read(range())
        assertFalse(result.toString().contains("internal-"))
        val marks = result.results()
        assertEquals(2,marks.size)
        assertTrue(marks.all { it.getString("occurrence_type")=="quota" &&
            it.getBoolean("occurrence_completed") && !it.has("slot") && it.has("completed_at") })
    }

    @Test fun rangeMustBeExplicitBoundedAndUnambiguous() = scenario {
        seed()
        for (bad in listOf(query(),query("start" to date),query("end" to date),
            range(date,"2026-12-24"),range("2026-12-01","2027-01-01"),
            range(date,date,"section" to "已完成"),range(date,date,"section" to "今天"))) {
            assertTrue(read(bad).has("error"))
        }
        assertEquals("complete",read(range()).getString("coverage"))
    }

    @Test fun pagesCountOccurrencesRatherThanDistinctTasksAndBindWindow() = scenario {
        val id = seed(allDay)
        val start = "2026-12-01"
        val end = "2026-12-31"
        val summary = read(range(start,end))
        assertEquals("summary",summary.getString("coverage"))
        assertEquals(21,summary.getInt("count_at_least"))
        assertTrue(summary.results().isEmpty())
        val cursor = "result_handle" to summary.getString("result_handle")
        assertTrue(read(range(start,date,cursor)).has("error"))
        val first = read(range(start,end,cursor))
        val last = read(range(start,end,"result_handle" to first.getString("result_handle")))
        assertEquals("page",first.getString("coverage"))
        assertEquals("page",last.getString("coverage"))
        assertEquals(20,first.results().size)
        assertFalse(last.has("result_handle"))
        assertEquals(31,last.getInt("count"))
        val items = first.results()+last.results()
        assertTrue(items.all { it.getLong("id")==id })
        assertEquals((1..31).map { "2026-12-"+it.toString().padStart(2,'0') },items.map { it.getString("slot") })
    }

    @Test fun ordinaryQueriesKeepTheirTaskScopeAndOriginalDateField() = scenario {
        val id = seed()
        assertTrue(tasks.mark(id,"$date 08:00",true))
        val normal = timed(date=date)
        matches(call("query_tasks","start" to date,"end" to date),normal)
        matches(call("query_tasks","section" to "常规"),id)
        matches(call("query_tasks","date_field" to "completed","start" to date,"end" to date))
        assertEquals(2,read(range()).results().size)
    }

    @Test fun occurrenceReadDoesNotAuthorizeTaskWritesEvenWithGuessedVersion() = scenario {
        val id = seed()
        val version = taskList().single().updateTime
        val turn = input("查一下昨天早上练琴的打卡情况")
        val early = "$date 08:00"
        val command = call("complete_task","id" to id,"slot" to early,"expectedVersion" to version,
            "explicit" to true,"fieldOrigins" to origins(source(turn),"id","slot"))
        respond(turn,calls(range()),calls(command),say("没有更改待办。")) { n,history,_ ->
            when (n) {
                1 -> assertEquals(2,lastResult(history).getInt("count"))
                2 -> assertEquals("invalid_arguments",lastResult(history).getString("code"))
            }
        }
        assertTrue(rows(turn).isEmpty())
        assertNull(db.tasks().occurrence(id,early))
    }

    @Test fun rereadAfterAChangedMarkCannotMixTwoSnapshots() = scenario {
        val id = seed(allDay)
        val start = "2026-12-01"
        val end = "2026-12-31"
        assertTrue(tasks.mark(id,start,true))
        val summary = read(range(start,end))
        val first = read(range(start,end,"result_handle" to summary.getString("result_handle")))
        assertTrue(first.results().first().getBoolean("occurrence_completed"))
        assertTrue(tasks.mark(id,start,false))
        val stale = read(range(start,end,"result_handle" to first.getString("result_handle")))
        assertTrue(stale.has("error"))
        assertEquals("stale",stale.getString("coverage"))
        assertFalse(stale.has("count"))
    }
}
