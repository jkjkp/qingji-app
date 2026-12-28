package cn.jkp.qingji.agent.interaction

import cn.jkp.qingji.data.conversation.InteractionRepository
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.domain.time.SystemTimeProvider

internal suspend fun InteractionRepository.addWidget(db: QingjiDatabase, message: SessionMessage) =
    db.sessions.change(message.conversationId, SystemTimeProvider) {
        val id = insert(message)
        registerWidgets(this, state.messages.getValue(id))
    }
