package cn.jkp.qingji.data.activity

import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.domain.time.TimeProvider
import cn.jkp.qingji.domain.activity.heatmapRange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import java.time.ZoneId
import cn.jkp.qingji.domain.activity.ActivityKind

class ActivityRepository(
    db: QingjiDatabase,
    private val time: TimeProvider = SystemTimeProvider,
) {
    private val dao = db.activityEvents()

    /** 最近 12 个月每天的操作次数；`kinds` 为空时视为不统计任何类别。 */
    fun observeHeat(kinds: List<String> = ActivityKind.ALL): Flow<Map<LocalDate, Int>> {
        val today = java.time.Instant.ofEpochMilli(time.nowMillis()).atZone(ZoneId.systemDefault()).toLocalDate()
        val range = heatmapRange(today)
        return dao.observeDaily(range.start.toString(), kinds).map { rows ->
            rows.associate { LocalDate.parse(it.day) to it.count }
        }
    }

    /** 某天（本地日期）的操作流水，按时间倒序。 */
    fun observeDay(day: LocalDate, kinds: List<String>): Flow<DayActivity> =
        dao.observeDay(day.toString(), kinds).map { rows ->
            DayActivity(rows.firstOrNull()?.counts ?: DayCounts(0, 0, 0, 0), rows.map { row ->
                val event = row.event
                val snapshot = event.snapshot?.let(ActivitySnapshot::decode)
                    ?: row.fallbackTitle?.let {
                        ActivitySnapshot(it.excerpt(), amountFen = row.fallbackAmount,
                            labels = listOfNotNull(row.fallbackCategory))
                    }
                DayItem(event, snapshot, row.deleted == false && event.action != ActivityAction.DELETE)
            })
        }.flowOn(Dispatchers.Default)
}

data class DayActivity(val counts: DayCounts, val items: List<DayItem>)
data class DayItem(val event: ActivityEventEntity, val content: ActivitySnapshot?, val canOpen: Boolean)
