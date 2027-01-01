package cn.jkp.qingji.ui.chat

import cn.jkp.qingji.domain.interaction.CURRENT_PROTOCOL
import cn.jkp.qingji.domain.interaction.historicalAssistantText
import cn.jkp.qingji.domain.interaction.recordName
import cn.jkp.qingji.agent.structured.DisplayBlock
import cn.jkp.qingji.agent.structured.DisplayMessage
import cn.jkp.qingji.agent.structured.ModelBlock
import cn.jkp.qingji.agent.structured.RenderCatalog
import cn.jkp.qingji.agent.structured.StructuredSnapshots
import cn.jkp.qingji.data.conversation.hasQuestionProtocol
import cn.jkp.qingji.data.conversation.isInlineQuestion
import cn.jkp.qingji.data.conversation.QuestionDefinition
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.domain.interaction.LocalWidget
import org.json.JSONObject

// 完整输入作为键，避免跨会话重复 ID 和哈希碰撞。最小计费限制条目数为 128。
private class ParseCache<T>(budget: Int) : android.util.LruCache<String, T>(budget) {
    private val minimum = budget / 128
    override fun sizeOf(key: String, value: T) = maxOf(minimum, 256 + 4 * key.length)
}

private val snapshotCache = ParseCache<StructuredSnapshots.Snapshot>(2 * 1024 * 1024)
private val widgetCache = ParseCache<LocalWidget.Companion.Parsed>(512 * 1024)
private val itemsCache = ParseCache<List<ProposalItem>>(512 * 1024)

internal fun clearChatParsers() {
    snapshotCache.evictAll()
    widgetCache.evictAll()
    itemsCache.evictAll()
}

private fun SessionMessage.recordLink(): RecordLink? {
    val raw = payload ?: return null
    if (role!="assistant" || kind!="message" || !raw.contains("recordLink")) return null
    val item = runCatching { JSONObject(raw) }.getOrNull() ?: return null
    val target = item.optLong("recordLink").takeIf { it>0 } ?: return null
    return when (item.optString("recordType")) {
        "task" -> RecordLink("TODO",target,"查看待办")
        "entry" -> RecordLink("LEDGER",target,"查看账目")
        "idea" -> RecordLink("IDEA",target,"查看想法")
        else -> null
    }
}

private fun cachedSnapshot(row: SessionMessage): StructuredSnapshots.Snapshot? {
    val key = row.payload ?: return null
    return snapshotCache.get(key) ?: StructuredSnapshots.parse(key)?.also { snapshotCache.put(key, it) }
}

private fun cachedWidget(row: SessionMessage): LocalWidget.Companion.Parsed? {
    val key = row.content ?: return null
    return widgetCache.get(key) ?: LocalWidget.parseAny(key)?.also { widgetCache.put(key, it) }
}

/** 文字、卡片、用户回复与执行状态单独映射到界面，保持模型协议的 tool_calls 顺序。 */
internal fun mapMessages(
    rows: List<SessionMessage>,
    interactions: List<SessionInteraction>,
    live: Map<String, List<SessionProposal>>,
): List<ChatEntry> {
    val hidden = unrelatedReceipts(rows)
    val byMessage = interactions.groupBy { it.messageId }
    val byId = interactions.associateBy { it.id }
    val reversedBatches=interactions.filter { it.type=="proposal" && it.executionStatus in setOf("undone","partially_undone") &&
        it.definition.contains("\"reviewQuery\"") }.mapNotNull { it.turnId }.toSet()
    // 同一回合里模型可能多次查询同一批记录，引用只在第一次出现时展示，避免整排标记重复两遍。
    val seenRefs = mutableSetOf<String>()
    // 回合已生成结构化展示时，工具结果里的旧图表与回答重复，只保留可点的引用。
    val displayedTurns = rows.filter { it.kind == StructuredSnapshots.KIND }.mapNotNull { it.turnId }.toMutableSet()
    // 含确认卡的写操作回合里，写前只读查询属于内部防重/查 ID，不把无关记录挂成「1 条相关记录」。
    val proposalTurns = interactions.filter { it.type == "proposal" }.mapNotNull { it.turnId }.toSet()
    // 每条结构化消息最多解析一次，摘要与组件展示共用同一快照。
    val parsedSnapshots = HashMap<Long, StructuredSnapshots.Snapshot?>()
    rows.forEach { row ->
        if (row.kind == StructuredSnapshots.KIND) parsedSnapshots[row.id] = cachedSnapshot(row)
        else if (row.role == "assistant" && row.payload?.contains("\"questionDisplay\"") == true &&
            row.hasQuestionProtocol()) {
            val display = JSONObject(row.payload).optJSONObject("questionDisplay")
            val snapshot = display?.let { cachedSnapshot(row.copy(payload = it.toString())) }
            if (snapshot != null) {
                parsedSnapshots[row.id] = snapshot
                row.turnId?.let(displayedTurns::add)
            }
        }
    }
    // 按工具行与紧随其后的回答关联，不将同一长回合里不同问答混作同一组。
    val answers = mutableMapOf<Long,String>()
    val parts = ArrayDeque<String>()
    var owner: Long? = null
    var answer: String? = null
    for (row in rows.asReversed()) {
        if (row.turnId!=owner || row.role=="user") {
            parts.clear()
            answer=null
        }
        owner=row.turnId
        val prose=when {
            row.id in parsedSnapshots -> parsedSnapshots[row.id]?.let { StructuredSnapshots.plainText(it) }
            row.role=="assistant" && row.kind=="message" -> row.content
            else -> null
        }
        if (prose!=null) {
            if (answer!=null) { parts.clear(); answer=null }
            parts.addFirst(prose)
        } else if (row.role=="tool" && parts.isNotEmpty()) {
            val body=answer ?: parts.joinToString("\n")
            answer=body
            answers[row.id]=body
        }
    }
    var turn: Long? = null
    return rows.map { row ->
        if (row.turnId != turn || (row.role=="assistant" && row.kind!="tool_call")) { turn = row.turnId; seenRefs.clear() }
        if (row.kind == StructuredSnapshots.KIND) {
            val snapshot = parsedSnapshots[row.id]
            ChatEntry(row.id, row.role, null, null,
                listOfNotNull(snapshot?.let {
                    ChatBlock.Structured("d${row.id}", it.message.modelBlocks(), it.catalog)
                }), row.createTime)
        } else if (row.role == "tool") {
            val tid = row.turnId
            val payload = if (row.id in hidden) null else observationPayload(
                row = row,
                seen = seenRefs,
                skipChart = tid in displayedTurns,
                skipRefs = tid in proposalTurns,
                answerText = answers[row.id],
            )
            ChatEntry(row.id, row.role, null, null,
                listOfNotNull(payload?.let { ChatBlock.Observation("t${row.id}", it) }), row.createTime)
        } else {
            val blocks = mutableListOf<ChatBlock>()
            val versioned = row.role == "assistant" && row.hasQuestionProtocol()
            val historyText = if (row.role == "assistant" && row.kind == "message") row.content?.historicalAssistantText() else row.content
            val parsed = if (row.role == "assistant" && !versioned && historyText == row.content) cachedWidget(row) else null
            // 模型把说明文字和组件 JSON 一起返回时，说明文字仍然要显示，JSON 交给组件渲染。
            val prose = when {
                parsed != null -> parsed.prose
                row.role=="user" && row.interactionId!=null -> row.buttonText(byId[row.interactionId])
                else -> historyText
            }
            val resolved = row.kind=="tool_call" && row.payload?.contains("titleReview")==true &&
                byMessage[row.id].orEmpty().any { it.type=="proposal" && it.decisionStatus!="pending" }
            val audit=row.role=="assistant" && row.kind=="message" && row.payload?.contains("titleReview")==true
            val historical=audit && row.turnId in reversedBatches
            val link = row.recordLink()
            val components = byMessage[row.id].orEmpty().mapNotNull { block ->
                if (versioned && block.type != "proposal" && !block.isInlineQuestion) return@mapNotNull null
                val component = blockOf(block, live[block.batchId].orEmpty())
                if (versioned && component is ChatBlock.Proposal) component.copy(legacyQuestion = false) else component
            }
            val visible = when {
                versioned -> prose
                row.role != "assistant" || prose == null || link != null -> prose
                components.any { it is ChatBlock.Choice } && question(prose) != null -> null
                else -> prose.visibleAnswer(byMessage[row.id].orEmpty())
            }
            if (!visible.isNullOrBlank() && !resolved) {
                blocks += ChatBlock.Text("m${row.id}", if (historical) "撤销前的结果 · $visible" else visible,
                    link, legacyWidgets = !versioned && historyText == row.content)
            }
            parsedSnapshots[row.id]?.let {
                blocks += ChatBlock.Structured("d${row.id}", it.message.modelBlocks(), it.catalog)
            }
            if (audit && !historical) {
                val review = runCatching { JSONObject(row.payload).optJSONObject("titleReview") }.getOrNull()
                if (review?.optJSONObject("query")!=null) {
                    review.put("audit","title")
                    blocks += ChatBlock.Observation("review${row.id}",JSONObject().put("content",review.toString()).toString())
                }
            }
            blocks += components
            row.reviewComponent(byId[row.interactionId],live)?.let { blocks += it }
            ChatEntry(row.id, row.role, if (row.role=="user") prose else historyText, row.replyToMessageId, blocks, row.createTime)
        }
    }
}

/** 按原顺序还原展示块，缺失引用跳过。 */
internal fun structuredChatBlocks(
    message: DisplayMessage,
    refs: Map<String, LocalContent>,
    catalog: RenderCatalog? = null,
): List<ChatBlock> {
    val out = mutableListOf<ChatBlock>()
    val model = mutableListOf<ModelBlock>()
    fun flush() {
        if (model.isEmpty()) return
        out += ChatBlock.Structured("s${out.size}", model.toList(), catalog)
        model.clear()
    }
    message.blocks.forEach { block ->
        when (block) {
            is DisplayBlock.Model -> model += block.block
            is DisplayBlock.Local -> {
                flush()
                when (val content = refs[block.block.ref]) {
                    is LocalContent.Interaction -> blockOf(content.row, content.live)?.let { out += it }
                    is LocalContent.Notice -> out += ChatBlock.Notice("n${out.size}", content.text)
                    is LocalContent.Result -> out += ChatBlock.Result("r${out.size}", content.status, content.text)
                    null -> Unit
                }
            }
        }
    }
    flush()
    return out
}

/**
 * 工具结果的展示数据：保留可定位且与本次回答有关的记录，按 [seen] 去重，
 * 既没有新引用也没有图表时返回 null，整块不渲染。
 * 回合已有结构化展示时 [skipChart] 去掉旧图表，避免同一组数据画两遍。
 */
private fun observationPayload(
    row: SessionMessage,
    seen: MutableSet<String>,
    skipChart: Boolean = false,
    skipRefs: Boolean = false,
    answerText: String? = null,
): String? {
    val outer = runCatching { JSONObject(requireNotNull(row.payload)) }.getOrNull() ?: return null
    val inner = runCatching { JSONObject(outer.optString("content")) }.getOrNull() ?: return row.payload
    if (inner.optString("status") == "question_presented") return null
    if (skipChart) inner.remove("chart_spec")
    val refs = inner.optJSONArray("refs") ?: return if (skipChart) null else row.payload
    val kept = org.json.JSONArray()
    val items = org.json.JSONArray()
    if (!skipRefs) repeat(refs.length()) { i ->
        val ref=refs.optJSONObject(i) ?: return@repeat
        val item=inner.optJSONArray("items")?.optJSONObject(i) ?: JSONObject()
        val title=item.recordName().trim()
        // 当前协议只保留真正来自本次查询的对象，不靠回复中是否出现标题判断归属。
        val mentioned=if (outer.optInt("draftProtocol")==CURRENT_PROTOCOL) refs.length()==1
            else title.isNotBlank() && answerText?.contains(title,ignoreCase=true)==true
        if (!mentioned && !(refs.length()==1 && (answerText.isNullOrBlank() || title.isBlank()))) return@repeat
        if (ref.optLong("id")<=0 || ref.optString("kind") !in setOf("LEDGER","TODO","IDEA")) return@repeat
        if (seen.add(ref.getString("kind")+":"+ref.getLong("id"))) { kept.put(ref); items.put(item) }
    }
    if (kept.length()==0) {
        if (!inner.has("chart_spec")) return null
        inner.remove("refs")
        inner.remove("items")
    } else inner.put("refs",kept).put("items",items)
    outer.put("content", inner.toString())
    return outer.toString()
}

internal fun proposalItems(row: SessionInteraction): List<ProposalItem> {
    itemsCache.get(row.definition)?.let { return it }
    val parsed = runCatching {
        val array = JSONObject(row.definition).optJSONArray("items")
        if (array == null) emptyList() else (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            ProposalItem(item.optLong("proposalId"), item.optString("summary"), item.optString("tool"),
                item.optString("targetType").ifBlank { null }, item.optString("action").ifBlank { null },item.reviewFields())
        }
    }.getOrDefault(emptyList())
    itemsCache.put(row.definition, parsed)
    return parsed
}

internal fun blockOf(row: SessionInteraction, live: List<SessionProposal>): ChatBlock? {
    if (row.type == "proposal") return ChatBlock.Proposal("i${row.id}", row, live, proposalItems(row))
    if (row.isInlineQuestion) {
        val parsed = runCatching { QuestionDefinition.read(row.definition) }.getOrNull() ?: return null
        val options = parsed.options.map { LocalWidget.Option(it.id, it.label) }
        return ChatBlock.Choice("i${row.id}", row, LocalWidget.Choice(parsed.question, options, true), parsed.options)
    }
    // 问卡以 definition 为准（工具式提问没有正文 JSON），旧数据再退回解析正文。
    if (row.type == "choice") {
        val definition = runCatching { JSONObject(row.definition) }.getOrNull()
        val question = definition?.optString("question").orEmpty().trim()
        val array = definition?.optJSONArray("options")
        if (array != null) {
            val options = (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val label = item.optString("label").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                LocalWidget.Option(item.optString("id").ifBlank { "o$index" }, label)
            }
            if (question.isNotEmpty() && options.size in 2..4)
                return ChatBlock.Choice("i${row.id}", row, LocalWidget.Choice(question, options, true))
        }
        // 老数据只有正文 JSON 时退回解析正文。
    }
    val widget = runCatching { LocalWidget.parseAny(JSONObject(row.definition).optString("raw")) }
        .getOrNull()?.widget ?: return null
    return when (widget) {
        is LocalWidget.Choice -> ChatBlock.Choice("i${row.id}", row, widget)
        is LocalWidget.Input -> ChatBlock.Input("i${row.id}", row, widget)
        is LocalWidget.QuickReply -> ChatBlock.QuickReply("i${row.id}", row, widget)
    }
}
