package cn.jkp.qingji.reminder

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import java.time.Instant
import java.time.ZoneId

/** 独立于任务日期的投递进度。-1 沿用旧值，表示已通知且没有下一次闹钟。 */
internal data class DeliveryState(
    val fire: Long,
    val repeatsSent: Int = 0,
    val automatic: Boolean = false,
) {
    fun snooze(at: Long) = copy(fire = at, automatic = false)

    fun stop() = copy(fire = -1L, automatic = false)

    fun afterPosting(alert: Alert, now: Long): DeliveryState {
        val sent = repeatsSent + if (automatic) 1 else 0
        // 即使延迟了几个间隔也只发一次，以实际投递时刻为基准继续。
        return if (alert.intervalMinutes > 0 && sent < alert.maxRepeats) {
            DeliveryState(now + alert.intervalMinutes * 60_000L, sent, true)
        } else DeliveryState(-1L, sent)
    }

    fun allowed(alert: Alert): Boolean =
        !automatic || (alert.intervalMinutes > 0 && repeatsSent < alert.maxRepeats)
}

internal data class PendingDelivery(val alert: Alert, val state: DeliveryState)

internal data class DeliveryGroup(val primary: PendingDelivery, val others: List<PendingDelivery>) {
    val fire = minOf(primary.state.fire, others.minOfOrNull { it.state.fire } ?: Long.MAX_VALUE)
}

/** 合并稍后、持续和原计划撞在同一分钟的提醒，不合并需要独立勾选的重复时刻。 */
internal fun groupDeliveries(pending: List<PendingDelivery>): List<DeliveryGroup> =
    pending.groupBy { Triple(it.alert.task.id, it.alert.occurrence, it.state.fire / 60_000) }.values.map { group ->
        // 保留绑定持续提醒的最后一个计划点作为操作对象，以最强方式送达。
        val main = group.maxWith(compareBy({ it.alert.intervalMinutes > 0 }, { it.alert.time }))
        val strength = group.maxBy { when (it.alert.strength) {
            "strong" -> 2
            "important" -> 1
            else -> 0
        } }.alert.strength
        DeliveryGroup(main.copy(alert = main.alert.copy(strength = strength)), group - main)
    }

/** 只为稍后或已送达的计划写状态。原计划的未来闹钟依旧只需 scheduled 集合。 */
internal class DeliveryProgress(private val prefs: Preferences) {
    private val changes = mutableMapOf<String, DeliveryState>()
    private val intervals = mutableMapOf<String, Int>()
    private fun intervalKey(id: String) = intPreferencesKey("interval/$id")
    private fun countKey(id: String) = intPreferencesKey("repeats/$id")

    val old = prefs[scheduledAlerts].orEmpty()
    val activeRetained = old.filterTo(mutableSetOf()) { (prefs[longPreferencesKey(it)] ?: 0L) > 0L }

    operator fun get(alert: Alert): DeliveryState {
        val key = alert.key
        changes[key]?.let { return it }
        val fire = prefs[longPreferencesKey(key)] ?: alert.time
        val previous = prefs[intervalKey(key)] ?: 0
        // 编辑持续间隔后按上次实际投递时刻重新计算。手动稍后不随间隔变化。
        val adjusted = if (previous == 0) fire else fire + (alert.intervalMinutes - previous) * 60_000L
        return DeliveryState(adjusted, prefs[countKey(key)] ?: 0, previous > 0)
    }

    operator fun set(alert: Alert, state: DeliveryState) {
        changes[alert.key] = state
        intervals[alert.key] = if (state.automatic) alert.intervalMinutes else 0
    }

    fun unchanged(next: Set<String>, failed: Boolean) =
        isReminderStoreUnchanged(next, old, failed, prefs[alarmError] == true, changes.mapValues { it.value.fire })

    fun persist(data: MutablePreferences, next: Set<String>, failed: Boolean) {
        data[scheduledAlerts] = next
        data[alarmError] = failed
        for (id in old - next) {
            data.remove(longPreferencesKey(id))
            data.remove(countKey(id))
            data.remove(intervalKey(id))
        }
        for ((id, state) in changes) if (id in next) {
            data[longPreferencesKey(id)] = state.fire
            if (state.repeatsSent > 0) data[countKey(id)] = state.repeatsSent else data.remove(countKey(id))
            if (state.automatic) data[intervalKey(id)] = intervals.getValue(id) else data.remove(intervalKey(id))
        }
    }
}

internal data class SnoozeChoice(val label: String, val at: Long)

internal fun snoozeChoices(now: Long, zone: ZoneId): List<SnoozeChoice> {
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val evening = today.atTime(20, 0).atZone(zone).toInstant().toEpochMilli()
    val morning = today.plusDays(1).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
    return buildList {
        add(SnoozeChoice("5 分钟后", now + 300_000L))
        add(SnoozeChoice("30 分钟后", now + 1_800_000L))
        add(SnoozeChoice("1 小时后", now + 3_600_000L))
        if (!isAlertDue(evening, now)) add(SnoozeChoice("今晚 20:00", evening))
        add(SnoozeChoice("明早 09:00", morning))
    }
}
