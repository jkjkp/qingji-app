package cn.jkp.qingji.reminder

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.util.Log
import cn.jkp.qingji.core.DeepLinkIntents

/** 在 Reminders 的互斥区内排期、取消并投递。进程重建时使用相同的状态重新挂闹钟。 */
internal class ReminderDispatch(
    private val ctx: Context,
    private val progress: DeliveryProgress,
    private val now: Long,
    links: DeepLinkIntents,
) {
    private val manager = ctx.getSystemService(AlarmManager::class.java)
    private val notifications = ctx.getSystemService(NotificationManager::class.java)
    private val publisher = ReminderNotifications(ctx, links)
    val next = mutableSetOf<String>()
    var failed = false
        private set

    fun run(alerts: Collection<Alert>) {
        val pending = mutableListOf<PendingDelivery>()
        for (alert in alerts) {
            val state = progress[alert]
            if (state.fire <= now && alert.key !in progress.old) continue
            next.add(alert.key)
            if (!state.allowed(alert)) {
                progress[alert] = state.stop()
                cancel(alert.key)
            } else if (state.fire != -1L) pending.add(PendingDelivery(alert, state))
        }
        for (group in groupDeliveries(pending)) {
            val main = group.primary
            if (isAlertDue(group.fire, now) && main.alert.key in progress.old) {
                post(group)
            } else {
                schedule(main.alert.key, group.fire)
                for (other in group.others) cancelAlarm(other.alert.key)
            }
        }
        for (id in progress.old - next) cancel(id)
    }

    private fun post(group: DeliveryGroup) {
        val delivery = group.primary
        val alert = delivery.alert
        val after = delivery.state.afterPosting(alert, now)
        try {
            if (!publisher.post(delivery, group.fire, after)) {
                failed = true
                return
            }
        } catch (e: SecurityException) {
            Log.w("QingjiReminder", "系统拒绝提醒通知", e)
            failed = true
            return
        }
        progress[alert] = after
        for (other in group.others) {
            progress[other.alert] = other.state.stop()
            cancel(other.alert.key)
        }
        if (after.automatic) schedule(alert.key, after.fire) else cancelAlarm(alert.key)
    }

    private fun schedule(key: String, at: Long) {
        val operation = alertAction(ctx, key, "fire")
        try {
            manager.scheduleReminder(ctx, at, operation)
        } catch (e: SecurityException) {
            Log.w("QingjiReminder", "精确闹钟不可用，改为普通闹钟", e)
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
            failed = true
        }
    }

    private fun cancelAlarm(key: String) = manager.cancel(alertAction(ctx, key, "fire"))

    fun cancel(key: String) {
        cancelAlarm(key)
        notifications.cancel(key, 1)
    }
}
