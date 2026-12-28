package cn.jkp.qingji.agent

import android.app.*
import android.content.*
import android.os.IBinder
import cn.jkp.qingji.R
import cn.jkp.qingji.core.DEEP_LINK_CHAT_ID
import cn.jkp.qingji.core.DeepLinkIntents
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.conversation.TurnRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

internal class Paused : CancellationException()
internal class InterruptedByMessage : CancellationException()
private class StoppedByUser : CancellationException()

private const val CHANNEL = "agent_turn"
private const val FOREGROUND = 700
private const val END_TAG = "turn-end"
private const val END_ID = 701
private const val CANCEL = "cancel_turn"

/**
 * 应用级回合协调器（由 AppContainer 托管）：持有前台执行期与流式缓冲，
 * 移除 Activity 不会取消任务。替代原全局 object TurnRunner，测试可随容器独立销毁。
 */
class TurnCoordinator(
    ctx: Context,
    private val turns: TurnRepository,
    private val deepLinks: DeepLinkIntents,
) {
    private val app = ctx.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val active = MutableStateFlow<Pair<String, Long>?>(null)
    val partial = MutableStateFlow("")
    var visible = false
        private set
    private var job: Job? = null
    private var foreground = false
    private var resume: (() -> Unit)? = null
    private var launch: (() -> Unit)? = null

    fun stop() {
        resume = null
        ready()
        job?.cancel(StoppedByUser())
    }

    /** 等停止清理和回合落盘完成再发送，不能中断另一会话的归纳。 */
    suspend fun interruptForMessage(cid: String) {
        val current = active.value ?: return
        require(current.first == cid) { "另一会话正在处理，请稍后发送" }
        val work = job
        resume = null
        ready()
        work?.cancel(InterruptedByMessage())
        work?.join()
        // 还在准备模型或读取配置时可能未进入 TurnLoop。与回合内清理共用同一状态检查。
        turns.interrupt(cid,current.second,true)
    }

    fun background() {
        visible = false
        if (!foreground && job?.isActive == true) job?.cancel(Paused())
    }

    fun foreground() {
        visible = true
        app.getSystemService(NotificationManager::class.java).cancel(END_TAG, END_ID)
        resume?.let { resume = null; it() }
    }

    fun ready() {
        launch?.let { launch = null; it() }
    }

    fun start(row: SessionTurn, block: suspend ((String) -> Unit) -> SessionTurn) {
        require(!row.detachedDraft && row.status!="terminal") { "该回复无需启动前台服务" }
        check(active.value == null) { "已有回合运行中" }
        val manager = app.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "对话进度", NotificationManager.IMPORTANCE_LOW).apply { setSound(null, null) },
        )
        manager.cancel(END_TAG, END_ID)
        foreground = manager.areNotificationsEnabled() && manager.getNotificationChannel(CHANNEL).importance > 0
        active.value = row.conversationId to row.id
        val intent = Intent(app, TurnService::class.java)
            .putExtra(DEEP_LINK_CHAT_ID, row.conversationId)
            .putExtra("turn", row.id)
        val work = scope.launch(start = CoroutineStart.LAZY) {
            var retry = false
            val buffer = StringBuilder()
            val lock = Any()
            var stopped = false
            val dirty = java.util.concurrent.atomic.AtomicBoolean(false)
            // 流式分片只改内存缓冲，由后台协程按 60ms 合并刷新，避免逐片拼串与整页重组。
            val flusher = launch(Dispatchers.Default) {
                while (isActive) {
                    delay(60)
                    if (dirty.getAndSet(false)) {
                        synchronized(lock) { if (!stopped) partial.value = buffer.toString() }
                    }
                }
            }
            try {
                // 回合构建上下文、校验和快照编码耗时不短，切到后台线程，不占用主线程。
                val end = withContext(Dispatchers.Default) {
                    block { chunk ->
                        synchronized(lock) { if (!stopped) buffer.append(chunk) }
                        dirty.set(true)
                    }
                }
                val text = turnEndNotice(end.status, end.lastError, visible)
                if (foreground && text != null) {
                    manager.notify(
                        END_TAG, END_ID,
                        agentTurnNotification(app, row.conversationId, text, false, deepLinks),
                    )
                }
            } catch (_: Paused) {
                retry = true
            } catch (e: CancellationException) {
                if (e is StoppedByUser) withContext(NonCancellable) {
                    // 主动停止也可能发生在重试前的模型配置检查阶段。
                    runCatching { turns.interrupt(row.conversationId,row.id,false) }
                        .onFailure { turns.warning.value = "停止状态未能保存，请检查可用空间后重试" }
                }
                throw e
            } catch (_: Exception) {
                runCatching {
                    val current = turns.turn(row.conversationId, row.id)
                    if (current.status == "running") turns.checkpoint(current, "terminal", error = "本轮异常中断，请重试")
                }.onFailure { turns.warning.value = "会话未能保存，请检查可用空间后重试" }
            } finally {
                flusher.cancel()
                synchronized(lock) {
                    stopped = true
                    buffer.setLength(0)
                }
                if (foreground) app.stopService(intent)
                job = null
                partial.value = ""
                active.value = null
                if (retry) {
                    resume = { start(row, block) }
                    if (visible) foreground()
                }
            }
        }
        job = work
        launch = { work.start() }
        if (foreground) {
            try {
                app.startForegroundService(intent)
            } catch (_: IllegalStateException) {
                foreground = false; ready()
            } catch (_: SecurityException) {
                foreground = false; ready()
            }
        } else ready()
    }
}

/**
 * 回合结束通知文案；null 表示不发。用户已可见、正常完成，或只是停在确认卡/问卡（
 * waiting_user 且 lastError 为空）都不用通知，只有真挂起且应用不在前台才需要用户继续。
 */
internal fun turnEndNotice(status: String, error: String?, visible: Boolean): String? =
    if (visible || status == "terminal" || error == null) null else "本轮已暂停，点此继续"

/** 回合进行中与结束通知共用；打开通知通过注入的深链进入对应会话。 */
internal fun agentTurnNotification(
    ctx: Context,
    cid: String,
    text: String,
    running: Boolean,
    deepLinks: DeepLinkIntents,
): Notification {
    val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    val open = PendingIntent.getActivity(ctx, 0, deepLinks.openChat(ctx, cid), flags)
    val builder = Notification.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_stat_qingji)
        .setContentTitle(text).setContentIntent(open).setOnlyAlertOnce(true).setAutoCancel(!running).setOngoing(running)
    if (running) builder.addAction(
        Notification.Action.Builder(
            null, "停止",
            PendingIntent.getService(
                ctx, 0,
                Intent(ctx, TurnService::class.java).setAction(CANCEL),
                flags,
            ),
        ).build(),
    )
    return builder.build()
}

class TurnService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var updates: Job? = null
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val container = (application as cn.jkp.qingji.QingjiApplication).container
        if (intent?.action == CANCEL) {
            container.turnCoordinator.stop()
            stopSelf()
            return START_NOT_STICKY
        }
        val cid = intent?.getStringExtra(DEEP_LINK_CHAT_ID) ?: return START_NOT_STICKY
        fun report(step: Int) = startForeground(
            FOREGROUND,
            agentTurnNotification(this, cid, "轻记正在处理第 $step 步", true, container.deepLinks),
        )
        report(1)
        updates?.cancel()
        updates = scope.launch {
            container.turns.latest(cid).collect { turn ->
                if (turn != null && turn.status == "running") report(turn.roundCount + 1)
            }
        }
        container.turnCoordinator.ready()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
