package cn.jkp.qingji.agent

import cn.jkp.qingji.data.conversation.isV3
import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationProtocolTest {
    @Test fun newInputsUseV3AndOldTurnsKeepTheirProtocol() {
        val turn = SessionTurn(conversationId="test",status="running",model="",endpoint="",
            params=agentTurnParams("",null,"unknown"),createTime=1,updateTime=1)
        assertTrue(turn.isV3)
        assertTrue(turn.copy(params=agentTurnParams("fixture",16384,"full")).isV3)
        assertFalse(turn.copy(params="""{"draftProtocol":2}""").isV3)
        assertFalse(turn.copy(params=null).isV3)
    }
}
