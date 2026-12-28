package cn.jkp.qingji.data.task

import cn.jkp.qingji.domain.task.RepeatRule
import java.time.LocalDate
import java.time.ZoneId

/**
 * 与 TaskDao.quotaCount 同口径的内存配额计数：
 * 只统计本周期 [cycle, nextCycle) 内未撤销、以 Q: 开头的完成记录，避免待办列表逐条查库。
 */
internal fun quotaCounts(
    rules: Map<Long, RepeatRule?>,
    completionsByTask: Map<Long, List<TaskCompletion>>,
    today: LocalDate,
    zone: ZoneId,
): Map<Long, Int> = buildMap {
    for ((taskId, rule) in rules) {
        if (rule?.quota == null) continue
        val start = rule.cycle(today).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = rule.nextCycle(today).atStartOfDay(zone).toInstant().toEpochMilli()
        val used = completionsByTask[taskId].orEmpty().count {
            !it.undone && it.slot.startsWith("Q:") && it.completedAt in start until end
        }
        put(taskId, used)
    }
}
