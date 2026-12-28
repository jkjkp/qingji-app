package cn.jkp.qingji.reminder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReminderAlertBannerTest {
    @Test
    fun hiddenWhenNoErrorAndNoActiveReminders() {
        assertNull(
            resolveReminderAlertBanner(
                failed = false,
                hasActiveReminders = false,
                notificationsEnabled = false,
                exactAlarmEnabled = false,
            ),
        )
    }

    @Test
    fun hiddenWhenAllPermissionsGrantedAndNoError() {
        assertNull(
            resolveReminderAlertBanner(
                failed = false,
                hasActiveReminders = true,
                notificationsEnabled = true,
                exactAlarmEnabled = true,
            ),
        )
    }

    @Test
    fun promptsNotificationFirstWhenBothPermissionsMissing() {
        val banner = resolveReminderAlertBanner(
            failed = true,
            hasActiveReminders = true,
            notificationsEnabled = false,
            exactAlarmEnabled = false,
        )
        assertEquals(
            ReminderAlertBanner(
                message = "未开启通知与精确闹钟权限，提醒不可用",
                actionLabel = "去设置",
                action = ReminderAlertAction.OPEN_NOTIFICATIONS,
            ),
            banner,
        )
    }

    @Test
    fun promptsNotificationWhenOnlyNotificationsMissing() {
        val banner = resolveReminderAlertBanner(
            failed = false,
            hasActiveReminders = true,
            notificationsEnabled = false,
            exactAlarmEnabled = true,
        )
        assertEquals(
            ReminderAlertBanner(
                message = "未开启通知权限，待办提醒无法弹出",
                actionLabel = "去设置",
                action = ReminderAlertAction.OPEN_NOTIFICATIONS,
            ),
            banner,
        )
    }

    @Test
    fun promptsExactAlarmWhenOnlyExactAlarmMissing() {
        val banner = resolveReminderAlertBanner(
            failed = false,
            hasActiveReminders = true,
            notificationsEnabled = true,
            exactAlarmEnabled = false,
        )
        assertEquals(
            ReminderAlertBanner(
                message = "未开启精确闹钟权限，熄屏或锁屏时提醒可能不准时",
                actionLabel = "去设置",
                action = ReminderAlertAction.OPEN_EXACT_ALARM,
            ),
            banner,
        )
    }

    @Test
    fun promptsFullScreenWhenOnlyFullScreenMissingWithActiveReminders() {
        val banner = resolveReminderAlertBanner(
            failed = false,
            hasActiveReminders = true,
            notificationsEnabled = true,
            exactAlarmEnabled = true,
            fullScreenEnabled = false,
        )
        assertEquals(
            ReminderAlertBanner(
                message = "未开启全屏通知权限，锁屏时只响通知不弹出提醒界面",
                actionLabel = "去设置",
                action = ReminderAlertAction.OPEN_FULL_SCREEN,
            ),
            banner,
        )
    }

    @Test
    fun hidesFullScreenHintWhenNoActiveReminders() {
        assertNull(
            resolveReminderAlertBanner(
                failed = false,
                hasActiveReminders = false,
                notificationsEnabled = true,
                exactAlarmEnabled = true,
                fullScreenEnabled = false,
            ),
        )
    }

    @Test
    fun promptsRetryWhenSyncFailedDespitePermissionsGranted() {
        val banner = resolveReminderAlertBanner(
            failed = true,
            hasActiveReminders = true,
            notificationsEnabled = true,
            exactAlarmEnabled = true,
        )
        assertEquals(
            ReminderAlertBanner(
                message = "部分提醒同步失败，请重试",
                actionLabel = "重试",
                action = ReminderAlertAction.RETRY_SYNC,
            ),
            banner,
        )
    }
}
