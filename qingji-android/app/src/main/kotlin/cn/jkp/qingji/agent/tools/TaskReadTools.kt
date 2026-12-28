package cn.jkp.qingji.agent.tools

import cn.jkp.qingji.data.task.TaskRepository
import cn.jkp.qingji.domain.task.RepeatRule
import cn.jkp.qingji.domain.task.TaskTimeSections
import cn.jkp.qingji.domain.time.TimeProvider
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.Base64

internal fun taskReadTool(tasks: TaskRepository, time: TimeProvider, zone: ZoneId): Tool =
object : ReadTool(
    "query_tasks",
    "查待办。按 keyword、section（常规、今天、明天、本周、下周、更晚、未安排、已逾期、已完成）或日期范围 start/end（YYYY-MM-DD，含首尾）与 date_field（due/start/completed）筛选整项。" +
        "仅查重复打卡时用 date_field=occurrence，必传 start 和 end，最多 31 天，不能混用 section。按当前计划时刻逐次列出，配额只列实际打卡，不提供整项写入版本。翻页保留原条件并传 result_handle。综合复盘请用 query_overview。",
    listOf("keyword", "section", "start", "end", "date_field"),
) {
    override fun validate(args: JSONObject) {
        super.validate(if (args.optString("date_field")=="occurrence") pageArgs(args) else args)
        require(!args.has("section") || args.getString("section") in TaskTimeSections.order + listOf("已逾期", "已完成"))
        val (first,last) = optionalWindow(args)
        if (args.optString("date_field")=="occurrence") {
            require(!args.has("section") && first!=null && last!=null && last.toEpochDay()-first.toEpochDay()<31)
        } else require(!args.has("date_field") || args.getString("date_field") in listOf("due", "start", "completed"))
    }

    override suspend fun execute(args: JSONObject): JSONObject {
        val now = LocalDateTime.ofInstant(Instant.ofEpochMilli(time.nowMillis()), zone)
        val keyword = args.optString("keyword")
        val (start, end) = optionalWindow(args)
        val dateField = args.optString("date_field").ifBlank {
            if (args.optString("section") == "已完成") "completed" else "due"
        }
        if (dateField=="occurrence")
            return occurrences(args,requireNotNull(start),requireNotNull(end),keyword)
        val rows = tasks.observeTasks().first().asSequence().filter {
            it.title.contains(keyword, true) || it.note.orEmpty().contains(keyword, true)
        }.mapNotNull { task ->
            val section = if (task.completedTime != null) "已完成" else if (task.repeatRule != null) "常规" else TaskTimeSections.section(
                task.startDate?.let(LocalDate::parse), task.startTime?.let(LocalTime::parse),
                task.dueDate?.let(LocalDate::parse), task.dueTime?.let(LocalTime::parse), now,
            )
            if (args.has("section") && section != args.getString("section")) return@mapNotNull null
            val completedDate = task.completedTime?.let { epochDate(it, zone) }
            if (start != null || end != null) {
                val target = when (dateField) {
                    "completed" -> completedDate
                    "start" -> task.startDate?.let(LocalDate::parse)
                    else -> task.dueDate?.let(LocalDate::parse)
                } ?: return@mapNotNull null
                if (start != null && target.isBefore(start)) return@mapNotNull null
                if (end != null && target.isAfter(end)) return@mapNotNull null
            }
            row("TODO", task.id, task.title).put("version",task.updateTime).put("note",task.note)
                .put("section", section)
                .put("completed", task.completedTime != null)
                .put("start_reminder", task.startReminder)
                .put("due_reminder", task.dueReminder)
                .put("overdue", section == "已逾期")
                .apply {
                    task.reminderPlan?.let { put("reminderPlan", JSONObject(it)) }
                    task.startTime?.let { put("start_time", it) }
                    task.startDate?.let { put("start_date", it) }
                    task.dueDate?.let { put("due", it) }
                    task.dueTime?.let { put("time", it) }
                    completedDate?.let { put("completed_date", it.toString()) }
                    task.repeatRule?.let { put("repeat", it) }
                }
        }.drop(offset(args)).take(LIMIT + 1).toList()
        return page(args, rows)
    }

    /** 公用分页器验证原查询条件及偏移，打卡分页另外绑定读取时的真实记录。 */
    private fun pageArgs(args: JSONObject) = if (!args.has(HANDLE)) args else
        JSONObject(args.toString()).put(HANDLE,requireNotNull(args.opt(HANDLE) as? String).substringBefore('#'))

    private suspend fun occurrences(args: JSONObject, first: LocalDate, last: LocalDate, keyword: String): JSONObject {
        val (recurring,byTask) = tasks.occurrenceSnapshot(first,last,zone)
        val selected = recurring.filter { it.title.contains(keyword,true) || it.note.orEmpty().contains(keyword,true) }
        val digest = MessageDigest.getInstance("SHA-256")
        fun add(vararg values: Any?) = digest.update(JSONArray(values.toList()).toString().toByteArray())
        add(first.toString(),last.toString(),keyword,zone.id)
        for (task in selected) {
            add(task.id,task.title,task.repeatRule)
            byTask[task.id]?.forEach { add(it.slot,it.completedAt) }
        }
        val snapshot = Base64.getUrlEncoder().withoutPadding().encodeToString(digest.digest())
        val cursor = pageArgs(args)
        fun stale() = JSONObject().put("coverage","stale").put("error","打卡列表已变化，请从头查询。")
        if (args.has(HANDLE) && args.getString(HANDLE)!=cursor.getString(HANDLE)+"#"+snapshot) return stale()
        val rows = sequence {
            for (task in selected) {
                val rule = RepeatRule.decode(requireNotNull(task.repeatRule))
                val marks = byTask[task.id].orEmpty()
                // 与整项 TODO 分离。打卡行不提供 version，也不签发编辑、删除或完成整项的读取依据。
                fun item(slot: String?, at: Long?) = row("TASK_OCCURRENCE",task.id,task.title)
                    .put("occurrence_type",if (slot==null) "quota" else "scheduled").put("slot",slot)
                    .put("occurrence_completed",at!=null)
                    .put("completed_at",at?.let { Instant.ofEpochMilli(it).atZone(zone).toOffsetDateTime().toString() })
                if (rule.quota!=null) {
                    for (mark in marks) if (mark.slot.startsWith("Q:")) yield(item(null,mark.completedAt))
                } else {
                    val done = marks.associateBy { it.slot }
                    var day = first
                    while (day<=last) {
                        for (slot in rule.slots(day)) yield(item(slot,done[slot]?.completedAt))
                        day = day.plusDays(1)
                    }
                }
            }
        }.drop(offset(cursor)).take(LIMIT+1).toList()
        if (rows.isEmpty() && offset(cursor)>0) return stale()
        return page(cursor,rows).apply {
            if (has(HANDLE)) put(HANDLE,getString(HANDLE)+"#"+snapshot)
        }.put("date_field","occurrence").put("query",JSONObject(args.toString()).apply { remove(HANDLE) })
            .put("scope","按次统计，不代表整项完成。按现行规则的计划日列出每次状态，配额只列区间内实际打卡。")
    }
}
