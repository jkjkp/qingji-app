package cn.jkp.qingji.reminder

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.*
import cn.jkp.qingji.domain.time.SystemTimeProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

internal const val TEST_ACTION = "test_reminder"
internal const val TEST_WAIT = 60_000L
internal const val TEST_GRACE = 10_000L

internal data class ReminderTrial(
    val id: String,
    val planned: Long,
    val fired: Long? = null,
    val submitted: Boolean? = null,
    val received: Boolean? = null,
) {
    fun due(id: String, now: Long) = this.id == id && fired == null && isAlertDue(planned, now)
    fun advice(now: Long): String = when {
        fired == null && now < planned -> "请回到桌面并锁屏，收到提醒后再回来查看。"
        fired == null && now < planned + TEST_GRACE -> "已到计划时间，正在等待系统触发。"
        fired == null -> "尚无触发记录。请检查自启动、后台活动和精确闹钟，也可以取消后重试。"
        submitted != true -> "通知未能提交，请检查应用通知和待办提醒通知。"
        received == false -> "请检查待办提醒的声音、锁屏通知和勿扰模式。"
        fired - planned > TEST_GRACE -> "触发延迟超过 10 秒，请检查精确闹钟和后台耗电限制。"
        received == true -> "本次测试通过。长时间待机时仍可能受到系统限制。"
        else -> "锁屏时是否收到了提醒？"
    }
}

/** 只保留最近一次。测试的 UUID、闹钟和通知与待办排期完全分开。 */
internal object ReminderTestScheduler {
    private val lock = Mutex()
    private val id = stringPreferencesKey("test_id")
    private val planned = longPreferencesKey("test_planned")
    private val fired = longPreferencesKey("test_fired")
    private val submitted = booleanPreferencesKey("test_submitted")
    private val received = booleanPreferencesKey("test_received")

    fun latest(ctx: Context) = ctx.alertStore.data.map { p ->
        p[id]?.let { ReminderTrial(it, p[planned]!!, p[fired], p[submitted], p[received]) }
    }

    private suspend fun change(block: suspend () -> Unit) = withContext(Dispatchers.IO) {
        lock.withLock { withContext(NonCancellable) { block() } }
    }

    suspend fun start(ctx: Context) = change {
        check(ctx.reminderHealth().canNotify)
        val previous = latest(ctx).first()
        if (previous != null && previous.fired == null) return@change
        val token = UUID.randomUUID().toString()
        val at = SystemTimeProvider.nowMillis() + TEST_WAIT
        val alarm = ctx.getSystemService(AlarmManager::class.java)
        val operation = alertAction(ctx, token, TEST_ACTION)
        try {
            alarm.scheduleReminder(ctx, at, operation)
            ctx.alertStore.edit {
                it[id] = token
                it[planned] = at
                it.remove(fired)
                it.remove(submitted)
                it.remove(received)
            }
        } catch (e: Exception) {
            alarm.cancel(operation)
            throw e
        }
        previous?.let { ctx.getSystemService(NotificationManager::class.java).cancel(it.id, 1) }
    }

    suspend fun cancel(ctx: Context, token: String) = change {
        val trial = latest(ctx).first() ?: return@change
        if (trial.id != token || trial.fired != null) return@change
        ctx.getSystemService(AlarmManager::class.java).cancel(alertAction(ctx, token, TEST_ACTION))
        ctx.alertStore.edit {
            it.remove(id)
            it.remove(planned)
        }
    }

    suspend fun fire(ctx: Context, token: String, now: Long) = change {
        val trial = latest(ctx).first() ?: return@change
        if (!trial.due(token, now)) return@change
        val sent = try {
            Reminders.postTest(ctx, token, trial.planned)
        } catch (e: RuntimeException) {
            Log.e("QingjiReminder", "测试通知提交失败", e)
            false
        }
        ctx.alertStore.edit {
            it[fired] = now
            it[submitted] = sent
        }
    }

    suspend fun feedback(ctx: Context, token: String, delivered: Boolean) = change {
        ctx.alertStore.edit {
            if (it[id] == token && it[submitted] == true) it[received] = delivered
        }
    }
}
