package cn.jkp.qingji.data.task

import cn.jkp.qingji.domain.DeleteKind
import cn.jkp.qingji.domain.taskImpact
import cn.jkp.qingji.data.database.deletionStore
import cn.jkp.qingji.domain.time.TimeProvider
import cn.jkp.qingji.domain.time.SystemTimeProvider

import androidx.room.withTransaction
import cn.jkp.qingji.data.activity.ActivityAction
import cn.jkp.qingji.data.activity.ActivityRecorder
import cn.jkp.qingji.data.database.QingjiDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import cn.jkp.qingji.domain.task.TaskTimeSections
import cn.jkp.qingji.domain.task.TaskSchedule
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import cn.jkp.qingji.domain.activity.ActivityKind

class TaskRepository(private val db: QingjiDatabase, private val time: TimeProvider = SystemTimeProvider) {
    private val dao = db.tasks()
    private val activity = ActivityRecorder(db.activityEvents(), time)

    fun types() = dao.types().map { presetTypes + it }

    suspend fun saveType(id: Long?, rawName: String, rgb: Int): Long = db.withTransaction {
        val name = rawName.trim()
        require(name.isNotEmpty() && name != "无类型") { "请填写有效的类型名称" }
        require(rgb in 0..0xFFFFFF) { "颜色无效" }
        val duplicate = dao.typeByName(name)
        require(presetTypes.none { it.name == name } && (duplicate == null || duplicate.id == id)) { "类型名称已存在" }
        val now = time.nowMillis()
        if (id == null) dao.insertType(TaskType(name = name, rgb = rgb, created = now, updated = now))
        else {
            val old = requireNotNull(dao.type(id)) { "类型不存在" }
            check(dao.updateType(old.copy(name = name, rgb = rgb, updated = now)) == 1)
            id
        }
    }

    internal suspend fun calendar(
        first: LocalDate, dayCount: Int, types: List<TaskType>,
        tasks: List<TaskEntity>,
        marks: Map<Long, List<TaskCompletion>>,
    ): TaskWeek = withContext(Dispatchers.Default) { dao.buildCalendar(first, dayCount, types, tasks, marks) }

    suspend fun recentReminderPlans() = dao.recentReminderPlans()

    fun completions() = dao.completions()

    /** 按次查询只取同一快照中的现行重复规则和窗口内有效打卡。补勾按计划日，配额按实际打卡日。 */
    internal suspend fun occurrenceSnapshot(first: LocalDate, last: LocalDate, zone: ZoneId) = db.withTransaction {
        require(last.toEpochDay()-first.toEpochDay() in 0L..30L)
        val recurring = dao.findActive().filter { it.repeatRule!=null }.sortedBy { it.id }
        val marks = dao.windowMarks(first.toString(),"$last 23:59",
            first.atStartOfDay(zone).toInstant().toEpochMilli(),last.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
        recurring to marks.groupBy { it.taskId }
    }

    suspend fun quotaCount(id: Long, rule: cn.jkp.qingji.domain.task.RepeatRule, today: LocalDate,
                           zone: ZoneId = ZoneId.systemDefault()): Int =
        dao.quotaCount(id,rule.cycle(today).atStartOfDay(zone).toInstant().toEpochMilli(),
            rule.nextCycle(today).atStartOfDay(zone).toInstant().toEpochMilli())

    suspend fun quota(id: Long, command: String, undo: Boolean = false) = db.withTransaction {
        val task = dao.findById(id)?.takeUnless { it.isDeleted } ?: return@withTransaction false
        val raw = task.repeatRule ?: return@withTransaction false
        val rule = cn.jkp.qingji.domain.task.RepeatRule.decode(raw)
        val target = rule.quota ?: return@withTransaction false
        val key = "Q:$command"
        val old = dao.occurrence(id,key)
        if (undo && old != null && !old.undone) {
            dao.record(old.copy(undone=true))
            return@withTransaction true
        }
        val now = time.nowMillis()
        val date = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
        if (undo || old != null || date < rule.anchor || rule.end?.let { date > it } == true ||
            quotaCount(id,rule,date) >= target) return@withTransaction false
        dao.record(TaskCompletion(id,key,raw,now))
        true
    }

    suspend fun mark(id: Long, slot: String, checked: Boolean) = db.withTransaction {
        val task = dao.findById(id)?.takeUnless { it.isDeleted } ?: return@withTransaction false
        val raw = task.repeatRule ?: return@withTransaction false
        val rule = cn.jkp.qingji.domain.task.RepeatRule.decode(raw)
        require(slot in rule.slots(LocalDate.parse(slot.take(10))))
        val old = dao.occurrence(id,slot)
        if (checked && old?.undone != false) dao.record(TaskCompletion(id,slot,raw,time.nowMillis()))
        if (!checked && old != null) dao.record(old.copy(undone = true))
        true
    }

    fun observeTasks(): Flow<List<TaskEntity>> = dao.observeActive()

    /** 重复待办某个时刻是否已勾选完成；未出现记录视为未完成。 */
    suspend fun isOccurrenceMarked(id: Long, slot: String): Boolean =
        dao.occurrence(id, slot)?.undone == false

    /** 搜索结果点开时按 ID 重新读取；已删除的待办当作不存在。 */
    suspend fun findActive(id: Long): TaskEntity? = withContext(Dispatchers.IO) {
        dao.findById(id)?.takeIf { !it.isDeleted }
    }

    suspend fun create(title: String, note: String): Long = withContext(Dispatchers.IO) {
        val normalizedTitle = title.trim()
        require(normalizedTitle.isNotEmpty()) { "标题不能为空" }
        val now = time.nowMillis()
        db.withTransaction {
            val task = TaskEntity(title = normalizedTitle, note = note.trim().ifEmpty { null }, createTime = now, updateTime = now)
            dao.insert(task).also { activity.record(ActivityKind.TASK, ActivityAction.CREATE, it, task.snapshot()) }
        }
    }

    suspend fun save(id: Long?, details: TaskDetailsInput): Boolean = saveRecord(id,details) != null

    suspend fun saveRecord(id: Long?, details: TaskDetailsInput): Long? {
        val input = details.validated()
        val now = time.nowMillis()
        val note = input.note.ifEmpty { null }
        val startDate = input.startDate.ifEmpty { null }
        val startTime = input.startTime.ifEmpty { null }
        val dueDate = input.dueDate.ifEmpty { null }
        val dueTime = input.dueTime.ifEmpty { null }
        return db.withTransaction {
            val style = input.style
            val typeName = style?.typeId?.let { key ->
                requireNotNull(presetTypes.find { it.id == key } ?: dao.type(key)) { "类型不存在" }.name
            }
            if (id == null) {
                val task = TaskEntity(typeId = style?.typeId, tentative = style?.tentative ?: false, title = input.title, note = note, startDate = startDate, startTime = startTime, dueDate = dueDate, dueTime = dueTime, startReminder = input.startReminder, dueReminder = input.dueReminder, reminderPlan = input.reminderPlan, repeatRule = input.repeatRule, createTime = now, updateTime = now)
                dao.insert(task).also { activity.record(ActivityKind.TASK, ActivityAction.CREATE, it, task.snapshot(typeName = typeName)) }
            } else {
                val old = dao.findById(id)?.takeUnless { it.isDeleted } ?: return@withTransaction null
                val task = old.copy(typeId = if (style == null) old.typeId else style.typeId,
                    tentative = style?.tentative ?: old.tentative, title = input.title, note = note, startDate = startDate, startTime = startTime,
                    dueDate = dueDate, dueTime = dueTime, startReminder = input.startReminder,
                    dueReminder = input.dueReminder, reminderPlan = input.reminderPlan, repeatRule = input.repeatRule, completedTime = if (input.repeatRule == null) old.completedTime else null, updateTime = now)
                if (dao.update(task) != 1) return@withTransaction null
                activity.record(ActivityKind.TASK, ActivityAction.UPDATE, id, task.snapshot(old, typeName))
                id
            }
        }
    }

    suspend fun editText(id: Long, title: String, note: String): Boolean = withContext(Dispatchers.IO) {
        val normalizedTitle = title.trim()
        require(normalizedTitle.isNotEmpty()) { "标题不能为空" }
        db.withTransaction {
            val old = dao.findById(id) ?: return@withTransaction false
            (dao.editText(id, normalizedTitle, note.trim().ifEmpty { null }, time.nowMillis()) == 1)
                .also { updated ->
                    if (updated) activity.record(ActivityKind.TASK, ActivityAction.UPDATE, id,
                        old.copy(title = normalizedTitle, note = note.trim().ifEmpty { null }).snapshot(old))
                }
        }
    }

    suspend fun rename(id: Long, title: String): Boolean = withContext(Dispatchers.IO) {
        val normalizedTitle = title.trim()
        require(normalizedTitle.isNotEmpty()) { "标题不能为空" }
        db.withTransaction {
            val old = dao.findById(id) ?: return@withTransaction false
            (dao.rename(id, normalizedTitle, time.nowMillis()) == 1)
                .also { updated ->
                    if (updated) activity.record(ActivityKind.TASK, ActivityAction.UPDATE, id,
                        old.copy(title = normalizedTitle).snapshot(old))
                }
        }
    }

    suspend fun setCompleted(id: Long, completed: Boolean): Boolean = db.withTransaction {
        val now = time.nowMillis()
        dao.setCompleted(id, if (completed) now else null, now) == 1
    }

    /** 对话撤销已核对提交后的任务版本。完成时间属于原任务，修改时间属于本次撤销。 */
    internal fun restoreCompletionTime(id: Long, completedTime: Long?) {
        check(dao.setCompleted(id, completedTime, time.nowMillis()) == 1)
    }

    data class PostponeSnapshot(val id: Long, val before: TaskSchedule, val after: TaskSchedule)

    private fun TaskEntity.schedule() = TaskSchedule.parse(startDate, startTime, dueDate, dueTime)
    private fun TaskEntity.rescheduled(value: TaskSchedule, now: Long) = copy(
        startDate = value.startDate?.toString(), startTime = value.startTime?.toString(),
        dueDate = value.dueDate?.toString(), dueTime = value.dueTime?.toString(), updateTime = now,
    )

    private fun postpone(task: TaskEntity, date: LocalDate, at: LocalTime?, deadlineOnly: Boolean,
                         nowMillis: Long, clearTime: Boolean = false): PostponeSnapshot {
        val now = Instant.ofEpochMilli(nowMillis).atZone(ZoneId.systemDefault()).toLocalDateTime()
        val old = task.schedule()
        val next = old.postponed(date, at, deadlineOnly, now, clearTime)
        check(dao.update(task.rescheduled(next, nowMillis)) == 1)
        return PostponeSnapshot(task.id, old, next)
    }

    suspend fun postponeTask(id: Long, dueDate: String, dueTime: String? = null, deadlineOnly: Boolean = false,
                             expected: TaskSchedule? = null): PostponeSnapshot? = db.withTransaction {
        val task = dao.findById(id)?.takeUnless { it.isDeleted || it.completedTime != null || it.repeatRule != null }
            ?: return@withTransaction null
        require(expected == null || task.schedule() == expected) { "时间已变化，请重新选择" }
        val clearTime = dueTime != null && dueTime.isBlank()
        val parsedTime = dueTime?.trim()?.takeIf(String::isNotBlank)?.let(LocalTime::parse)
        postpone(task, LocalDate.parse(dueDate.trim()), parsedTime, deadlineOnly, time.nowMillis(), clearTime)
    }

    /** 对话已展示并确认的快照，调用方在同一事务中比对原记录。 */
    internal fun applySchedule(id: Long, schedule: TaskSchedule, reviewed: TaskDetailsInput? = null) {
        val task = checkNotNull(dao.findById(id))
        check(!task.isDeleted && task.completedTime == null && task.repeatRule == null)
        val moved = task.rescheduled(schedule, time.nowMillis())
        val saved = if (reviewed == null) moved else moved.copy(startReminder = reviewed.startReminder,
            dueReminder = reviewed.dueReminder, reminderPlan = reviewed.reminderPlan)
        check(dao.update(saved) == 1)
    }

    /** 仅还原仍匹配改期结果的记录，不覆盖随后编辑的时间或其他字段。 */
    suspend fun restorePostponed(snapshots: List<PostponeSnapshot>): Boolean = db.withTransaction {
        val now = time.nowMillis()
        val targets = snapshots.map { snap ->
            val task = dao.findById(snap.id)?.takeUnless { it.isDeleted || it.repeatRule != null ||
                it.completedTime != null || it.schedule() != snap.after } ?: return@withTransaction false
            task.rescheduled(snap.before, now)
        }
        targets.forEach { check(dao.update(it) == 1) }
        targets.isNotEmpty()
    }

    suspend fun postponeOverdueToTodayWithUndo(): List<PostponeSnapshot> = db.withTransaction {
        val millis = time.nowMillis()
        val now = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDateTime()
        dao.findActive().mapNotNull { task ->
            val old = task.schedule()
            if (task.repeatRule == null && task.completedTime == null &&
                TaskTimeSections.isOverdue(old.startDate, old.startTime, old.dueDate, old.dueTime, now))
                postpone(task, now.toLocalDate(), null, false, millis)
            else null
        }
    }

    suspend fun postponeOverdueToToday(): Int = postponeOverdueToTodayWithUndo().size

    internal val deletions by lazy {
        db.deletionStore(
            DeleteKind.Task, dao::forDeletion, TaskEntity::id, TaskEntity::title,
            impact = { rows -> taskImpact(rows.count { it.repeatRule != null }) },
            remove = { task, minimum ->
                val token = maxOf(minimum, time.nowMillis(), Math.addExact(task.updateTime, 1))
                check(dao.markDeleted(task.id, token) == 1)
                activity.record(ActivityKind.TASK, ActivityAction.DELETE, task.id, task.snapshot())
                token
            },
            restore = { id, token ->
                require(dao.findById(id)?.deleteTime == token) { "此删除已失效" }
                check(dao.restoreDeleted(id, maxOf(time.nowMillis(), token)) == 1)
                activity.undoDelete(ActivityKind.TASK, id)
            },
        )
    }

    suspend fun delete(id: Long): Boolean = withContext(Dispatchers.IO) {
        db.withTransaction {
            val old = dao.findById(id) ?: return@withTransaction false
            (dao.markDeleted(id, time.nowMillis()) == 1)
                .also { if (it) activity.record(ActivityKind.TASK, ActivityAction.DELETE, id, old.snapshot()) }
        }
    }

    suspend fun restore(id: Long): Boolean = withContext(Dispatchers.IO) {
        db.withTransaction {
            (dao.restoreDeleted(id, time.nowMillis()) == 1)
                .also { if (it) activity.undoDelete(ActivityKind.TASK, id) }
        }
    }
}
