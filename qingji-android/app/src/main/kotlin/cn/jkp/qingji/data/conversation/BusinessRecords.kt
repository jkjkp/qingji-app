package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.task.TaskDetailsInput
import cn.jkp.qingji.data.task.TaskCompletion
import cn.jkp.qingji.data.task.TaskRepository
import cn.jkp.qingji.domain.time.TimeProvider
import cn.jkp.qingji.domain.task.TaskSchedule
import cn.jkp.qingji.data.ledger.copyFx
import cn.jkp.qingji.data.ledger.prepareFx
import cn.jkp.qingji.data.ledger.resolveFx
import cn.jkp.qingji.data.ledger.DeletedEntry
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.data.idea.DeletedIdea
import cn.jkp.qingji.data.idea.IdeaInput
import cn.jkp.qingji.data.idea.IdeaRepository
import cn.jkp.qingji.domain.ledger.money
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.ReminderSpec
import cn.jkp.qingji.domain.task.reminderPlanForEditor
import cn.jkp.qingji.domain.interaction.taskReminders
import org.json.*
import java.time.*

/** 只在 Room 事务中使用。先绑定目标快照，再复用手动入口校验与保存。 */
internal class BusinessRecords(private val db: QingjiDatabase, private val time: TimeProvider) {
    val tasks = TaskRepository(db,time)
    val ledger = LedgerRepository(db,time)
    val ideas = IdeaRepository(db,time)

    suspend fun prepareFx(args: JSONObject, before: JSONObject?, fallback: Long) =
        ledger.exchangeRates.prepareFx(args,before,fallback)

    fun uniqueTaskTitle(snapshot: JSONObject) = db.tasks().countActiveTitle(snapshot.getString("title"))==1

    // 旧版类别与标签快照没有版本字段，不改变旧快照的比较与回放格式。
    fun targetVersion(kind: String, id: Long, snapshot: JSONObject): Long = when (kind) {
        "category" -> requireNotNull(db.ledgerCategories().find(id)?.takeUnless { it.isDeleted }).updateTime
        "tag" -> requireNotNull(db.ideaTags().find(id)?.takeUnless { it.isDeleted }).updateTime
        else -> snapshot.getLong("version")
    }

    fun snapshot(kind: String, id: Long): JSONObject {
        val data = JSONObject()
        when(kind) {
            "task" -> with(requireNotNull(db.tasks().findById(id)?.takeUnless { it.isDeleted })) {
                data.put("title",title).put("note",note.orEmpty()).put("startDate",startDate.orEmpty()).put("startTime",startTime.orEmpty())
                    .put("dueDate",dueDate.orEmpty()).put("dueTime",dueTime.orEmpty()).put("startReminder",startReminder)
                    .put("dueReminder",dueReminder).put("repeatRule",repeatRule.orEmpty()).put("version",updateTime).put("completed",completedTime)
                reminderPlan?.let { data.put("reminderPlan",it) }
            }
            "entry" -> with(requireNotNull(db.ledger().find(id)?.takeUnless { it.isDeleted })) {
                data.put("amount",money(amountFen)).put("type",entryType).put("refund",isRefund).put("note",note.orEmpty())
                    .put("category",requireNotNull(db.ledgerCategories().find(categoryId)).name).put("timestamp",occurredTime).put("version",updateTime)
                if (title != null) data.put("title", title)
                fxSnapshot?.let { data.copyFx(cn.jkp.qingji.domain.ledger.ForeignMoney.decode(it).verify(amountFen)) }
            }
            "idea" -> with(requireNotNull(db.ideas().find(id)?.takeUnless { it.isDeleted })) {
                data.put("content",content).put("timestamp",occurredTime).put("version",updateTime)
                    .put("tagIds",JSONArray(db.ideaTags().assignments(id).map { it.tagId }))
                // 无标题时延续旧字段集合，避免升级前的待确认或可撤销快照因多出字段无法匹配。
                if (title != null) data.put("title", title)
            }
            "category" -> with(requireNotNull(db.ledgerCategories().find(id)?.takeUnless { it.isDeleted }) { "记录已变化，请取消后重试" }) {
                data.put("name", name)
            }
            "tag" -> with(requireNotNull(db.ideaTags().find(id)?.takeUnless { it.isDeleted }) { "记录已变化，请取消后重试" }) {
                data.put("name", name)
            }
            else -> error("记录类型无效")
        }
        return data
    }

    fun task(a: JSONObject): TaskDetailsInput {
        val startDate = a.optString("startDate")
        val dueDate = a.optString("dueDate")
        val repeatRule = a.optString("repeatRule").ifBlank { null }
        val startReminder = if (a.has("startReminder")) a.optBoolean("startReminder") else startDate.isNotBlank()
        val dueReminder = if (a.has("dueReminder")) a.optBoolean("dueReminder") else (dueDate.isNotBlank() || repeatRule != null)
        return TaskDetailsInput(
            a.getString("title"), a.optString("note"), startDate,
            a.optString("startTime"), dueDate, a.optString("dueTime"),
            startReminder, dueReminder, repeatRule, reminderPlan = a.opt("reminderPlan") as? String,
        ).validated()
    }

    private fun schedule(data: JSONObject) = TaskSchedule.parse(data.optString("startDate"), data.optString("startTime"),
        data.optString("dueDate"), data.optString("dueTime"))

    private fun now() = Instant.ofEpochMilli(time.nowMillis()).atZone(ZoneId.systemDefault()).toLocalDateTime()

    fun planPostpone(before: JSONObject, args: JSONObject): JSONObject {
        require(before.optString("repeatRule").isBlank() && !before.has("completed"))
        val next = schedule(before).postponed(LocalDate.parse(args.getString("postponeTo")),
            args.optString("postponeTime").takeIf(String::isNotBlank)?.let(LocalTime::parse), false, now())
        return JSONObject(before.toString()).put("startDate", next.startDate?.toString().orEmpty())
            .put("startTime", next.startTime?.toString().orEmpty()).put("dueDate", next.dueDate?.toString().orEmpty())
            .put("dueTime", next.dueTime?.toString().orEmpty())
    }

    fun applySchedule(id: Long, data: JSONObject, reviewed: Boolean) {
        // 只读当前操作的冻结快照。首次设定起止时的默认提醒在提案阶段就已确定。
        tasks.applySchedule(id, schedule(data), if (reviewed) task(data) else null)
    }

    /** 重复打卡独立于任务表，任务版本无法证明这一时刻仍是同一次打卡。 */
    suspend fun occurrence(id: Long, slot: String): OccurrenceProof {
        val row = db.tasks().storedOccurrence(id,slot)
        return OccurrenceProof(id,slot,row?.let {
            OccurrenceProof.Mark(it.value.rule,it.value.completedAt,it.value.undone,it.generation)
        })
    }

    /** 调用方已在同一事务内验证任务快照。旧回执没有单次凭证时仅允许撤销仍匹配的旧状态。 */
    suspend fun restoreOccurrence(
        id: Long, slot: String, undone: Boolean, prior: OccurrenceProof?, saved: OccurrenceProof?, createdAt: Long,
    ) {
        val current = occurrence(id,slot)
        val active = checkNotNull(current.mark) { "打卡已变化，不能撤销" }
        check(active.undone==undone) { "打卡已变化，不能撤销" }
        if (saved!=null || prior!=null) {
            check(current==saved && prior!=null) { "打卡已变化，不能撤销" }
            check(prior.taskId==id && prior.slot==slot && prior.marked==undone)
        } else {
            // 旧版取消打卡保留原完成时刻。若不能证明打卡早于本操作，不得撤销可能属于他次的打卡。
            check(undone && active.completedAt<createdAt) { "无法核实原打卡记录，不能撤销" }
        }
        val source = prior?.mark ?: active
        db.tasks().record(TaskCompletion(id,slot,source.rule,source.completedAt,!undone))
    }

    /** 编辑时旧空日期的 false 只是无端点。首次指定端点才默认开启，显式选择和已有开关优先。 */
    private fun prepareReminders(data: JSONObject, before: JSONObject, changed: Set<String>) {
        for (role in listOf("start", "due")) {
            val date = role + "Date"
            val time = role + "Time"
            val reminder = role + "Reminder"
            fun scheduled(row: JSONObject) = row.optString(date).isNotBlank() ||
                (role == "due" && row.optString("repeatRule").isNotBlank())
            if (date in changed && data.optString(date).isBlank() && time !in changed)
                data.remove(time)
            if (reminder !in changed && scheduled(before) != scheduled(data))
                data.put(reminder, scheduled(data))
        }
    }

    /** 只在生成或改动卡片时读取默认值。执行、恢复、撤销都直接复用已审阅的快照。 */
    private suspend fun normalizePlan(data: JSONObject, before: JSONObject?, changed: Set<String>) {
        val selected = "reminderPlan" in changed
        val scheduled = listOf("start","due")
        fun JSONObject.hasEdge(edge: String) = optString(edge+"Date").isNotBlank() ||
            (edge=="due" && optString("repeatRule").isNotBlank())
        val start = data.hasEdge("start")
        val due = data.hasEdge("due")
        val oldStart = before?.hasEdge("start")==true
        val oldDue = before?.hasEdge("due")==true
        val defaults = if (!selected && (start && !oldStart || due && !oldDue)) db.defaultReminderPlan() else null
        if (defaults==null && !data.has("reminderPlan")) return
        var plan = if (selected) {
            val replacement = data.optString("reminderPlan").takeIf(String::isNotEmpty)
                ?.let { ReminderPlan.decode(it) } ?: ReminderPlan()
            require(replacement.forSchedule(start,due).items.size == replacement.items.size) {
                "提醒没有对应的开始或截止时间。"
            }
            val prior = before?.taskReminders()?.items.orEmpty()
            val now = now()
            require(replacement.items.none { next -> next.anchor=="fixed" &&
                prior.none { it.at==next.at } && LocalDateTime.parse(next.at)<=now }) { "提醒时间已经过了。" }
            replacement
        } else reminderPlanForEditor(before?.taskReminders(),oldStart,oldDue,start,due,
            defaults ?: ReminderPlan.legacy(true,true),
            before?.takeIf { it.has("reminderPlan") }?.taskReminders()?.takeIf { it.items.isEmpty() })
        if (!selected) for (edge in scheduled) {
            val key = edge+"Reminder"
            if (key !in changed) continue
            val points = if (!data.optBoolean(key)) plan.items.filterNot { it.anchor == edge }
                else if (plan.items.any { it.anchor==edge && it.minutes==0 }) plan.items else plan.items + ReminderSpec(edge)
            plan = if (points.isEmpty()) ReminderPlan() else plan.copy(items=points)
        }
        data.put("reminderPlan",plan.encode()).put("startReminder",plan.startReminder).put("dueReminder",plan.dueReminder)
    }

    suspend fun normalize(kind: String, data: JSONObject, before: JSONObject? = null, changed: Set<String> = emptySet()) {
        if (kind == "task") {
            if (before != null && changed.isNotEmpty()) prepareReminders(data, before, changed)
            if (changed.isNotEmpty()) normalizePlan(data,before,changed)
            val normalized = task(data)
            if (!data.has("startReminder") && normalized.startReminder) data.put("startReminder", true)
            if (!data.has("dueReminder") && normalized.dueReminder) data.put("dueReminder", true)
        }
        if (kind == "entry") {
            require(db.ledgerCategories().findName(data.getString("category"))?.isDeleted == false) { "请选择已有类别" }
            require(!data.optBoolean("refund") || data.getString("type") == "income")
        }
        if (kind == "category" || kind == "tag") data.put("name", labelName(kind, data.getString("name")))
        if (kind == "idea" && data.has("title")) data.put("title", data.optString("title").trim())
        if (kind != "task" && kind != "category" && kind != "tag") {
            if (data.has("occurred")) data.put("timestamp",LocalDateTime.parse(data.getString("occurred")).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
            if (!data.has("timestamp")) data.put("timestamp",time.nowMillis())
            if (kind == "entry") ledger.exchangeRates.resolveFx(data,before,changed)
        }
    }

    suspend fun save(kind: String, id: Long?, a: JSONObject): Long = when(kind) {
        "task" -> checkNotNull(tasks.saveRecord(id,task(a)))
        "entry" -> ledger.save(id, LedgerInput(a.getString("type"),a.optBoolean("refund"),a.getString("amount"),
            requireNotNull(db.ledgerCategories().findName(a.getString("category"))).id,a.optString("note"),a.getLong("timestamp"),a.optString("title"),
            cn.jkp.qingji.domain.ledger.ForeignMoney.from(a)?.json()?.toString()))
        "idea" -> {
            val ids = a.optJSONArray("tagIds") ?: JSONArray()
            ideas.save(id,IdeaInput(a.getString("content"),a.getLong("timestamp"),
                if (a.has("tags")) emptySet() else (0 until ids.length()).map { ids.getLong(it) }.toSet(),
                a.optString("tags").split(',').map { it.trim() }.filter { it.isNotEmpty() },
                title = a.optString("title")))
        }
        "category" -> if (id == null) ledger.addCategory(a.getString("name")) else ledger.renameCategory(id, a.getString("name"))
        "tag" -> if (id == null) ideas.addTag(a.getString("name")) else ideas.renameTag(id, a.getString("name"))
        else -> error("记录类型无效")
    }

    suspend fun delete(kind: String,id: Long): Long = when(kind) {
        "entry" -> ledger.delete(id).token
        "idea" -> ideas.delete(id).token
        "category" -> ledger.deleteCategory(id)
        "tag" -> ideas.deleteTag(id)
        else -> { check(tasks.delete(id)); checkNotNull(db.tasks().findById(id)?.deleteTime) }
    }

    suspend fun labelUsage(kind: String, id: Long): Int =
        if (kind == "category") ledger.categoryUsage(id) else ideas.tagUsage(id)

    suspend fun restore(kind: String, id: Long, token: Long) = when (kind) {
        "entry" -> ledger.restore(DeletedEntry(id, token))
        "idea" -> ideas.restore(DeletedIdea(id, token))
        "category" -> ledger.restoreCategory(id, token)
        "tag" -> ideas.restoreTag(id, token)
        else -> {
            check(db.tasks().findById(id)?.deleteTime == token)
            check(tasks.restore(id))
        }
    }

    /** 类别与标签的名称规范化：类别去首尾空白，标签复用想法标签规则。 */
    fun labelName(kind: String, raw: String): String = when (kind) {
        "category" -> raw.trim().also { require(it.isNotEmpty()) { "类别名称不能为空" } }
        "tag" -> cn.jkp.qingji.domain.idea.normalizeTagName(raw)
        else -> error("标签类型无效")
    }

    fun activeLabelId(kind: String, raw: String): Long {
        val name = labelName(kind, raw)
        return when (kind) {
            "category" -> requireNotNull(db.ledgerCategories().findName(name)?.takeIf { !it.isDeleted }) { "类别不存在" }.id
            else -> requireNotNull(db.ideaTags().findName(name)?.takeIf { !it.isDeleted }) { "标签不存在" }.id
        }
    }

    /** 新增时同名有效项已存在即拒绝；同名隐藏项允许，走恢复原项路径。 */
    fun activeLabelExists(kind: String, name: String): Boolean = when (kind) {
        "category" -> db.ledgerCategories().byName(name).any { !it.isDeleted }
        else -> db.ideaTags().byName(name).any { !it.isDeleted }
    }

    /** 改名不得与其他项重名（有效或已隐藏都算），不自动合并。 */
    fun labelNameTaken(kind: String, name: String, exceptId: Long): Boolean = when (kind) {
        "category" -> db.ledgerCategories().byName(name).any { it.id != exceptId }
        else -> db.ideaTags().byName(name).any { it.id != exceptId }
    }
}
