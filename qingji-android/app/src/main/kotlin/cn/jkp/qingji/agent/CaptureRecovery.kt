package cn.jkp.qingji.agent

import android.content.Context
import android.net.*
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.settings.aiEnabled
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge

/** 仅 App 可见期间监听网络变化。每次恢复按队列顺序处理一次，没有后台轮询。 */
internal class CaptureRecovery(
    private val ctx: Context,
    private val turnCoordinator: TurnCoordinator,
    private val agentProvider: () -> AgentRuntime,
) : ConnectivityManager.NetworkCallback() {
    private val network = ctx.getSystemService(ConnectivityManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var drain: Job? = null
    private var online = false

    fun start() = network.registerDefaultNetworkCallback(this)

    fun close() {
        network.unregisterNetworkCallback(this)
        scope.cancel()
    }

    override fun onLost(network: Network) = availability(false)

    override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
        availability(capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
    }

    private fun availability(available: Boolean) {
        scope.launch {
            if (available == online) return@launch
            online = available
            // 等待确认期间也可能再次断网。下次联网需要重新获取队列快照。
            drain?.cancel()
            if (available) drain = launch {
                try { recover() } catch (e: CancellationException) { throw e }
                catch (_: Exception) { agentProvider().repo.warning.value = "离线归纳恢复失败，请稍后重试" }
            }
        }
    }

    private suspend fun recover() {
        val agent = agentProvider()
        recoverCaptures(agent.repo, awaitIdle = { turnCoordinator.active.first { it == null } }) { row ->
            if (!ctx.aiEnabled.first() || !turnCoordinator.visible || turnCoordinator.active.value != null) return@recoverCaptures
            turnCoordinator.start(row) { agent.run(row.conversationId, row.id, it) }
        }
    }
}

/** 一次联网只尝试每条原文一次。等待确认时可先恢复其他会话，确认结束后再继续。 */
internal suspend fun recoverCaptures(
    repo: TurnRepository,
    awaitIdle: suspend () -> Unit = {},
    run: suspend (SessionTurn) -> Unit,
) {
    awaitIdle()
    val deferred = repo.pending().associateBy { it.deferredCaptureId }
    val remaining = repo.queue().first().filter { it.failReason?.contains("网络") == true }
        .mapNotNull { deferred[it.id] }.toMutableList()
    while (remaining.isNotEmpty()) {
        val pending = repo.pending()
        remaining.retainAll(pending.toSet())
        if (remaining.isEmpty()) return
        val busy = pending.filter { it.active }.mapTo(mutableSetOf()) { it.conversationId }
        val next = remaining.firstOrNull { it.conversationId !in busy }
        if (next == null) {
            val blocked = remaining.map { it.conversationId }.distinct()
            blocked.map(repo::latest).merge().first { it?.active != true }
        } else {
            remaining.remove(next)
            run(next)
        }
        awaitIdle()
    }
}
