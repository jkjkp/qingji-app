package cn.jkp.qingji.reminder

internal enum class ReminderAlertAction {
    OPEN_NOTIFICATIONS,
    OPEN_CHANNEL,
    OPEN_EXACT_ALARM,
    OPEN_FULL_SCREEN,
    RETRY_SYNC,
}

internal data class ReminderAlertBanner(
    val message: String,
    val actionLabel: String,
    val action: ReminderAlertAction,
)

internal fun resolveReminderAlertBanner(
    failed: Boolean,
    hasActiveReminders: Boolean,
    notificationsEnabled: Boolean,
    exactAlarmEnabled: Boolean,
    fullScreenEnabled: Boolean = true,
    channelEnabled: Boolean = true,
): ReminderAlertBanner? {
    if (!failed && !hasActiveReminders) return null
    return when {
        !notificationsEnabled && !exactAlarmEnabled -> ReminderAlertBanner(
            message = "未开启通知与精确闹钟权限，提醒不可用",
            actionLabel = "去设置",
            action = ReminderAlertAction.OPEN_NOTIFICATIONS,
        )
        !notificationsEnabled -> ReminderAlertBanner(
            message = "未开启通知权限，待办提醒无法弹出",
            actionLabel = "去设置",
            action = ReminderAlertAction.OPEN_NOTIFICATIONS,
        )
        !channelEnabled -> ReminderAlertBanner(
            message = "待办提醒通知已关闭，提醒无法显示",
            actionLabel = "去设置",
            action = ReminderAlertAction.OPEN_CHANNEL,
        )
        !exactAlarmEnabled -> ReminderAlertBanner(
            message = "未开启精确闹钟权限，熄屏或锁屏时提醒可能不准时",
            actionLabel = "去设置",
            action = ReminderAlertAction.OPEN_EXACT_ALARM,
        )
        !fullScreenEnabled && hasActiveReminders -> ReminderAlertBanner(
            message = "未开启全屏通知权限，锁屏时只响通知不弹出提醒界面",
            actionLabel = "去设置",
            action = ReminderAlertAction.OPEN_FULL_SCREEN,
        )
        failed -> ReminderAlertBanner(
            message = "部分提醒同步失败，请重试",
            actionLabel = "重试",
            action = ReminderAlertAction.RETRY_SYNC,
        )
        else -> null
    }
}
