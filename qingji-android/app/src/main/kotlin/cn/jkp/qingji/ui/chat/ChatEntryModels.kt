package cn.jkp.qingji.ui.chat

import cn.jkp.qingji.agent.structured.ModelBlock
import cn.jkp.qingji.agent.structured.RenderCatalog
import cn.jkp.qingji.data.conversation.QuestionOption
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.domain.interaction.LocalWidget

internal data class RecordLink(val kind: String, val id: Long, val label: String)

internal data class ReminderReceipt(val cid: String, val turn: Long, val original: String)

/** 一条消息里可渲染的组件。组件顺序即消息内顺序。 */
internal sealed interface ChatBlock {
    val id: String

    data class Text(
        override val id: String, val text: String, val link: RecordLink? = null,
        val reminder: ReminderReceipt? = null, val retryInput: String? = null,
        val legacyWidgets: Boolean = true, val retryTurnId: Long? = null,
    ) : ChatBlock

    /** 结构化展示的一段连续模型组件，目录随请求快照传入。 */
    data class Structured(
        override val id: String,
        val blocks: List<ModelBlock>,
        val catalog: RenderCatalog? = null,
    ) : ChatBlock

    data class Proposal(
        override val id: String,
        val interaction: SessionInteraction,
        val live: List<SessionProposal>,
        val items: List<ProposalItem>,
        val legacyQuestion: Boolean = true, val review: String? = null,
    ) : ChatBlock

    data class Choice(
        override val id: String, val interaction: SessionInteraction, val widget: LocalWidget.Choice,
        val options: List<QuestionOption>? = null,
    ) : ChatBlock
    data class Input(override val id: String, val interaction: SessionInteraction, val widget: LocalWidget.Input) : ChatBlock
    data class QuickReply(override val id: String, val interaction: SessionInteraction, val widget: LocalWidget.QuickReply) : ChatBlock

    /** 本地提示与执行结果，不来自模型。 */
    data class Notice(override val id: String, val text: String) : ChatBlock
    data class Result(override val id: String, val status: String, val text: String) : ChatBlock

    /** 只读工具结果：痕、图表与查询结果 */
    data class Observation(override val id: String, val payload: String) : ChatBlock
}

/** 结构化消息中本地组件的解析结果；ref 只在本条消息快照内有效。 */
internal sealed interface LocalContent {
    data class Interaction(val row: SessionInteraction, val live: List<SessionProposal>) : LocalContent
    data class Notice(val text: String) : LocalContent
    data class Result(val status: String, val text: String) : LocalContent
}

internal data class ProposalItem(
    val id: Long, val summary: String, val tool: String, val targetType: String?, val action: String? = null,
    val reviewFields: List<cn.jkp.qingji.domain.interaction.ProposalDetail>? = null,
)

internal data class ChatEntry(
    val id: Long,
    val role: String,
    val content: String?,
    val replyTo: Long?,
    val blocks: List<ChatBlock>,
    val time: Long,
) {
    val user: Boolean get() = role == "user"
}
