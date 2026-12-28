package cn.jkp.qingji.data.task

import cn.jkp.qingji.domain.task.PeriodKind
import cn.jkp.qingji.domain.task.RepeatRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class TaskQuotaTest {
    @Test
    fun countsOnlyActiveQuotaCompletionsInsideCycleBounds() {
        val zone = ZoneId.of("Asia/Shanghai")
        val today = LocalDate.of(2026, 12, 15) // 周二，所在周从 12-14 周一开始
        val rule = RepeatRule(PeriodKind.WEEKLY, LocalDate.of(2026, 12, 1), quota = 2)
        val start = rule.cycle(today).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = rule.nextCycle(today).atStartOfDay(zone).toInstant().toEpochMilli()
        val tasks = listOf(
            TaskEntity(id = 1, title = "配额待办", repeatRule = rule.encode(), createTime = 0, updateTime = 0),
            TaskEntity(id = 2, title = "非配额重复", repeatRule = RepeatRule(PeriodKind.WEEKLY, LocalDate.of(2026, 12, 1)).encode(), createTime = 0, updateTime = 0),
            TaskEntity(id = 3, title = "普通待办", createTime = 0, updateTime = 0),
        )
        val rules = tasks.associate { it.id to it.repeatRule?.let(RepeatRule::decode) }
        val completions = mapOf(
            1L to listOf(
                TaskCompletion(1, "Q:before", rule.encode(), start - 1),
                TaskCompletion(1, "Q:atStart", rule.encode(), start),
                TaskCompletion(1, "Q:atEndMinusOne", rule.encode(), end - 1),
                TaskCompletion(1, "Q:atEnd", rule.encode(), end),
                TaskCompletion(1, "Q:undone", rule.encode(), start + 10, undone = true),
                TaskCompletion(1, "2026-12-14 10:00", rule.encode(), start + 20),
            ),
        )
        assertEquals(mapOf(1L to 2), quotaCounts(rules, completions, today, zone))
    }

    @Test
    fun ignoresNonQuotaRulesAndMissingCompletions() {
        val zone = ZoneId.of("Asia/Shanghai")
        val today = LocalDate.of(2026, 12, 15)
        val quota = RepeatRule(PeriodKind.MONTHLY, LocalDate.of(2026, 12, 1), quota = 1)
        val rules = mapOf(5L to quota, 6L to null)
        assertEquals(mapOf(5L to 0), quotaCounts(rules, emptyMap(), today, zone))
        val counts = quotaCounts(rules, mapOf(5L to listOf(TaskCompletion(5, "Q:a", quota.encode(), today.atStartOfDay(zone).toInstant().toEpochMilli()))), today, zone)
        assertEquals(1, counts[5L])
        assertFalse(counts.containsKey(6L))
    }
}
