package cn.jkp.qingji.reminder

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.PowerManager
import android.util.Log
import android.widget.Toast
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.IOException

internal const val TASK_CHANNEL = "task_alerts"
internal const val NORMAL_TASK_CHANNEL = "task_alerts_normal"

// 保留原渠道作为总开关，升级后不能用新渠道绕过用户已关闭的提醒。
internal fun NotificationManager.taskChannelsEnabled(normal: Boolean): Boolean =
    getNotificationChannel(TASK_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE &&
        (!normal || getNotificationChannel(NORMAL_TASK_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE)

internal fun Context.reminderSettingsChannel(): String {
    val manager = getSystemService(NotificationManager::class.java)
    return if (manager.taskChannelsEnabled(false) && !manager.taskChannelsEnabled(true)) NORMAL_TASK_CHANNEL
        else TASK_CHANNEL
}

internal fun NotificationManager.ensureTaskChannel() {
    createNotificationChannel(
        NotificationChannel(TASK_CHANNEL, "待办提醒", NotificationManager.IMPORTANCE_HIGH)
            .apply {
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
    )
    createNotificationChannel(
        NotificationChannel(NORMAL_TASK_CHANNEL, "普通待办提醒", NotificationManager.IMPORTANCE_DEFAULT)
            .apply { lockscreenVisibility = Notification.VISIBILITY_PUBLIC },
    )
}

internal data class ReminderHealth(
    val notifications: Boolean,
    val channel: Boolean,
    val exact: Boolean,
    val fullScreen: Boolean,
    val batteryExempt: Boolean,
    val quiet: Boolean,
) {
    // 电池白名单为可选优化，静音也是用户偏好，均不当作缺失权限。
    val missing get() = listOf(notifications, channel, exact, fullScreen).count { !it }
    val summary get() = if (missing == 0) "权限正常" else "$missing 项待处理"
    val canNotify get() = notifications && channel
}

internal fun Context.reminderHealth(normal: Boolean = true): ReminderHealth {
    val manager = getSystemService(NotificationManager::class.java)
    val channel = manager.getNotificationChannel(TASK_CHANNEL)
    return ReminderHealth(
        notifications = manager.areNotificationsEnabled(),
        channel = manager.taskChannelsEnabled(normal),
        exact = getSystemService(AlarmManager::class.java).exactRequest(this) == null,
        fullScreen = fullScreenAllowed(manager),
        batteryExempt = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName),
        quiet = channel != null && (channel.importance < NotificationManager.IMPORTANCE_DEFAULT || channel.sound == null),
    )
}

private val suggested = booleanPreferencesKey("reminder_health_suggested")

// 升级后已有排期的用户不在启动时收到引导。提示存取异常不能中断正式闹钟的观察流。
internal suspend fun Context.shouldSuggestReminderCheck(): Boolean = try {
    val prefs = alertStore.data.first()
    prefs[suggested] != true && prefs[scheduledAlerts].isNullOrEmpty()
} catch (e: IOException) {
    Log.w("QingjiReminder", "读取提醒引导状态失败", e)
    false
}

internal suspend fun Context.suggestReminderCheck(): Boolean = try {
    if (alertStore.data.first()[scheduledAlerts].isNullOrEmpty()) false else {
        alertStore.edit { it[suggested] = true }
        withContext(Dispatchers.Main) {
            Toast.makeText(this@suggestReminderCheck, "建议前往「我的 → 设置 → 提醒保障」检查后台设置", Toast.LENGTH_LONG).show()
        }
        true
    }
} catch (e: IOException) {
    Log.w("QingjiReminder", "记录提醒引导状态失败", e)
    false
}
