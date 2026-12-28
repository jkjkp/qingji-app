package cn.jkp.qingji.reminder

import android.app.*
import android.content.*
import androidx.core.net.toUri
import android.provider.Settings
import android.os.Build
import android.util.Log
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import cn.jkp.qingji.core.DeepLinkIntents
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.task.TaskCompletion
import cn.jkp.qingji.data.task.TaskEntity
import cn.jkp.qingji.data.task.TaskRepository
import cn.jkp.qingji.domain.time.SystemTimeProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.*

internal val Context.alertStore by preferencesDataStore("task_alerts")
internal val defaultTime = stringPreferencesKey("default_time")
internal val alarmError = booleanPreferencesKey("alarm_error")
internal val scheduledAlerts = stringSetPreferencesKey("scheduled")

internal fun AlarmManager.exactRequest(ctx: Context): Intent? =
    if (Build.VERSION.SDK_INT >= 31 && !canScheduleExactAlarms())
        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, "package:${ctx.packageName}".toUri())
    else null

internal const val FIRE_GRACE_MS = 1500L

/** 提前几毫秒投递不算未到期；已到期就立即提醒，避免闹钟被消耗后提醒丢失。 */
internal fun isAlertDue(fire: Long, now: Long): Boolean = fire <= now + FIRE_GRACE_MS

internal fun fullScreenAllowed(manager: NotificationManager): Boolean =
    Build.VERSION.SDK_INT < 34 || manager.canUseFullScreenIntent()

internal fun alertAction(ctx: Context, key: String, name: String) = PendingIntent.getBroadcast(ctx, 0,
    Intent(ctx, ReminderReceiver::class.java).setAction(name).setData("qingji://alert/$key".toUri()).putExtra("key", key),
    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

internal fun isReminderStoreUnchanged(next: Set<String>, old: Set<String>, failed: Boolean, previousFailed: Boolean,
                                     changes: Map<String, Long>): Boolean =
    next == old && failed == previousFailed && changes.isEmpty()

/** 删除与撤销触发的观察流同步失败时，重读最新待办重试一次，避免按旧快照重新挂回已取消的闹钟。 */
internal suspend fun syncObservedAlerts(
    sync: suspend (fresh: Boolean) -> Boolean,
    report: (Exception) -> Unit,
): Boolean {
    repeat(2) { attempt ->
        try {
            if (sync(attempt > 0)) return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            report(e)
        }
    }
    return false
}

internal fun AlarmManager.scheduleReminder(ctx: Context, at: Long, operation: PendingIntent) {
    if (exactRequest(ctx) == null) setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
    else setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
}

object Reminders {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private const val STARTUP_DELAY_MS = 1500L
    private const val SETTLE_MS = 200L

    private data class AlertInput(val tasks: List<TaskEntity>, val completions: List<TaskCompletion>)

    @Volatile private var deepLinks: DeepLinkIntents? = null

    @OptIn(FlowPreview::class)
    fun observe(context: Context, links: DeepLinkIntents) {
        deepLinks = links
        val app = context.applicationContext
        scope.launch {
            // 冷启动首帧先让位给页面与数据库初始化，首屏稳定后再订阅提醒；重启等广播仍立即同步。
            delay(STARTUP_DELAY_MS)
            val tasks = TaskRepository(QingjiDatabase.getInstance(app))
            var warned = false
            var watchFirstAlert = app.shouldSuggestReminderCheck()
            combine(
                tasks.observeTasks(),
                tasks.completions(),
                app.alertStore.data.map { it[defaultTime] }.distinctUntilChanged(),
            ) { todos, marks, _ -> AlertInput(todos, marks) }
                .debounce(SETTLE_MS)
                .collect { input ->
                    val ok = syncObservedAlerts(
                        sync = { fresh -> syncLocked(app, null, if (fresh) null else input) },
                        report = { Log.w("QingjiReminder", "提醒同步失败", it) },
                    )
                    if (!ok && !warned) {
                        withContext(Dispatchers.Main) {
                            android.widget.Toast.makeText(app, "提醒同步失败，请在设置中检查提醒权限并重试", android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                    if (ok && watchFirstAlert && input.tasks.isNotEmpty()) {
                        watchFirstAlert = !app.suggestReminderCheck()
                    }
                    warned = !ok
                }
        }
    }

    suspend fun sync(ctx: Context, intent: Intent? = null) {
        syncLocked(ctx, intent, input = null)
    }

    private suspend fun syncLocked(ctx: Context, intent: Intent?, input: AlertInput?): Boolean = mutex.withLock {
        val store = ctx.alertStore
        val prefs = store.data.first()
        val repo = TaskRepository(QingjiDatabase.getInstance(ctx))
        val zone = ZoneId.systemDefault()
        val default = LocalTime.parse(prefs[defaultTime] ?: "09:00")
        val now = SystemTimeProvider.nowMillis()
        val progress = DeliveryProgress(prefs)
        val dispatcher = ReminderDispatch(ctx, progress, now, checkNotNull(deepLinks) { "提醒深链未初始化" })
        suspend fun plans(): Map<String,Alert> {
            // 监听路径复用上游已读数据；广播入口需要自己查询最新状态。
            val tasks = input?.tasks ?: repo.observeTasks().first()
            val marks = (input?.completions ?: repo.completions().first()).groupBy { it.taskId }
            return tasks.flatMap { task ->
                repo.plan(task, marks[task.id].orEmpty().map { it.slot }.toSet(), now, zone, default,
                    progress.old, progress.activeRetained)
            }.associateBy { it.key }
        }
        var alerts = plans()
        val key = intent?.getStringExtra("key")
        val target = alerts[key]
        if (target != null && key != null && key in progress.old) {
            when (intent.action) {
                "complete" -> {
                    when {
                        target.occurrence == "once" -> repo.setCompleted(target.task.id, true)
                        target.occurrence.startsWith("Q:") -> {
                            repo.quota(target.task.id, target.occurrence)
                            // 配额尚未达标时本日依然可以手动勾选，但本次所有提醒都应停止。
                            for (alert in alerts.values) {
                                if (alert.task.id == target.task.id && alert.occurrence == target.occurrence) {
                                    progress[alert] = progress[alert].stop()
                                    dispatcher.cancel(alert.key)
                                }
                            }
                        }
                        else -> repo.mark(target.task.id, target.occurrence, true)
                    }
                    alerts = plans()
                }
                "later", "stop" -> {
                    val state = progress[target]
                    if (intent.action == "stop") {
                        if (state.automatic) progress[target] = state.stop()
                    } else {
                        val at = intent.getLongExtra(SNOOZE_AT, now + 900_000L)
                        if (!isAlertDue(at, now)) progress[target] = state.snooze(at)
                    }
                    // 先记录用户动作，进程在重排前退出时，下次同步仍可恢复。
                    if (progress[target] != state) {
                        store.edit { progress.persist(it, progress.old, prefs[alarmError] == true) }
                        dispatcher.cancel(key)
                    }
                }
            }
        }
        dispatcher.run(alerts.values)
        if (!progress.unchanged(dispatcher.next, dispatcher.failed)) {
            store.edit { progress.persist(it, dispatcher.next, dispatcher.failed) }
        }
        !dispatcher.failed
    }

    internal fun postTest(ctx: Context, key: String, at: Long) =
        ReminderNotifications(ctx, checkNotNull(deepLinks)).postTest(key, at)
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED" -> Unit
            "complete", "later", "stop", "fire", TEST_ACTION -> {
                val key = intent.getStringExtra("key") ?: return
                if (intent.data != "qingji://alert/$key".toUri()) return
            }
            else -> return
        }
        val at = SystemTimeProvider.nowMillis()
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (intent.action == TEST_ACTION) {
                    ReminderTestScheduler.fire(context.applicationContext, intent.getStringExtra("key")!!, at)
                    return@launch
                }
                var attempt = 0
                while (true) {
                    try {
                        Reminders.sync(context.applicationContext,intent)
                        break
                    } catch (t: Throwable) {
                        if (attempt++ == 1) throw t
                        Log.w("QingjiReminder","提醒同步失败，重试一次",t)
                    }
                }
            } catch (t: Throwable) {
                Log.e("QingjiReminder","提醒同步失败",t)
            } finally { pending.finish() }
        }
    }
}
