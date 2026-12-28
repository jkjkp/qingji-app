package cn.jkp.qingji.data.activity

import cn.jkp.qingji.domain.time.TimeProvider
import java.time.Instant
import java.time.ZoneId

/** 在业务写入的同一事务内调用；只记录已成功的增删改。 */
class ActivityRecorder(
    private val dao: ActivityEventDao,
    private val time: TimeProvider,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) {
    fun record(kind: String, action: String, entityId: Long, snapshot: ActivitySnapshot) {
        val now = time.nowMillis()
        val day = Instant.ofEpochMilli(now).atZone(zone()).toLocalDate().toString()
        dao.insert(ActivityEventEntity(kind = kind, action = action, entityId = entityId, localDate = day, occurredTime = now,
            snapshot = snapshot.encode()))
    }

    fun undoDelete(kind: String, entityId: Long) {
        dao.removeLatestDelete(kind, entityId)
    }
}
