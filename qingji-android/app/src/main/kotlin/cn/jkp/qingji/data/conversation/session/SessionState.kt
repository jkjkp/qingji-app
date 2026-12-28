package cn.jkp.qingji.data.conversation.session

/** 仅在会话锁内使用。未通过整组验证或未落盘的实例由存储层直接丢弃。 */
internal class SessionState(val id: String, val createdAt: Long) {
    var provisionalTitle = false
        private set
    var title: String? = null
        private set
    var preview: String? = null
        private set
    var lastActiveTime = createdAt
        private set
    var updatedAt = createdAt
        private set
    var offset = 0L
    var lastTxId: String? = null
    val commits = mutableMapOf<String, String>()
    val bodies = MessageBodies()
    private val history = ArrayList<Long>()
    val historySize get() = history.size
    val summaryCount get() = messages.size - history.size
    var historyEpoch = Any()
        private set
    var interactionEpoch = Any()
        private set
    var proposalEpoch = Any()
        private set

    // 位置从最早一条非摘要开始，只追加。按区间逆序读取，不扫描窗口外的消息。
    fun historyIndex(id: Long) = history.binarySearch(id)

    fun historyRange(from: Int, until: Int): List<SessionMessage> =
        bodies.read(List(until - from) { messages.getValue(history[until - 1 - it]) })

    fun recent(limit: Int) = historyRange((historySize - limit).coerceAtLeast(0), historySize)

    fun restorePreview(row: SessionMessage?) {
        if (row != null) preview = row.content
    }

    val messages = linkedMapOf<Long, SessionMessage>()
    val turns = linkedMapOf<Long, SessionTurn>()
    private val activeIds = linkedSetOf<Long>()
    private val resumeOwners = mutableMapOf<Long, Long>()
    private val deferredIds = mutableSetOf<Long>()
    private var firstDeferred: Long? = null
    val activeTurn get() = activeIds.firstOrNull()?.let(turns::get)
    val pendingTurn: SessionTurn?
        get() {
            activeTurn?.let { return it }
            if (deferredIds.isEmpty()) return null
            // 重试可能让旧回合重新排队。按最初插入顺序选择，不能按重试顺序。
            if (firstDeferred == null) firstDeferred = turns.keys.first { it in deferredIds }
            return turns[firstDeferred]
        }
    private val widgetCandidates = ArrayList<Long>()
    fun unregisteredWidgets() = widgetCandidates.asReversed().asSequence()
        .map(messages::getValue).filterNot { it.isCompacted || hasInteraction(it.id) }

    private val interactionMessages = mutableSetOf<Long>()
    fun hasInteraction(messageId: Long) = messageId in interactionMessages
    val proposals = linkedMapOf<Long, SessionProposal>()
    val interactions = linkedMapOf<Long, SessionInteraction>()
    var pending: IntentEvent? = null
        private set
    val settled = mutableSetOf<String>()
    private val actions = mutableSetOf<String>()
    private val responses = mutableMapOf<String, Long>()
    private val requests = mutableMapOf<String, Long>()
    private val blocks = mutableMapOf<Pair<Long, String>, Long>()
    var lastSeq = 0L
        private set
    var maxMessage = 0L
        private set
    var maxTurn = 0L
        private set
    var maxInteraction = 0L
        private set
    var maxProposal = 0L
        private set

    fun applyEvent(event: SessionEvent) {
        when (event) {
            is Rename -> {
                provisionalTitle = event.provisional
                title = event.title
                updatedAt = event.updateTime
            }
            is Touch -> {
                lastActiveTime = event.lastActiveTime
                updatedAt = event.updateTime
            }
            is Compact -> {
                historyEpoch = Any()
                messages.replaceAll { _, row ->
                    if (!row.isCompacted && (row.seq <= event.throughSeq || row.kind == "summary"))
                        row.copy(isCompacted = true) else row
                }
            }
            is SessionMessage -> {
                require(event.conversationId == id && event.id > maxMessage && event.seq > lastSeq)
                event.actionKey?.let { require(actions.add(it)) }
                messages[event.id] = event
                if (event.kind != "summary") history.add(event.id)
                if (event.role == "assistant" && event.kind != "execution_result" &&
                    event.kind != "interaction_response" && bodies.mayHaveWidget(event)) widgetCandidates.add(event.id)
                maxMessage = event.id
                lastSeq = event.seq
                if (event.role == "user") preview = event.content
            }
            is SessionTurn -> {
                require(event.conversationId == id && event.id > 0)
                event.resumeMessageId?.let { message ->
                    val original = messages.getValue(message)
                    require(original.role == "user")
                    require(resumeOwners.getOrPut(message) { event.id } == event.id)
                    if (original.turnId != event.id) {
                        historyEpoch = Any()
                        messages[message] = original.copy(turnId = event.id)
                    }
                }
                turns[event.id]?.resumeMessageId?.takeIf { it != event.resumeMessageId }?.let(resumeOwners::remove)
                if (event.active) activeIds.add(event.id) else activeIds.remove(event.id)
                if (event.deferredCaptureId != null) {
                    if (deferredIds.add(event.id)) firstDeferred = null
                } else if (deferredIds.remove(event.id) && firstDeferred == event.id) firstDeferred = null
                turns[event.id] = event
                maxTurn = maxOf(maxTurn, event.id)
            }
            is SessionProposal -> {
                require(event.conversationId == id && event.id > 0)
                val previous = proposals[event.id]
                require(previous == null || previous.requestId == event.requestId)
                require(requests.getOrPut(event.requestId) { event.id } == event.id)
                proposalEpoch = Any()
                proposals[event.id] = event
                maxProposal = maxOf(maxProposal, event.id)
            }
            is SessionInteraction -> {
                require(event.conversationId == id && event.id > 0)
                val previous = interactions[event.id]
                if (previous != null) {
                    require(previous.messageId == event.messageId && previous.blockId == event.blockId)
                    require(previous.responseKey == null || previous.responseKey == event.responseKey)
                    require(previous.revision <= event.revision)
                }
                require(blocks.getOrPut(event.messageId to event.blockId) { event.id } == event.id)
                event.responseKey?.let { require(responses.getOrPut(it) { event.id } == event.id) }
                interactionEpoch = Any()
                interactionMessages.add(event.messageId)
                interactions[event.id] = event
                maxInteraction = maxOf(maxInteraction, event.id)
            }
            is IntentEvent -> {
                sessionUuid(event.operationId)
                require(pending == null && event.operationId !in settled)
                pending = event
            }
            is Settled -> {
                require(pending?.operationId == event.operationId && settled.add(event.operationId))
                pending = null
            }
        }
    }

    // 同组内可能先写消息再写引用它的交互，也可能先记录回合快照。
    fun validate(events: List<SessionEvent>) {
        require(events.isNotEmpty())
        require(activeIds.size <= 1)
        for (event in events) when (event) {
            is SessionMessage -> {
                event.turnId?.let { require(it in turns) }
                event.replyToMessageId?.let { require(it in messages) }
                event.interactionId?.let { require(it in interactions) }
            }
            is SessionProposal -> event.turnId?.let { require(it in turns) }
            is SessionInteraction -> {
                require(event.messageId in messages)
                event.turnId?.let { require(it in turns) }
                event.responseMessageId?.let { require(it in messages) }
                event.supersededBy?.let { require(it in interactions) }
            }
            is IntentEvent -> event.turnId?.let { require(it in turns) }
            else -> Unit
        }
    }
}

internal class SessionTransaction(val state: SessionState) {
    val events = mutableListOf<SessionEvent>()

    fun record(event: SessionEvent) {
        state.applyEvent(event)
        events.add(event)
    }

    fun insert(row: SessionMessage): Long = (state.maxMessage + 1).also {
        record(row.copy(id = it, seq = state.lastSeq + 1))
    }

    fun insert(row: SessionTurn): Long = (state.maxTurn + 1).also { record(row.copy(id = it)) }
    fun insert(row: SessionInteraction): Long = (state.maxInteraction + 1).also { record(row.copy(id = it)) }
    fun insert(row: SessionProposal): Long = (state.maxProposal + 1).also { record(row.copy(id = it)) }
}
