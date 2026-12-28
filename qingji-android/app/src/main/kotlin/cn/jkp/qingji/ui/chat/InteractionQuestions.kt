package cn.jkp.qingji.ui.chat

import cn.jkp.qingji.agent.structured.MessagePart
import cn.jkp.qingji.agent.structured.ModelBlock
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.domain.interaction.proposalAction
import org.json.JSONObject

/** 只在读取助手消息时兼容旧导航文案。用户原话、原始事件和记录详情链接都不改写。 */
internal fun String.visibleAnswer(interactions: List<SessionInteraction>): String {
    val text = trim()
    if (interactions.any { it.type == "proposal" } &&
        text.trimEnd('：', ':', '。') in setOf("草稿如下", "请确认", "请确认以下内容", "请确认以下信息")) return ""
    return when {
        text == "已暂存草稿，可以在顶部找回。" -> "还没有保存，稍后可以继续。"
        text == "请在卡片中选择要调整的项目。" -> "你想改哪一项？"
        text.startsWith("可以继续编辑草稿。") -> "可以继续修改了。" + text.removePrefix("可以继续编辑草稿。")
        text.startsWith("草稿已更新，") -> "已调整，" + text.removePrefix("草稿已更新，")
        text.startsWith("原草稿未变。") -> "内容未变。" + text.removePrefix("原草稿未变。")
        text == "草稿内容没有变化。" -> "内容没有变化。"
        text == "查看草稿" || text == "查看草稿 ›" -> ""
        else -> removeSuffix("可从顶部草稿列表选择。")
            .removeSuffix("\n查看草稿").removeSuffix("\n查看草稿 ›")
    }
}

/** 只用同一条助手消息中紧邻交互项的文字，避免把上轮问题套在本轮操作上。 */
internal fun ChatBlock?.leadingText() = when (this) {
    is ChatBlock.Text -> text
    is ChatBlock.Structured -> when (val part = blocks.lastOrNull()) {
        is ModelBlock.Text -> part.parts.filterIsInstance<MessagePart.Text>().joinToString("") { it.text }
        is ModelBlock.Heading -> part.title
        else -> ""
    }
    else -> ""
}.trimEnd()

internal fun String.hasQuestion() = contains('？') || contains('?') || contains("请确认")

internal fun SessionProposal.awaitingReminderTime() = JSONObject(payload).has("pendingReminder")

/** 仅当工具消息没有附带问句时补足。只读已落库的工具类型，不从用户原话推测动作。 */
internal fun List<SessionProposal>.question(resume: Boolean): String {
    if (resume) return "要继续处理之前这件事吗？"
    if (size > 1) return when {
        all { JSONObject(it.payload).has("titleReview") } -> "要补上选中的账目标题吗？"
        all { it.tool == "propose_delete" } -> "要删除选中的记录吗？"
        else -> "要按下面的选择一起处理吗？"
    }
    val row = single()
    val kind = when (row.targetType) {
        "task" -> "这条待办"
        "entry" -> "这笔账目"
        "idea" -> "这个想法"
        "category" -> "这个类别"
        "tag" -> "这个标签"
        else -> "这条记录"
    }
    return when (row.tool) {
        "propose_task" -> "要添加这条待办吗？"
        "propose_entry" -> "要记下这笔账吗？"
        "propose_idea" -> "要保存这个想法吗？"
        "complete_task" -> if (JSONObject(row.payload).proposalAction(row.tool) == "undo_completion")
            "要把这条待办恢复为未完成吗？" else "要把这条待办标为完成吗？"
        "propose_delete" -> "要删除${kind}吗？"
        "propose_edit" -> if (JSONObject(row.payload).has("titleReview")) "要补上这笔账的标题吗？"
            else "要这样修改${kind}吗？"
        "propose_label" -> when (JSONObject(row.payload).optString("action")) {
            "delete" -> "要删除${kind}吗？"
            "rename" -> "要给${kind}改名吗？"
            else -> "要添加${kind}吗？"
        }
        else -> "要按下面的内容继续吗？"
    }
}
