package cn.jkp.qingji.reminder

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import cn.jkp.qingji.R
import cn.jkp.qingji.core.DeepLinkIntents
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal const val MORE_SNOOZE = "more_snooze"
internal const val CAN_STOP = "can_stop"
internal const val SNOOZE_AT = "snooze_at"

internal fun Context.snoozeReminder(key: String, at: Long) {
    sendBroadcast(
        Intent(this, ReminderReceiver::class.java).setAction("later")
            .setData("qingji://alert/$key".toUri()).putExtra("key", key).putExtra(SNOOZE_AT, at),
    )
}

internal class ReminderNotifications(
    private val ctx: Context,
    private val links: DeepLinkIntents,
) {
    private val manager = ctx.getSystemService(NotificationManager::class.java)
    private val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    fun postTest(key: String, at: Long) =
        post(key, "轻记提醒测试", "点击查看本次测试结果", at, null, "strong", false)

    fun post(delivery: PendingDelivery, at: Long, next: DeliveryState): Boolean {
        val alert = delivery.alert
        val time = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
        val prefix = when {
            delivery.state.automatic -> "持续提醒 ${delivery.state.repeatsSent + 1}/${alert.maxRepeats}"
            delivery.state.fire != alert.time -> "稍后提醒"
            else -> alert.kind
        }
        return post(alert.key, alert.task.title, "$prefix · $time${alert.lunarLabel()}", at, alert.task.id, alert.strength, next.automatic)
    }

    private fun post(
        key: String, title: String, text: String, at: Long, taskId: Long?, strength: String, canStop: Boolean,
    ): Boolean {
        manager.ensureTaskChannel()
        if (!manager.areNotificationsEnabled() || !manager.taskChannelsEnabled(strength == "normal")) return false
        val open = if (taskId == null) links.openReminderHealth(ctx) else links.openTask(ctx, taskId)
        val channel = if (strength == "normal") NORMAL_TASK_CHANNEL else TASK_CHANNEL
        fun screen(more: Boolean): PendingIntent {
            val route = if (more) "more" else "full"
            val intent = links.fullScreenAlert(ctx, key, title, text, taskId ?: -1L)
                .setData("qingji://$route/$key".toUri()).putExtra(MORE_SNOOZE, more).putExtra(CAN_STOP, canStop)
            return PendingIntent.getActivity(ctx, 1, intent, flags)
        }
        val notification = Notification.Builder(ctx, channel).setSmallIcon(R.drawable.ic_stat_qingji)
            .setContentTitle(title).setContentText(text).setWhen(at)
            .setContentIntent(PendingIntent.getActivity(ctx, 0, open, flags)).setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(if (strength == "strong") Notification.CATEGORY_ALARM else Notification.CATEGORY_REMINDER)
            .apply {
                if (taskId != null) {
                    addAction(Notification.Action.Builder(null, "完成", alertAction(ctx, key, "complete")).build())
                    addAction(Notification.Action.Builder(null, "稍后 15 分钟", alertAction(ctx, key, "later")).build())
                    addAction(Notification.Action.Builder(null, "更多", screen(true)).build())
                }
                if (strength == "strong" && fullScreenAllowed(manager)) setFullScreenIntent(screen(false), true)
            }.build()
        manager.notify(key, 1, notification)
        return true
    }
}
