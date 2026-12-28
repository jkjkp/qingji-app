package cn.jkp.qingji.domain.interaction

/** 交互类型；与 `agent_interaction.type` 一致。 */
object InteractionType {
    const val Proposal = "proposal"
    const val Choice = "choice"
    const val Input = "input"
    const val QuickReply = "quick_reply"
}

/** 用户决定状态；与 `agent_interaction.decision_status` 一致。 */
object DecisionStatus {
    const val Pending = "pending"
    const val Answered = "answered"
    const val Confirmed = "confirmed"
    const val Cancelled = "cancelled"
    const val Skipped = "skipped"
    const val Superseded = "superseded"
    const val Expired = "expired"

    val resolved = setOf(Answered, Confirmed, Cancelled, Skipped, Superseded, Expired)
}

/** 执行状态；与 `agent_interaction.execution_status` 一致。 */
object ExecutionStatus {
    const val None = "none"
    const val Queued = "queued"
    const val Running = "running"
    const val Succeeded = "succeeded"
    const val PartiallySucceeded = "partially_succeeded"
    const val Failed = "failed"
    const val Undone = "undone"
    const val PartiallyUndone = "partially_undone"
}

/**
 * 按钮动作，由应用本地定义。模型只能选择业务意图或提出内容建议，
 * 不能自行指定动作、授权状态或用户回复。
 */
object InteractionAction {
    const val SendMessage = "SEND_MESSAGE"
    const val Respond = "RESPOND"
    const val Confirm = "CONFIRM"
    const val Cancel = "CANCEL"
    const val Resume = "RESUME"
    const val CallTool = "CALL_TOOL"
    const val UpdateComponent = "UPDATE_COMPONENT"
    const val OpenEditor = "OPEN_EDITOR"
    const val OpenPage = "OPEN_PAGE"
    const val Expand = "EXPAND"
    const val Retry = "RETRY"
    const val Undo = "UNDO"
    const val Stop = "STOP"
    const val Skip = "SKIP"
    const val EndTurn = "END_TURN"
}

/** 生成用户消息时需要的提案事实，不含业务数据本身。 */
data class ReplyFact(val tool: String, val targetType: String?, val action: String? = null)

private fun labelName(targetType: String?) = if (targetType == "tag") "标签" else "类别"

private fun single(fact: ReplyFact): String = when (fact.tool) {
    "propose_entry" -> "确认记账"
    "propose_task" -> "确认添加待办"
    "propose_idea" -> "保存这条想法"
    "propose_edit" -> "确认修改"
    "complete_task" -> if (fact.action == "undo_completion") "确认恢复待办" else "确认完成待办"
    "propose_delete" -> when (fact.targetType) {
        "entry" -> "确认删除这笔账单"
        "idea" -> "确认删除这条想法"
        "task" -> "确认删除这条待办"
        else -> "确认删除"
    }
    "propose_label" -> when (fact.action) {
        "create" -> "确认添加${labelName(fact.targetType)}"
        "rename" -> "确认修改${labelName(fact.targetType)}"
        "delete" -> "确认删除${labelName(fact.targetType)}"
        else -> "确认修改${labelName(fact.targetType)}"
    }
    else -> "确认"
}

private fun batch(facts: List<ReplyFact>, count: Int): String = when {
    facts.isNotEmpty() && facts.all { it.tool == "propose_delete" || (it.tool == "propose_label" && it.action == "delete") } ->
        "确认删除所选 $count 项"
    facts.isNotEmpty() && facts.all { it.tool == "complete_task" && it.action == "undo_completion" } -> "确认恢复所选 $count 项"
    facts.isNotEmpty() && facts.all { it.tool == "complete_task" && it.action != "undo_completion" } -> "确认完成所选 $count 项"
    facts.all { it.tool == "propose_edit" && it.targetType == "entry" } -> "确认修改 $count 笔"
    facts.all { it.tool == "propose_edit" || (it.tool == "propose_label" && it.action == "rename") } ->
        "确认修改 $count 项"
    facts.all { it.tool in setOf("propose_task","propose_entry","propose_idea") ||
        (it.tool=="propose_label" && it.action=="create") } -> "确认添加 $count 项"
    else -> "确认所选 $count 项"
}

/**
 * 用户消息文案。由本地代码生成，避免模型重复理解已经明确的按钮操作；
 * 返回 null 表示该动作不产生用户消息（编辑、勾选、展开、切换图表等）。
 */
fun replyText(action: String, facts: List<ReplyFact>, selectedCount: Int, answer: String? = null): String? = when (action) {
    InteractionAction.Confirm -> if (facts.size > 1) batch(facts, selectedCount) else facts.firstOrNull()?.let(::single) ?: "确认"
    InteractionAction.Cancel -> "取消"
    InteractionAction.Respond -> answer?.trim()?.takeIf { it.isNotEmpty() }
    InteractionAction.SendMessage -> answer?.trim()?.takeIf { it.isNotEmpty() }
    InteractionAction.Undo -> "撤销刚才的操作"
    InteractionAction.Retry -> "再试一次"
    InteractionAction.Resume -> "继续本轮"
    InteractionAction.Skip -> "跳过"
    InteractionAction.EndTurn -> "结束本轮"
    else -> null
}
