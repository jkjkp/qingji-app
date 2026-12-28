package cn.jkp.qingji.agent

import android.content.Context
import cn.jkp.qingji.reminder.reminderStatus
import cn.jkp.qingji.agent.interaction.InteractionCoordinator
import cn.jkp.qingji.agent.loop.CaptureModel
import cn.jkp.qingji.agent.loop.LiveModel
import cn.jkp.qingji.agent.loop.TurnLoop
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.askTool
import cn.jkp.qingji.agent.tools.readTools
import cn.jkp.qingji.agent.tools.writeTools
import cn.jkp.qingji.data.activity.ActivityRepository
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.conversation.InteractionRepository
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.conversation.isV3
import cn.jkp.qingji.data.conversation.bindModel
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.idea.IdeaRepository
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.data.search.SearchRepository
import cn.jkp.qingji.data.settings.CurrentSelection
import cn.jkp.qingji.data.settings.LlmRepository
import cn.jkp.qingji.data.settings.aiEnabled
import cn.jkp.qingji.data.task.TaskRepository
import kotlinx.coroutines.flow.first
import org.json.JSONObject

/** 模型回合执行器：依赖由 AppContainer 统一装配，不在内部创建数据库与仓库。 */
class AgentRuntime(
    private val ctx: Context,
    private val tasks: TaskRepository,
    private val ledger: LedgerRepository,
    private val ideas: IdeaRepository,
    private val activity: ActivityRepository,
    private val search: SearchRepository,
    private val settings: LlmRepository,
    private val turns: TurnRepository,
    val proposals: ProposalRepository,
    val interactions: InteractionRepository,
    val coordinator: InteractionCoordinator,
) {
    val repo: TurnRepository = turns
    internal val diagnostics = ConversationDiagnostics()

    private suspend fun describe(row: SessionTurn) {
        val cid = row.conversationId
        if (!diagnostics.enabled(cid)) return
        try {
            val draft = proposals.pendingDrafts(cid).singleOrNull { !it.suspended }
            val last = turns.after(cid, (turns.lastSeq(cid)-4).coerceAtLeast(0))
                .lastOrNull { it.role=="assistant" && it.content!=null }
            diagnostics.outcome(row,draft,last?.content)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { /* 诊断不可用不影响业务结果 */ }
    }

    private val tools = ToolRegistry(
        readTools(
            tasks,
            ledger,
            search,
            ideas = ideas,
            activity = activity,
        ) + writeTools() + listOf(askTool()),
    )

    private suspend fun params(): Pair<CurrentSelection, String> {
        settings.ensureReady()
        val selection = requireNotNull(settings.observeCurrent().first()) { "请在设置中选择 AI 模型" }
        return selection to agentTurnParams(
            selection.provider.providerKey,
            selection.model.maxContext,
            selection.model.toolSupport,
        )
    }

    // 验收未完成前仅调试包的新输入启用 V3。恢复时始终按已有回合的版本读取。
    internal val newConversationProtocol = (ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0

    suspend fun begin(
        text: String, cid: String?, reference: DraftReference? = null, suggestion: Boolean = false,
    ): SessionTurn {
        if (!newConversationProtocol) {
            val (selection,raw) = params()
            val legacy = JSONObject(raw).put("draftProtocol",2).toString()
            if (cid!=null) diagnostics.input(cid,text,reference)
            return ConversationIntake(turns,proposals).start(text,cid,selection.model.modelKey,
                selection.provider.baseUrl,legacy,reference).also { if (it.detachedDraft || it.status=="terminal") describe(it) }
        }
        val options = JSONObject(unboundParams())
        if (suggestion) options.put("inputSource","suggestion")
        val turn = ConversationIntake(turns,proposals).start(text,cid,"","",options.toString(),reference)
        diagnostics.received(turn,reference!=null)
        return turn
    }

    private fun unboundParams() = JSONObject(agentTurnParams("",null,"unknown"))
        .put("zone",java.time.ZoneId.systemDefault().id).put("clientMessageId",java.util.UUID.randomUUID().toString()).toString()

    internal suspend fun beginOption(card: SessionInteraction, option: String) =
        coordinator.answerQuestion(card,option,"","",unboundParams())

    /** 配置在消息已持久化后绑定。切换所选模型时从原话重建，不重放旧工具对。 */
    private suspend fun bind(row: SessionTurn): SessionTurn {
        val selected = try {
            settings.ensureReady()
            settings.observeCurrent().first()
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { null }
        if (selected == null) {
            if (row.roundCount==0 && row.resumeMessageId==null)
                return repo.defer(row,"请在设置中选择 AI 模型后重试")
            return repo.checkpoint(row,"waiting_user",error="请在设置中选择 AI 模型后继续")
        }
        val p = JSONObject(row.params!!)
        p.put("provider",selected.provider.providerKey).put("max",selected.model.maxContext ?: 65536L)
            .put("support",selected.model.toolSupport)
        return repo.bindModel(row,selected.model.modelKey,selected.provider.baseUrl,p)
    }

    internal suspend fun review(cid: String, action: cn.jkp.qingji.domain.interaction.ReviewAction): SessionTurn {
        // 本地复核不依赖模型配置，不沿用先前的工具参数或权限。
        val last=requireNotNull(repo.latest(cid).first()) { "原会话已不可用" }
        require(!last.active) { "请先结束当前操作" }
        if (newConversationProtocol && action.request().getBoolean("preview")) {
            val options = JSONObject(unboundParams()).put("titlePreview",JSONObject(action.query))
            return repo.start(action.mode.label+"账目标题","","",options.toString(),cid)
        }
        val settings=JSONObject().put("localReview",action.request())
        return repo.start(action.mode.label+"账目标题",last.model,last.endpoint,settings.toString(),cid)
    }

    /** 交互回复已经落库成用户消息，为它开启回合，不再重复插入同一句话。 */
    suspend fun resume(cid: String, message: Long): SessionTurn {
        val (selection, raw) = params()
        val params = JSONObject(raw).put("draftProtocol",2).toString()
        return repo.resumeAt(cid, message, selection.model.modelKey, selection.provider.baseUrl, params)
    }

    suspend fun run(cid: String, id: Long, emit: (String) -> Unit): SessionTurn {
        check(ctx.aiEnabled.first())
        val saved = repo.turn(cid,id)
        if (saved.status=="terminal" || saved.detachedDraft) return saved
        val row = if (saved.isV3 && proposals.ofTurn(cid,id).isEmpty()) {
            val bound = bind(saved)
            if (bound.status != "running") {
                diagnostics.localAction(repo,cid,id)
                return bound
            }
            bound
        } else saved
        val params = JSONObject(row.params!!)
        val network = ctx.getSystemService(android.net.ConnectivityManager::class.java)
        if (!row.isV3 && params.has("capture") && row.roundCount == 0 && !proposals.waiting(cid, id)) {
            val selected = checkNotNull(settings.observeCurrent().first())
            if (params.getString("provider") != selected.provider.providerKey || row.endpoint != selected.provider.baseUrl ||
                selected.model.modelKey != row.model)
                return repo.checkpoint(row, "waiting_user", error = "模型已切换，请切回原模型后继续归纳")
            repo.retry(row, row.model, row.endpoint, params)
        }
        val categories = ledger.observeCategories().first().filterNot { it.isDeleted }.map { it.name }
        val capture = CaptureModel(LiveModel(settings,observe=diagnostics::model), categories)
        val model = LiveModel(settings, categories, diagnostics::model)
        if (row.isV3 && row.status=="running" && proposals.ofTurn(cid,id).isEmpty()) emit("正在处理…")
        return TurnLoop(repo, tools, model, proposals, fallback = capture, answerReview = model,
            delivery = ctx::reminderStatus, offline = network.activeNetwork == null, trace = if (diagnostics.enabled(cid)) diagnostics::trace else null)
            .run(cid, id).also { if (!it.isV3) describe(it) }
    }
}
