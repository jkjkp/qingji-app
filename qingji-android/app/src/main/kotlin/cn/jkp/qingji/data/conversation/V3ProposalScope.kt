package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionState
import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.json.JSONObject

/** 已合并输入的范围约束在事务内取交集。新消息不能靠省略引用来扩大权限。 */
internal data class V3ProposalScope(
    val reference: JSONObject?, val selected: List<QuestionTarget>?, val typedIds: Set<Long>,
)

private data class BoundInputs(
    val typed: Set<Long>, val selections: List<List<QuestionTarget>>, val references: List<String>,
)

private fun SessionState.boundInputs(turn: SessionTurn): BoundInputs {
    val inputs = v3TurnInputs(turn)
    val typed = inputs.filter { it.actionKey==null && it.kind=="message" && it.status=="complete" }
        .mapTo(mutableSetOf()) { it.id }
    val optionInputs = inputs.filter { it.actionKey!=null }
    val selections = bodies.read(optionInputs).mapNotNull { it.optionTargets() }
    val owners = inputs.mapNotNull { it.turnId }.toSet()+turn.id
    val references = owners.map { requireNotNull(turns[it]?.params) }.filter { JSONObject(it).has("draftTarget") }
    return BoundInputs(typed,selections,references)
}

internal fun SessionState.v3ProposalScope(turn: SessionTurn, card: SessionInteraction?): V3ProposalScope {
    val (typed,selections,references) = boundInputs(turn)
    var reference: JSONObject?=null
    val selected = selections.firstOrNull()
    require(selected==null || card!=null && selections.all { it.toSet()==selected.toSet() }) {
        "当前请求已指定原卡项目，请核对所选范围。"
    }
    for (params in references) {
        require(card!=null && referencedInteraction(params)==card) { "请在引用的原卡上操作，或重新核对其版本。" }
        val target = JSONObject(params).getJSONObject("draftTarget")
        val retained = reference ?: JSONObject().also { reference=it }
        for (key in listOf("field","item")) {
            if (!target.has(key)) continue
            require(!retained.has(key) || retained.get(key)==target.get(key)) {
                "连续输入引用了不同项目或字段，请分别指定。"
            }
            retained.put(key,target.get(key))
        }
    }
    return V3ProposalScope(reference,selected,typed)
}

private const val QUESTION_CANDIDATES = "questionCandidatesAtInput"
private fun JSONObject.questionCandidates() = optJSONArray("pendingAtInput") ?: optJSONArray(QUESTION_CANDIDATES)

/** 普通按钮仅可沿用原问题已有的候选版本供追问。字段引用或点选项目不能降级为无范围限制的候选。 */
internal fun SessionState.keepQuestionCandidates(turn: SessionTurn, option: QuestionOption, config: JSONObject) {
    // 离线修改只认 pendingAtInput，普通回答永远不能获得这份修改依据。
    config.remove("pendingAtInput")
    config.remove(QUESTION_CANDIDATES)
    if (option.targets.isNotEmpty()) return
    val original = JSONObject(requireNotNull(turn.params)).questionCandidates() ?: return
    val bound = boundInputs(turn)
    if (bound.references.isEmpty() && bound.selections.isEmpty()) config.put(QUESTION_CANDIDATES,original)
}

/** 整卡展开和模型直接给出的选项都要经过原始输入范围。引用、点选与普通候选各自有独立版本。 */
internal fun SessionState.questionTargetScope(turn: SessionTurn, card: SessionInteraction): V3ProposalScope {
    val scope = v3ProposalScope(turn,card)
    // 选项只携带项目身份，不能把字段级限制丢掉后变成任意修改整项。
    require(scope.reference?.has("field")!=true) { "请直接询问该字段的内容，不要另选项目。" }
    if (scope.reference==null && scope.selected==null) JSONObject(turn.params!!).questionCandidates().checkOriginalCandidate(card)
    return scope
}

internal fun V3ProposalScope.checkTargetOption(targets: List<QuestionTarget>) {
    require(selected==null || targets.toSet()==selected.toSet()) { "请保留本次点选的原项目。" }
    if (reference?.has("item")==true) {
        require(targets.singleOrNull()?.proposalId==reference.exactLong("item")) { "请只询问本次引用的项目。" }
    }
}
