package cn.jkp.qingji.ui.chat

import cn.jkp.qingji.data.conversation.isInlineQuestion
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.requireAppContainer
import cn.jkp.qingji.data.conversation.session.ChatWindow
import cn.jkp.qingji.ui.components.*
import cn.jkp.qingji.ui.navigation.RecordTarget
import cn.jkp.qingji.ui.theme.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

/** 记录详情与会话历史都是全屏二级页，只有普通对话页显示底栏。 */
internal fun chatAtRoot(kind: String, history: Boolean): Boolean = kind.isEmpty() && !history

@Composable fun StoredChatScreen(
    modifier: Modifier = Modifier,
    initial: String? = null,
    onAtRootChange: (Boolean) -> Unit = {},
    detailHost: @Composable (RecordTarget, onClose: () -> Unit) -> Unit = { _, _ -> },
) {
    val container = requireAppContainer()
    val ctx = LocalContext.current.applicationContext
    val agent = container.agentRuntime
    val coordinator = container.turnCoordinator
    val repo = agent.repo
    // 切标签或切会话时先用上次快照渲染首帧；新数据仍由 Room Flow 回来覆盖。
    val snapshots = container.chatSnapshots
    val state = rememberSaveable(initial, saver = ChatStateHolder.Saver) { ChatStateHolder(initial) }
    val lastChat = container.lastChatStore
    val cid = state.selected
    val queued by remember(repo) { repo.pendingCount() }.collectAsState(snapshots.pendingCount)
    LaunchedEffect(queued) { snapshots.pendingCount = queued }
    LaunchedEffect(repo) {
        val requested = state.selected
        try {
            val selected = repo.select(requested, lastChat.id.first())
            if (state.selected == requested) state.selected = selected
            state.restoredSession = true
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { state.error = "会话读取失败，请稍后再试" }
    }
    LaunchedEffect(cid, state.restoredSession) {
        if (state.restoredSession && cid.isNotEmpty()) lastChat.set(cid)
    }
    val cached = remember(cid) { snapshots.get(cid) }
    // 详情分支提前返回时仍持有列表，切换会话或重建时按消息 ID 恢复。
    val saved = remember(cid) { state.savedPosition(cid) }
    var limit by rememberSaveable(cid) { mutableIntStateOf(saved?.getInt("limit") ?: cached?.limit ?: 40) }
    val snapshot = cached?.takeIf { it.limit == limit }
    val list = key(cid) { rememberLazyListState() }
    val followState = rememberSaveable(cid) { mutableStateOf(saved?.getBoolean("bottom") ?: true) }
    var following by followState
    val pagePosition = remember(cid) { mutableStateOf<Pair<Long,Int>?>(null) }
    val owner = key(cid) { rememberCoroutineScope() }
    val pager = remember(cid,repo) {
        val reader=ChatWindow()
        HistoryPager(cid,owner,limit,
            anchor = {
                if (following) null else list.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull { it.key as? Long }
                    ?: state.savedPosition(cid)?.getLong("message")
            },
            read = { end, size, anchor -> repo.historyPage(cid,end,size,anchor,reader) },
            publish = { result, way ->
                // 读盘期间可以继续滑动。用发布前最后可见的正文作锚点，避开固定的分页表头。
                if (way==Direction.Earlier || way==Direction.Later) {
                    pagePosition.value=list.readingAnchor()
                } else if (way==Direction.Latest) pagePosition.value=null
                limit = result.depth
                snapshots.put(cid,ChatSnapshotCache.Snapshot(limit,result.data.map { it.row },
                    result.chat.entries,result.slice.summaries))
                if (way==Direction.Latest) following=true
            })
    }
    DisposableEffect(pager) { onDispose { pager.cancel() } }
    LaunchedEffect(pager) {
        if (cid.isNotEmpty()) repo.historyUpdates(cid).collect { pager.updated() }
    }
    fun rememberPosition() {
        val atTail=!pager.newer && (following || !list.canScrollForward)
        state.rememberPosition(cid, list, limit, atTail)
        following=atTail
    }
    val window = pager.window
    val slice = window?.slice
    val interactions = slice?.interactions.orEmpty()
    val turn = slice?.turn
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val storageWarning by repo.warning.collectAsState()
    LaunchedEffect(storageWarning) {
        storageWarning?.let { snackbar.showSnackbar(it); repo.warning.compareAndSet(it, null) }
    }
    val turns = remember(agent, coordinator, state, scope, snackbar) {
        ChatTurnActions(ctx, agent, coordinator, state, scope, snackbar)
    }
    if (turns.diagnosticSession==cid) ChatDiagnostics(cid,agent.diagnostics) { turns.diagnosticSession=null }
    val activeTurn by coordinator.active.collectAsState()
    val currentOnAtRootChange by rememberUpdatedState(onAtRootChange)
    LaunchedEffect(state.detailKind, state.history) {
        currentOnAtRootChange(chatAtRoot(state.detailKind, state.history))
    }
    // 切后台前先放掉焦点，否则回到应用时系统会按上次的输入会话重新弹出输入法。
    val focusManager = LocalFocusManager.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) focusManager.clearFocus() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val busy = turns.busy || activeTurn != null
    if (state.detailOpen) {
        BackHandler { state.closeDetail() }
        Box(modifier) {
            val target = state.detailTarget()
            if (target != null) detailHost(target) { state.closeDetail() }
        }
        return
    }
    val chat = window?.chat?.entries ?: snapshot?.entries.orEmpty()
    val hasEarlier = window?.earlier==true
    val question = interactions.lastOrNull { !it.isInlineQuestion && it.decisionStatus == "pending" && it.type in setOf("choice", "input") }
    LaunchedEffect(cid, question?.id) { state.amountQuestion = null }
    val blocked = interactions.any { it.decisionStatus=="pending" && it.blocking }
    fun latest() {
        if (!pager.canLoad || pager.newer) pager.load(Direction.Latest)
        following = true
    }
    val drafts = remember(cid, interactions, slice?.cards) { slice?.chatDrafts(cid).orEmpty() }
    val reviews = remember(cid) { ProposalReviewState() }
    val currentDrafts = rememberUpdatedState(drafts)
    val actions = remember(turns, cid, list, followState) {
        turns.forSession(cid, ::latest, ::rememberPosition,reviews=reviews) { currentDrafts.value }
    }
    LaunchedEffect(cid) {
        if (!busy) {
            if (container.legacyBackfilled.compareAndSet(false, true)) {
                runCatching { agent.interactions.backfillLegacy() }
                    .onFailure { container.legacyBackfilled.set(false) }
            }
            if (cid.isNotEmpty() && container.repairedWidgets.add(cid)) {
                runCatching { agent.interactions.repairWidgets(cid) }
                    .onFailure { container.repairedWidgets.remove(cid) }
            }
            try {
                agent.coordinator.recover()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                state.error = "恢复会话失败，请稍后重试"
            }
        }
    }
    if (state.history) {
        ChatHistoryHost(state, repo, snapshots, busy)
        return
    }
    LaunchedEffect(state.error) {
        if (state.error.isNotBlank() && (pager.newer || !following)) snackbar.showSnackbar(state.error)
    }
    val newer = pager.newer
    val atStart = window!=null && !hasEarlier && chat.isNotEmpty() && slice!!.total>40
    val laterStatus = pager.direction in setOf(Direction.Later,Direction.Latest,Direction.Refresh) &&
        chat.isNotEmpty() && pager.status!=PageStatus.Idle
    val earlierStatus = hasEarlier || atStart || (!laterStatus && pager.status!=PageStatus.Idle)
    val headers = listOf(queued > 0, earlierStatus).count { it }
    val showContinue = !busy && turn?.conversationId == cid && turn.status != "terminal" && !turn.detachedDraft &&
        interactions.none { it.turnId == turn.id && it.decisionStatus == "pending" }
    // 终止回合的错误只存在回合行上，不显示就会像模型没回复；附原文重发比让用户重打更省事。
    val showFailure = !busy && turn?.conversationId == cid && turn.status == "terminal" &&
        !turn.lastError.isNullOrBlank()
    val endIndex = headers + chat.size + (if (laterStatus) 1 else 0) + (if (busy || showContinue || showFailure) 1 else 0) +
        (if (state.error.isNotEmpty()) 1 else 0)
    val height = rememberSaveable { mutableIntStateOf(0) }
    var composerHeightPx by height
    ChatScrollEffects(
        cid, state, list, chat, headers, endIndex, hasEarlier, coordinator.partial,
        followState, newer, pager, window, pagePosition,
    )
    Box(modifier) {
    Column(Modifier.fillMaxSize()) {
        val currentTitle = key(cid) {
            if (cid.isEmpty()) "" else {
                val title by remember(repo) { repo.title(cid) }.collectAsState(snapshots.title(cid))
                LaunchedEffect(title) { snapshots.rememberTitle(cid, title.orEmpty()) }
                title.orEmpty()
            }
        }
        ChatTopBar(
            title = currentTitle.ifBlank { "对话" },
            busy = busy,
            listState = list,
            onOpenHistory = { rememberPosition(); state.history = true },
            onNewChat = { rememberPosition(); state.selected = ""; state.draft = ""; state.error = "" },
        )
        // 悬浮输入胶囊叠加在消息视口底部且外围透明，列表按胶囊实测高度补足底部留白。
        val composerHeight = with(LocalDensity.current) { composerHeightPx.toDp() }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            MessageViewport(
                list = list,
                hasMessages = chat.isNotEmpty(),
                modifier = Modifier.fillMaxSize(),
                bottomInset = composerHeight,
                followsLatest = following,
                jump = if (newer) ::latest else null,
                snackbar = snackbar,
            ) {
                if (queued > 0) item {
                    TextButton({ scope.launch {
                        val pending = repo.firstPendingConversation()
                        if (pending != null && !busy) state.selected = pending
                    } }) { Text("待归纳 $queued 条 · 查看", fontWeight = SecondaryActionWeight) }
                }
                if (earlierStatus) item(key = "chat-earlier") { HistoryStatus(pager,atStart,passive=laterStatus) }
                if (chat.isEmpty() && state.restoredSession && (cid.isEmpty() ||
                    (window!=null && !hasEarlier && !newer && pager.canLoad))) item {
                    Text("把琐事放下，\n从一句话开始。",style=MaterialTheme.typography.headlineMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("午饭花了 25", "明天上午 10 点开会", "记一个想法：周末去爬山").forEach { hint ->
                            QingjiOutlinedButton(hint, { state.draft = hint })
                        }
                    }
                }
                itemsIndexed(chat, key = { _, it -> it.id }, contentType = { _, it -> it.role }) { index, message ->
                    CompositionLocalProvider(LocalProposalReview provides reviews) {
                        ChatMessageItem(message, busy, blocked, actions, leadingTurnGap = index > 0 && message.user && message.replyTo == null)
                    }
                }
                if (laterStatus) item(key = "chat-later") { HistoryStatus(pager,false) }
                if (busy) item(key = "chat-streaming") { ReplyWaitingDots() }
                val active = turn?.takeIf { it.conversationId==cid }
                if (showContinue && active != null) item {
                    PausedTurn(active, { turns.resume(active, ::latest) }, { turns.endPause(active) })
                }
                if (showFailure && active != null) item(key = "chat-failure") {
                    Text(active.lastError.orEmpty(), color = MaterialTheme.colorScheme.error)
                    val original = window.data.asSequence().map { it.row }.firstOrNull {
                        it.turnId == active.id && it.role == "user" && it.kind == "message"
                    }?.content
                    if (!original.isNullOrBlank()) TextButton({ actions.retryOriginal(active.id,original) }) { Text("重新回答") }
                }
                if (state.error.isNotEmpty()) item { Text(state.error,color=MaterialTheme.colorScheme.error) }
            }
            // 一体化白底细描边悬浮输入胶囊，外围透明。输入状态收在独立组件内，打字不重组整页。
            ChatComposer(
                readDraft = { state.draft },
                onDraftChange = { state.draft = it },
                busy = busy,
                canSend = (turn?.status ?: "terminal") in setOf("terminal", "waiting_user"),
                hasPendingInteraction = blocked,
                answering = question != null,
                amount = interactions.any { it.id==state.amountQuestion && it.decisionStatus=="pending" },
                amountFocusRequest = state.amountFocusRequest,
                onTextMode = { state.amountQuestion = null },
                canInterrupt = activeTurn == (cid to turn?.id) && !turns.busy,
                onSend = actions.composeMessage,
                reference = state.reference,
                drafts = drafts,
                clearReference = { state.reference = null },
                onStop = turns::stop,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .onSizeChanged { composerHeightPx = it.height }
                    .onGloballyPositioned { reviews.composerTop = it.boundsInWindow().top }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
    }
}
