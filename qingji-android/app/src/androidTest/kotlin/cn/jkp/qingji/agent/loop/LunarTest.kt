package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.tools.LunarTool
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.readTools
import cn.jkp.qingji.agent.tools.writeTools
import cn.jkp.qingji.data.calendar.CalendarLookup
import cn.jkp.qingji.data.search.SearchRepository
import cn.jkp.qingji.domain.task.RepeatRule
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class LunarTest : ConversationLoopFixture() {
    @Test fun publicHistoricalDate() = scenario {
        org.junit.Assume.assumeTrue(androidx.test.platform.app.InstrumentationRegistry.getArguments()
            .getString("publicLunar") == "true")
        val result = CalendarLookup().lookup(LocalDate.of(2025,7,25))
        assertEquals("闰六月初一", result.day.label)
        assertEquals("香港天文台", result.source)
    }

    @Test fun checkedRuleSurvivesPreviewConfirmationAndMarking() = scenario {
        val registry = ToolRegistry(readTools(tasks,ledger,SearchRepository(db),clock,zone,ideas) +
            writeTools() + LunarTool(CalendarLookup { error("反查不联网") }, clock))
        val turn = input("每年农历八月十五早上九点提醒我给家人打电话")
        var n = 0
        val model = Model { _,history,available ->
            when (++n) {
                1 -> {
                    assertTrue("lunar_calendar" in available.functionNames())
                    calls(call("lunar_calendar","month" to "8","days" to "15","repeat" to "year","times" to "09:00"))
                }
                2 -> {
                    val result = lastResult(history)
                    assertEquals("2027-09-15",result.getString("date"))
                    calls(task("给家人打电话","repeatRule" to result.getString("repeatRule"),"dueReminder" to true))
                }
                else -> error("unexpected response: ${lastResult(history)}")
            }
        }
        val end = TurnLoop(turns,registry,model,writes,clock).run(turn.conversationId, turn.id)
        assertTrue(end.detachedDraft)
        assertTrue(taskList().isEmpty())
        choose(rows(end))
        val item = taskList().single()
        val rule = RepeatRule.decode(requireNotNull(item.repeatRule))
        assertTrue(item.dueReminder)
        val day = LocalDate.of(2027,9,15)
        val slot = rule.slots(day).single()
        assertEquals("2027-09-15 09:00",slot)
        tasks.mark(item.id, slot, true)
        assertEquals(LocalDate.of(2028,10,3),rule.next(day,setOf(slot)))
    }
}
