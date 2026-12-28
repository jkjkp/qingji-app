package cn.jkp.qingji.ui.settings

import android.app.*
import android.content.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import cn.jkp.qingji.data.settings.reminderDefaults
import cn.jkp.qingji.data.settings.setReminderDefaults
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.ui.components.ReminderPlanSheet
import java.io.IOException
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import cn.jkp.qingji.reminder.ReminderAlertAction
import cn.jkp.qingji.reminder.Reminders
import cn.jkp.qingji.reminder.alarmError
import cn.jkp.qingji.reminder.alertStore
import cn.jkp.qingji.reminder.defaultTime
import cn.jkp.qingji.reminder.ReminderHealth
import cn.jkp.qingji.reminder.reminderHealth
import cn.jkp.qingji.reminder.resolveReminderAlertBanner
import cn.jkp.qingji.reminder.scheduledAlerts
import cn.jkp.qingji.ui.components.SettingsRow
import cn.jkp.qingji.ui.components.launchChannelSettings
import cn.jkp.qingji.ui.components.SettingsDivider
import cn.jkp.qingji.ui.components.launchExactAlarmSettings
import cn.jkp.qingji.ui.components.launchFullScreenSettings
import cn.jkp.qingji.ui.components.launchNotificationSettings
import cn.jkp.qingji.ui.theme.QingjiRadius
import cn.jkp.qingji.ui.theme.QingjiSpacing
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.LocalTime

@Composable
internal fun DefaultTimeSetting(onHealth: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val alarm = remember(context) { context.getSystemService(AlarmManager::class.java) }
    val time by remember { context.alertStore.data.map { it[defaultTime] ?: "09:00" } }.collectAsState("09:00")
    val failed by remember { context.alertStore.data.map { it[alarmError] == true } }.collectAsState(false)
    val hasActiveReminders by remember {
        context.alertStore.data.map { !it[scheduledAlerts].isNullOrEmpty() }
    }.collectAsState(false)
    val health = rememberReminderHealth()

    val banner = resolveReminderAlertBanner(
        failed = failed,
        hasActiveReminders = hasActiveReminders,
        notificationsEnabled = health.notifications,
        channelEnabled = health.channel,
        exactAlarmEnabled = health.exact,
        fullScreenEnabled = health.fullScreen,
    )

    SettingsRow(
        title = "默认提醒时间",
        trailingText = time,
        showChevron = true,
        onClick = {
            val value = LocalTime.parse(time)
            TimePickerDialog(context, { _, h, m ->
                scope.launch { context.alertStore.edit { it[defaultTime] = LocalTime.of(h, m).toString() } }
            }, value.hour, value.minute, true).show()
        },
    )
    SettingsDivider()
    DefaultReminderRules()
    SettingsDivider()
    SettingsRow(
        title = "提醒保障",
        trailingText = health.summary,
        showChevron = true,
        onClick = onHealth,
    )
    if (banner != null) {
        Surface(
            onClick = {
                when (banner.action) {
                    ReminderAlertAction.OPEN_CHANNEL -> launchChannelSettings(context, context::startActivity)
                    ReminderAlertAction.OPEN_NOTIFICATIONS -> launchNotificationSettings(context, context::startActivity)
                    ReminderAlertAction.OPEN_EXACT_ALARM -> launchExactAlarmSettings(context, alarm, context::startActivity)
                    ReminderAlertAction.OPEN_FULL_SCREEN -> launchFullScreenSettings(context, context::startActivity)
                    ReminderAlertAction.RETRY_SYNC -> scope.launch { Reminders.sync(context) }
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = QingjiSpacing.CardPadding,
                    end = QingjiSpacing.CardPadding,
                    bottom = QingjiSpacing.CompactRowVertical,
                ),
            shape = RoundedCornerShape(QingjiRadius.Sm),
            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = QingjiSpacing.GapMd, vertical = QingjiSpacing.GapSm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = banner.message,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.width(QingjiSpacing.GapSm))
                Text(
                    text = banner.actionLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
internal fun rememberReminderHealth(): ReminderHealth {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var health by remember(ctx) { mutableStateOf(ctx.reminderHealth()) }
    val scope = rememberCoroutineScope()
    DisposableEffect(lifecycle, ctx) {
        var paused = false
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) paused = true
            if (event == Lifecycle.Event.ON_RESUME) {
                health = ctx.reminderHealth()
                if (paused) scope.launch { Reminders.sync(ctx) }
                paused = false
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return health
}

@Composable
private fun DefaultReminderRules() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val standard = remember { ReminderPlan.legacy(true, true) }
    val defaults by remember(context) { context.reminderDefaults.map { it ?: standard } }.collectAsState(initial = null)
    var open by rememberSaveable { mutableStateOf(false) }
    var failed by rememberSaveable { mutableStateOf(false) }
    SettingsRow(
        title = "默认提醒组合",
        subtitle = defaults?.summary(),
        showChevron = true,
        onClick = { if (defaults != null) open = true },
    )
    if (failed) Text("未能保存默认提醒组合，请重试", color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(horizontal = QingjiSpacing.CardPadding))
    if (open && defaults != null) {
        ReminderPlanSheet(checkNotNull(defaults), start = true, due = true, defaults = true, onDismiss = { open = false }) {
            open = false
            scope.launch {
                try {
                    context.setReminderDefaults(it.takeUnless { plan -> plan == standard })
                    failed = false
                } catch (_: IOException) {
                    failed = true
                }
            }
        }
    }
}
