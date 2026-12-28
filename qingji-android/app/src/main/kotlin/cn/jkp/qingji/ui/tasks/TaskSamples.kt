package cn.jkp.qingji.ui.tasks

import cn.jkp.qingji.domain.task.ReminderPlan

// 固定设计快照，不承担真实日期归组、重复顺延或提醒规则。
// time 是行尾的简洁时刻（对齐原型 todo-final），fullTime 是详情面板的完整起止描述。
data class TaskSample(
    val id: Long,
    val title: String,
    val section: String,
    val time: String,
    val fullTime: String = "",
    val note: String = "",
    val repeat: String = "",
    val slots: List<String> = emptyList(),
    val checkedSlots: Set<String> = emptySet(),
    val done: Boolean = false,
    val schedule: cn.jkp.qingji.domain.task.TaskSchedule? = null,
    val startReminder: Boolean = false,
    val dueReminder: Boolean = false,
    val completedTime: Long? = null,
    val reminderPlan: String? = null,
) {
    // 只为可见行或详情解析，避免全量列表分组时反复解析每个提醒。
    internal fun reminders() = reminderPlan?.let(ReminderPlan::decode) ?: ReminderPlan.legacy(startReminder, dueReminder)
}

val taskSamples = listOf(
    TaskSample(1, "交季度总结初稿", "已逾期", "12/8 一", "截止 2026-12-08 18:00", "发给部门群前先过一遍数据。"),
    TaskSample(2, "记得喝水", "今天", "每天", "每天 08:00 / 13:00 / 20:00", "每次完成后，点选对应时刻。", "每天 · 3 个时刻", listOf("08:00", "13:00", "20:00"), setOf("08:00")),
    TaskSample(3, "整理轻记页面设计", "今天", "14:00", "截止 2026-12-09 14:00", "梳理待办首页，留出清楚的阅读层次。"),
    TaskSample(4, "给妈妈打电话", "明天", "21:00", "截止 2026-12-10 21:00"),
    TaskSample(5, "整理本周的读书笔记", "本周", "周六 20:00", "截止 2026-12-12 20:00"),
    TaskSample(6, "准备周一晨会材料", "下周", "周一 08:30", "截止 2026-12-14 08:30"),
    TaskSample(7, "续费云服务器", "更晚", "12/28", "截止 2026-12-28"),
    TaskSample(8, "计划一次短途旅行", "未安排", "", ""),
    TaskSample(9, "给绿植浇水", "今天", "08:30", "截止 2026-12-09 08:30", done = true),
)
