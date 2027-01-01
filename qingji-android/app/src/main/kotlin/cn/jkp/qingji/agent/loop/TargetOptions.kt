package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.data.conversation.QuestionOption
import cn.jkp.qingji.data.conversation.QuestionTarget
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.conversation.checkTargetOption
import cn.jkp.qingji.data.conversation.exactLong
import cn.jkp.qingji.data.conversation.optionTargets
import cn.jkp.qingji.data.conversation.questionTargetScope
import cn.jkp.qingji.data.conversation.requireDraft
import cn.jkp.qingji.data.conversation.session.SessionState
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.domain.interaction.InteractionType
import java.text.Normalizer
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val SELECTOR = "chooseFromInteractionId"
private val selectionFields = setOf(SELECTOR, "question", "responseTo", "display", "basisMessageIds")

/**
 * 在可见文案复核前展开模型明确要求的整卡选择。未通过校验时保留选择器，
 * ToolDispatch 拒绝整次调用，不能悄悄退化成另一道无绑定问题。
 */
internal suspend fun Completion.Success.bindTargetOptions(
    repo: TurnRepository, turn: SessionTurn, request: JSONArray,
): Completion.Success {
    val call = calls.singleOrNull()?.takeIf { it.name == "ask_user" } ?: return this
    val args = try { call.checkedArguments() } catch (_: IllegalArgumentException) { return this }
    if (!args.has(SELECTOR) || (args.opt("question") as? String).isNullOrBlank() ||
        args.keys().asSequence().any { it !in selectionFields }) return this
    val options = repo.inspectSession(turn.conversationId) { state ->
        try {
            state.targetOptions(turn, request, args.exactLong(SELECTOR))
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: JSONException) {
            null
        }
    } ?: return this
    args.remove(SELECTOR)
    args.put("options", options)
    val bound = copy(calls = listOf(call.copy(arguments = args.toString())))
    return if (bound.exposesProtocol()) this else bound
}

private fun SessionState.targetOptions(turn: SessionTurn, request: JSONArray, cardId: Long): JSONArray {
    require(cardId > 0 && turns[turn.id] == turn && !turn.abortRequested && turn.status == "running")
    val memory = ConversationMemory(this, turn)
    val header = request.getJSONObject(0)
    val context = JSONObject(header.getString("content"))
    require(header.opt("role") == "assistant" && context.opt("kind") == "conversation_context")
    val inputs = context.getJSONArray("currentInputs")
    require(inputs.length() == memory.inputs.size && memory.inputs.isNotEmpty())
    memory.inputs.forEachIndexed { index, row ->
        require(inputs.getJSONObject(index).exactLong("messageId") == row.id && row.optionTargets() == null)
    }
    val card = requireNotNull(memory.cards.singleOrNull { it.id == cardId && it.type == InteractionType.Proposal })
    // 整卡引用在输入时已独立记录所属消息、批次和版本，可能早于候选快照。
    // 必须取所有连发引用的交集，不能因最后一条只提整卡就扩大更早的单项或字段引用。
    val scope = questionTargetScope(turn,card)
    val pending = requireDraft(card)
    val rows = pending.rows
    require(pending.turn.detachedDraft && rows.size in 2..3 && memory.rows(card).size == rows.size)
    val kind = rows.first().targetType
    if (kind !in setOf("task", "entry", "idea")) throw IllegalArgumentException()
    // 投影可能因窗口上限只留下整批中的两项，不能把它们误标为“全部”。
    val subjects = context.getJSONArray("recentSubjects")
    val visible = List(subjects.length()) { subjects.getJSONObject(it) }
        .filter { it.exactLong("interactionId") == cardId }
    require(visible.size == rows.size)
    val targets = rows.map { QuestionTarget(card.id, card.revision, it.id) }
    scope.checkTargetOption(targets)
    val options = rows.mapIndexed { index, row ->
        require(row.targetType == kind && (row.tool == "propose_$kind" || row.tool == "propose_edit"))
        val payload = JSONObject(row.payload)
        require(!payload.has("titleReview") && !payload.has("pendingReminder") && payload.opt("action") != "delete")
        val fact = requireNotNull(visible.singleOrNull { it.exactLong("proposalId") == row.id })
        require(fact.exactLong("messageId") == card.messageId && fact.exactLong("revision") == card.revision.toLong())
        require(fact.opt("decision") == card.decisionStatus && fact.opt("status") == row.status &&
            fact.opt("suspended") == false && fact.opt("operation") == row.tool && fact.opt("kind") == kind)
        // 想法优先用标题当选项标签；无标题或旧卡退回原文。
        val field = if (kind == "idea" && payload.getJSONObject("after").optString("title").isBlank()) "content" else "title"
        val label = requireNotNull(fact.getJSONObject("fields").opt(field) as? String)
        require(label == payload.getJSONObject("after").opt(field))
        val key = "item_" + row.id
        QuestionOption(key, label.trim(), key, "select", null, listOf(targets[index]))
    } + QuestionOption("all_items", if (rows.size == 2) "两件都改" else "三件都改", "all_items", "select", null, targets)
    val labels = options.map { Normalizer.normalize(it.label, Normalizer.Form.NFKC).lowercase()
        .filterNot { c -> c.isWhitespace() || c.category == CharCategory.FORMAT } }
    require(labels.none { it.isEmpty() } && labels.distinct().size == labels.size)
    return JSONArray(options.map { it.json() })
}
