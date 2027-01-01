package cn.jkp.qingji.agent.interaction

import cn.jkp.qingji.data.conversation.InteractionRepository
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.domain.time.SystemTimeProvider

internal suspend fun InteractionRepository.addWidget(db: QingjiDatabase, message: SessionMessage) =
    db.sessions.change(message.conversationId, SystemTimeProvider) {
        // 模拟未关联新协议回合的历史正文消息。
        val id = insert(message.copy(turnId=null))
        registerWidgets(this, state.messages.getValue(id))
    }
