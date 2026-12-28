package cn.jkp.qingji.agent.tools

import cn.jkp.qingji.data.activity.ActivityRepository
import cn.jkp.qingji.data.idea.IdeaRepository
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.data.search.SearchRepository
import cn.jkp.qingji.data.task.TaskRepository
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.domain.time.TimeProvider
import java.time.ZoneId

fun readTools(
    tasks: TaskRepository,
    ledger: LedgerRepository,
    search: SearchRepository,
    time: TimeProvider = SystemTimeProvider,
    zone: ZoneId = ZoneId.systemDefault(),
    ideas: IdeaRepository? = null,
    activity: ActivityRepository? = null,
): List<Tool> = buildList {
    add(taskReadTool(tasks, time, zone))
    add(searchReadTool(search))
    add(ledgerReadTool(ledger, zone))
    if (ideas != null) add(ideaReadTool(ideas, zone))
    add(labelReadTool(ledger, ideas))
    add(overviewReadTool(tasks, ledger, ideas, activity, zone))
}
