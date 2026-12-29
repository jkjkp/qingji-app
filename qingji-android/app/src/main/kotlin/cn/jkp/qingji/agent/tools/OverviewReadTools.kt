package cn.jkp.qingji.agent.tools

import cn.jkp.qingji.data.activity.ActivityRepository
import cn.jkp.qingji.data.idea.IdeaRepository
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.data.task.TaskRepository
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

internal fun overviewReadTool(
    tasks: TaskRepository,
    ledger: LedgerRepository,
    ideas: IdeaRepository?,
    activity: ActivityRepository?,
    zone: ZoneId,
): Tool =
object : ReadTool(
    "query_overview",
    "跨待办、账单与想法的周期综合复盘。用于回答“今天做了什么”“本周/本月干了哪些事儿”“最近总结”等综合回顾问题；一次返回区间内已完成待办、到期未完成待办、收支结余与支出明细、记录的想法及活跃天数。只查单一类别（纯查账或纯查待办）时不要使用。",
    listOf("start", "end"),
    listOf("start", "end"),
) {
    override fun validate(args: JSONObject) {
        super.validate(args)
        dateWindow(args, zone)
    }

    override suspend fun execute(args: JSONObject): JSONObject {
        val startDate = parseDate(args.getString("start"))
        val endDate = parseDate(args.getString("end"))
        val (startMs, endMs) = dateWindow(args, zone)
        val allTasks = tasks.observeTasks().first()
        val completions = tasks.completions().first()
            .filter { !it.undone && it.completedAt in startMs until endMs }
        val completedRepeatIds = completions.map { it.taskId }.toSet()

        val completedTasks = allTasks.filter { task ->
            val singleDone = task.completedTime?.let { it in startMs until endMs } == true
            singleDone || task.id in completedRepeatIds
        }.map { task ->
            val doneDate = task.completedTime?.takeIf { it in startMs until endMs }?.let { epochDate(it, zone) }
                ?: completions.filter { it.taskId == task.id }.maxOfOrNull { it.completedAt }?.let { epochDate(it, zone) }
            row("TODO", task.id, task.title)
                .put("completed_date", doneDate?.toString().orEmpty())
                .apply { task.dueDate?.let { put("due", it) } }
        }

        val upcomingTasks = allTasks.filter { task ->
            task.completedTime == null && task.dueDate?.let {
                val d = LocalDate.parse(it)
                !d.isBefore(startDate) && !d.isAfter(endDate)
            } == true
        }.map { task ->
            row("TODO", task.id, task.title)
                .put("due", task.dueDate)
                .apply { task.dueTime?.let { put("time", it) } }
        }

        val read = requireNotNull(ledger.read(cn.jkp.qingji.data.ledger.LedgerQuery(
            startMs to endMs,mode="overview"),null,LIMIT))
        val totals = read.totals
        val ledgerItems = read.items.map { (entry,category) ->
            ledgerRow(entry.id,entry.title,entry.note,category)
                .put("amount_fen",entry.amountFen).put("type",entry.entryType)
                .put("occurred_date",epochDate(entry.occurredTime,zone).toString())
        }
        val ledgerObj = JSONObject()
            .put("expense_fen", totals.expense).put("income_fen", totals.income)
            .put("net_fen", totals.income-totals.expense).put("count", totals.count)
            .put("coverage",if (read.next==null) "complete" else "page")
            .put("version",read.version).put("items", JSONArray(ledgerItems))

        val ideaItems = ideas?.observeIdeas()?.first().orEmpty().filter {
            it.idea.occurredTime in startMs until endMs
        }.map { item ->
            row("IDEA", item.idea.id, item.idea.title ?: item.idea.content.take(40))
                .put("content", item.idea.content)
                .apply { item.idea.title?.let { put("title", it) } }
                .put("occurred_date", epochDate(item.idea.occurredTime, zone).toString())
                .put("tags", JSONArray(item.tags.map { it.name }))
        }

        val activeDays = activity?.observeHeat()?.first()?.entries?.count { (day, count) ->
            count > 0 && !day.isBefore(startDate) && !day.isAfter(endDate)
        } ?: 0

        return JSONObject()
            .put("overview", true)
            .put("coverage",if (read.next!=null || listOf(completedTasks,upcomingTasks,ideaItems).any { it.size>LIMIT })
                "summary" else "complete")
            .put("start", startDate.toString())
            .put("end", endDate.toString())
            .put("completed_task_count", completedTasks.size)
            .put("completed_tasks", JSONArray(completedTasks.take(LIMIT)))
            .put("upcoming_task_count", upcomingTasks.size)
            .put("upcoming_tasks", JSONArray(upcomingTasks.take(LIMIT)))
            .put("ledger", ledgerObj)
            .put("idea_count", ideaItems.size)
            .put("ideas", JSONArray(ideaItems.take(LIMIT)))
            .put("active_days", activeDays)
    }
}
