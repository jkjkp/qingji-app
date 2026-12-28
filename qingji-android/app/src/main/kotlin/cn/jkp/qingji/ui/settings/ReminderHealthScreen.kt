package cn.jkp.qingji.ui.settings

import android.app.AlarmManager
import android.app.NotificationManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import cn.jkp.qingji.reminder.ensureTaskChannel
import cn.jkp.qingji.ui.components.*
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.expenseColor
import cn.jkp.qingji.ui.theme.incomeColor

@Composable
internal fun ReminderHealthScreen(onGuide: () -> Unit) {
    val ctx = LocalContext.current
    val health = rememberReminderHealth()
    // 首次实际提醒前也允许用户检查该渠道，重复创建不会覆盖用户设置。
    LaunchedEffect(ctx) { ctx.getSystemService(NotificationManager::class.java).ensureTaskChannel() }
    Column(
        Modifier.fillMaxWidth().testTag("reminderHealth").verticalScroll(rememberScrollState())
            .padding(QingjiSpacing.PageHorizontal),
        verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapLg),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapXs)) {
            Text(health.summary, style = MaterialTheme.typography.titleMedium)
            Text(if (health.missing == 0) "还可锁屏测试，检查手机是否限制后台活动。"
                else "请先检查未开启的权限，再进行锁屏测试。", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SettingsGroup("基础权限") {
            PermissionRow("应用通知", health.notifications, "关闭后无法显示提醒") {
                launchNotificationSettings(ctx, ctx::startActivity)
            }
            SettingsDivider()
            PermissionRow("待办提醒通知", health.channel, "此类别已关闭",
                if (health.channel && health.quiet) "当前可能静音，点此检查声音" else null) {
                launchChannelSettings(ctx, ctx::startActivity)
            }
            SettingsDivider()
            PermissionRow("精确闹钟", health.exact, "关闭后提醒可能延迟", onlyWhenMissing = true) {
                launchExactAlarmSettings(ctx, ctx.getSystemService(AlarmManager::class.java), ctx::startActivity)
            }
            SettingsDivider()
            PermissionRow("锁屏全屏提醒", health.fullScreen, "关闭后仅使用普通通知", onlyWhenMissing = true) {
                launchFullScreenSettings(ctx, ctx::startActivity)
            }
        }
        SettingsGroup("后台运行") {
            SettingsRow("电池优化", subtitle = "若提醒延迟，可将轻记设为不优化，可能增加耗电。",
                trailingText = if (health.batteryExempt) "已豁免" else "可选", showChevron = true,
                onClick = { launchBatterySettings(ctx, ctx::startActivity) })
            SettingsDivider()
            SettingsRow("自启动与后台活动", subtitle = "${currentBrand.label} · 查看设置教程",
                trailingText = "手动检查", showChevron = true, onClick = onGuide)
        }
        ReminderTestSection(health.canNotify)
    }
}

@Composable
private fun PermissionRow(
    label: String, enabled: Boolean, problem: String, note: String? = null,
    onlyWhenMissing: Boolean = false, action: () -> Unit,
) {
    SettingsRow(label, subtitle = if (enabled) note else problem, onClick = if (enabled && onlyWhenMissing) null else action, trailing = {
        Text(if (enabled) "已开启" else "去开启", style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) incomeColor() else expenseColor())
    })
}
