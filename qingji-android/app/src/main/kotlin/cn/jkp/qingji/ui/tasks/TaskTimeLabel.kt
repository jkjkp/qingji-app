package cn.jkp.qingji.ui.tasks

import cn.jkp.qingji.data.task.TaskEntity
import cn.jkp.qingji.domain.task.RepeatRule
import cn.jkp.qingji.domain.task.formatTaskTimeLabel
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** 待办行渲染前的解析结果：排序与映射阶段复用同一份日期、重复规则与排序键。 */
internal data class ParsedTask(
    val task: TaskEntity,
    val start: LocalDate?,
    val startTime: LocalTime?,
    val due: LocalDate?,
    val dueTime: LocalTime?,
    val rule: RepeatRule?,
    val sortAt: LocalDateTime,
)

/** 行尾与逾期副行统一使用领域层的时间标签格式。 */
internal fun taskTimeLabel(
    section: String,
    start: LocalDate?,
    startTime: LocalTime?,
    due: LocalDate?,
    dueTime: LocalTime?,
    now: LocalDateTime,
): String = formatTaskTimeLabel(section, start, startTime, due, dueTime, now)
