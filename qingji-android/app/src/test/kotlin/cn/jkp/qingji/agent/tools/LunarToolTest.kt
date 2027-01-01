package cn.jkp.qingji.agent.tools

import cn.jkp.qingji.data.calendar.CalendarLookup
import cn.jkp.qingji.domain.task.RepeatRule
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LunarToolTest {
    @Test fun checksHkoCacheAndFallsBackOffline() = runBlocking {
        var hits = 0
        val tool = LunarTool(CalendarLookup { day ->
            hits++
            when (day.toString()) {
                "2025-07-25" -> """{"LunarDate":"閏六月初一"}"""
                "2026-09-25" -> "bad"
                "2027-09-15" -> """{"LunarDate":"八月十六"}"""
                else -> throw IOException("offline")
            }
        })
        suspend fun read(d: String) = tool.execute(JSONObject().put("date", d))
        repeat(2) {
            val result = read("2025-07-25")
            assertEquals("闰六月初一", result.getString("lunar"))
            assertEquals("香港天文台", result.getString("source"))
        }
        assertEquals(1, hits)
        assertEquals("本地历表", read("2026-09-25").getString("source"))
        assertEquals("除夕", read("2026-02-16").getString("festival"))
        assertTrue(read("2027-09-15").has("error"))
    }

    @Test fun reverseAndRuleAreOffline() = runBlocking {
        val tool = LunarTool(CalendarLookup { error("不应联网") })
        val args = JSONObject().put("month","8").put("days","15")
        assertEquals("2027-09-15", tool.execute(args.put("year","2027")).getString("date"))
        args.remove("year")
        val result = tool.execute(args.put("date","2026-01-01").put("repeat","year").put("times","09:00"))
        val rule = RepeatRule.decode(result.getString("repeatRule"))
        assertEquals(listOf("2027-09-15 09:00"), rule.slots(LocalDate.parse("2027-09-15")))
        assertTrue(tool.execute(args.put("days","31")).has("error"))
    }
}
