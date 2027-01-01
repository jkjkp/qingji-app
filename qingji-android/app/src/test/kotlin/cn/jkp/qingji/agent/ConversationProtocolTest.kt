package cn.jkp.qingji.agent

import cn.jkp.qingji.data.conversation.usesCurrentProtocol
import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationProtocolTest {
    @Test fun newInputsUseCurrentFormatAndOldTurnsKeepTheirMarker() {
        val turn = SessionTurn(conversationId="test",status="running",model="",endpoint="",
            params=agentTurnParams("",null,"unknown"),createTime=1,updateTime=1)
        assertTrue(turn.usesCurrentProtocol)
        assertTrue(turn.copy(params=agentTurnParams("fixture",16384,"full")).usesCurrentProtocol)
        assertFalse(turn.copy(params="""{"draftProtocol":2}""").usesCurrentProtocol)
        assertFalse(turn.copy(params=null).usesCurrentProtocol)
    }
}
