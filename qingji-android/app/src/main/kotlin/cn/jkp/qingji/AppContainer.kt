package cn.jkp.qingji

import cn.jkp.qingji.ui.components.deletion.DeleteFeedback
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import cn.jkp.qingji.agent.AgentRuntime
import cn.jkp.qingji.agent.TurnCoordinator
import cn.jkp.qingji.agent.interaction.InteractionCoordinator
import cn.jkp.qingji.core.DeepLinkIntents
import cn.jkp.qingji.data.activity.ActivityRepository
import cn.jkp.qingji.data.conversation.InteractionRepository
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.database.SessionBackup
import cn.jkp.qingji.data.idea.IdeaRepository
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.data.ledger.LedgerTotals
import cn.jkp.qingji.data.search.SearchRepository
import cn.jkp.qingji.data.settings.HeatScopeStore
import cn.jkp.qingji.data.settings.WeekViewStore
import cn.jkp.qingji.data.settings.LastChatStore
import cn.jkp.qingji.data.settings.LlmKeyStore
import cn.jkp.qingji.data.settings.LlmRepository
import cn.jkp.qingji.data.settings.agentSettings
import cn.jkp.qingji.data.settings.confirmKey
import cn.jkp.qingji.data.task.TaskRepository
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.domain.time.TimeProvider
import cn.jkp.qingji.ui.chat.ChatSnapshotCache
import cn.jkp.qingji.ui.tasks.TasksSnapshotCache
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 进程级概览快照：切回「我的」首帧直接渲染，消除重订阅 Flow 的闪烁与跳动；
 * 由 AppContainer 持有，生命周期与容器一致，可随新容器在测试中重置。
 */
class OverviewCache {
    var ideaCount: Int? = null
    var heatScope: String? = null
    var heatCounts: Map<LocalDate, Int> = emptyMap()
    var ledgerMonth: YearMonth? = null
    var ledgerTotals: LedgerTotals? = null
}

/** 组合根：惰性装配数据库、Repository、Agent 运行时与回合协调器，冷启动不增加主线程开销。 */
class AppContainer(
    val appContext: Context,
    val timeProvider: TimeProvider = SystemTimeProvider,
    val deepLinks: DeepLinkIntents = MainDeepLinkIntents,
    databaseFactory: (Context) -> QingjiDatabase = { QingjiDatabase.getInstance(it) },
) {
    val database: QingjiDatabase by lazy { databaseFactory(appContext).also { db ->
        db.sessions.invalidate = { id -> if (id == null) chatSnapshots.clear() else chatSnapshots.remove(id) }
    } }
    internal val restoreState = MutableStateFlow(RestoreState.Ready)
    val backup by lazy {
        SessionBackup(database, { snapshotSettings() }, { restoreSettings(it) }) { applying, failed ->
            restoreState.value = when {
                failed -> RestoreState.Retry
                applying -> RestoreState.Applying
                else -> RestoreState.Ready
            }
        }
    }
    val tasks: TaskRepository by lazy { TaskRepository(database, timeProvider) }
    val ledger: LedgerRepository by lazy { LedgerRepository(database, timeProvider) }
    val ideas: IdeaRepository by lazy { IdeaRepository(database, timeProvider) }
    val activity: ActivityRepository by lazy { ActivityRepository(database, timeProvider) }
    val search: SearchRepository by lazy { SearchRepository(database, timeProvider) }
    val llm: LlmRepository by lazy { LlmRepository(database, LlmKeyStore(appContext), timeProvider) }
    val turns: TurnRepository by lazy { TurnRepository(database, timeProvider) }
    val interactions: InteractionRepository by lazy { InteractionRepository(database, timeProvider) }
    val proposals: ProposalRepository by lazy {
        ProposalRepository(database, timeProvider) { appContext.agentSettings.data.first()[confirmKey] ?: true }
    }
    val interactionCoordinator: InteractionCoordinator by lazy {
        InteractionCoordinator(database, timeProvider, proposals)
    }
    val lastChatStore: LastChatStore by lazy { LastChatStore(appContext) }
    val heatScopeStore: HeatScopeStore by lazy { HeatScopeStore(appContext) }
    internal val weekViewStore by lazy { WeekViewStore() }
    internal val deleteFeedback by lazy { DeleteFeedback() }
    val overviewCache: OverviewCache by lazy { OverviewCache() }
    internal val chatSnapshots by lazy { ChatSnapshotCache() }
    internal val taskSnapshots by lazy { TasksSnapshotCache() }
    val turnCoordinator: TurnCoordinator by lazy { TurnCoordinator(appContext, turns, deepLinks) }
    val agentRuntime: AgentRuntime by lazy {
        AgentRuntime(
            ctx = appContext,
            tasks = tasks,
            ledger = ledger,
            ideas = ideas,
            activity = activity,
            search = search,
            settings = llm,
            turns = turns,
            proposals = proposals,
            interactions = interactions,
            coordinator = interactionCoordinator,
        )
    }

    // 对话页进程级一次性回填与组件修复标记；归容器所有，避免跨测试静态污染。
    val legacyBackfilled = AtomicBoolean(false)
    val repairedWidgets: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** 测试或后台预热可直接打开数据库。 */
    suspend fun warmUpDatabase() {
        try {
            turns.ready()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            // 会话入口会再次尝试初始化。不要让后台预热失败导致应用退出。
            turns.warning.value = "会话未能初始化，请检查可用空间后重试"
        }
    }
}

val LocalAppContainer = staticCompositionLocalOf<AppContainer?> { null }

/**
 * 读取当前组合的容器：MainActivity 通过 LocalAppContainer 注入；
 * 单独测试页面时回退到 QingjiApplication 的应用级容器；预览模式没有容器。
 */
@Composable
fun rememberAppContainer(): AppContainer? {
    LocalAppContainer.current?.let { return it }
    if (LocalInspectionMode.current) return null
    val context = LocalContext.current
    return remember(context) {
        (context.applicationContext as? QingjiApplication)?.container
    }
}

/** 非预览页面使用的容器；缺失说明组合根未装配。 */
@Composable
fun requireAppContainer(): AppContainer =
    requireNotNull(rememberAppContainer()) { "AppContainer 未装配：请在 MainActivity 提供 LocalAppContainer" }
