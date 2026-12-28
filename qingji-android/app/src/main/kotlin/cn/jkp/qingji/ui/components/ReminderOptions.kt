package cn.jkp.qingji.ui.components

import android.app.AlarmManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.TaskSchedule
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import cn.jkp.qingji.reminder.exactRequest
import cn.jkp.qingji.reminder.reminderSettingsChannel
import cn.jkp.qingji.reminder.reminderHealth

internal fun launchReminderSettings(context: Context, target: Intent?, launch: (Intent) -> Unit) {
    val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri())
    for (intent in listOfNotNull(target, details, Intent(Settings.ACTION_SETTINGS)).distinctBy { it.action }) {
        try {
            launch(intent)
            return
        } catch (_: ActivityNotFoundException) {
            continue
        } catch (_: SecurityException) {
            continue
        }
    }
    android.widget.Toast.makeText(context, "请打开系统设置，搜索应用管理，找到轻记后手动设置。", android.widget.Toast.LENGTH_LONG).show()
}

internal fun launchNotificationSettings(context: Context, launch: (Intent) -> Unit) =
    launchReminderSettings(context, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName), launch)

internal fun launchChannelSettings(context: Context, launch: (Intent) -> Unit) =
    launchReminderSettings(context, Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        .putExtra(Settings.EXTRA_CHANNEL_ID, context.reminderSettingsChannel()), launch)

internal fun launchExactAlarmSettings(context: Context, alarm: AlarmManager, launch: (Intent) -> Unit) {
    alarm.exactRequest(context)?.let { launchReminderSettings(context, it, launch) }
}

internal fun launchFullScreenSettings(context: Context, launch: (Intent) -> Unit) {
    val target = if (Build.VERSION.SDK_INT >= 34)
        Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, "package:${context.packageName}".toUri())
    else null
    launchReminderSettings(context, target, launch)
}

internal fun launchBatterySettings(context: Context, launch: (Intent) -> Unit) =
    launchReminderSettings(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), launch)

/** 手动编辑与对话确认卡共用同一套选择和权限提示。 */
@Composable
internal fun ReminderOptions(
    plan: ReminderPlan,
    start: Boolean,
    due: Boolean,
    title: String = "",
    repeating: Boolean = false,
    singleMode: Boolean = false,
    schedule: TaskSchedule? = null,
    onChange: (ReminderPlan) -> Unit,
) {
    val ctx = LocalContext.current
    var opened by rememberSaveable { mutableStateOf(false) }
    var health by remember { mutableStateOf(ctx.reminderHealth()) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { health = ctx.reminderHealth() }
    val alarm = ctx.getSystemService(AlarmManager::class.java)
    val launch = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        health = ctx.reminderHealth()
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { opened = true }
        .padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("提醒", style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.width(16.dp))
        Text(plan.displaySummary(singleMode), Modifier.weight(1f), textAlign = TextAlign.End,
            color = if (plan.items.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyMedium)
        QingjiChevron(Modifier.padding(start = 8.dp).size(20.dp))
    }
    if (opened) ReminderPlanSheet(plan, start, due, title, repeating, singleMode, schedule = schedule, onDismiss = { opened = false }) {
        opened = false
        onChange(it)
        if (it.items.isNotEmpty() && !health.notifications && Build.VERSION.SDK_INT >= 33) {
            request.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    if (plan.items.isNotEmpty()) {
        if (!health.notifications) TextButton(onClick = {
            launchNotificationSettings(ctx, launch::launch)
        }) { Text("通知不可用，前往设置") }
        if (!health.channel) TextButton(onClick = {
            launchChannelSettings(ctx, launch::launch)
        }) { Text("待办提醒通知已关闭，前往设置") }
        if (!health.exact) TextButton(onClick = {
            launchExactAlarmSettings(ctx, alarm, launch::launch)
        }) { Text("提醒可能不精确，允许精确闹钟") }
        if (!health.fullScreen && plan.items.any { it.strength == "strong" }) TextButton(onClick = {
            launchFullScreenSettings(ctx, launch::launch)
        }) { Text("锁屏不会弹出提醒界面，允许全屏通知") }
    }
}
