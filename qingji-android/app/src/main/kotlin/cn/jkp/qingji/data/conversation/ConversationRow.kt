package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.data.conversation.session.SessionIndexEntity

/** 会话列表一行：会话本体加最后一条用户原文摘要，只用于界面展示，不进入模型上下文。 */
data class ConversationRow(
    val conversation: SessionIndexEntity,
    val preview: String? = null,
)
