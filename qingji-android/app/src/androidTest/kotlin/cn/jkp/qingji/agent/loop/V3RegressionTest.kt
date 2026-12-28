package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.agentTurnParams
import cn.jkp.qingji.agent.ConversationIntake
import cn.jkp.qingji.agent.transport.Completion
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 同一接口可回放 V2 现场故障。只替换模型，不替换查询、消息投影或文件事务。 */
class V3RegressionTest : V2ActionFixture() {
    private val intake = ConversationIntake(turns,writes)
    private suspend fun send(raw: String, cid: String? = null) =
        intake.start(raw,cid,"model","https://example.invalid",agentTurnParams("fixture",65536L,"full"))

    @Test fun emptyReadCannotReplaceTheNextQuestion() = scenario {
        val first = send("明天去取拍子，三点后再去")
        val cid = first.conversationId
        turns.checkpoint(first,"terminal",listOf(assistant("这次先不添加。")))
        val second = send("重新添加一下\n晚饭时间提醒",cid)
        var calls = 0
        val question = "晚饭时想几点收到提醒？"
        val model = Model { _,_,_ ->
            if (++calls == 1) Completion.Success("",listOf(call("query_tasks","keyword" to "取拍子")),"tool_calls")
            else Completion.Success(question,emptyList(),"stop")
        }
        TurnLoop(turns,tools,model,writes,clock).run(cid,second.id)
        assertEquals(2,calls)
        val replies = turns.messages(cid).first().filter { it.turnId==second.id && it.role=="assistant" }
        assertEquals(question,replies.last().content)
        assertTrue(taskList().isEmpty())
    }

    @Test fun askingClosesProtocolAndFreeInputDoesNotConsumeAnOption() = scenario {
        val first = send("晚饭时提醒我取拍子")
        val cid = first.conversationId
        val model = Model { _,_,_ ->
            val ask = call("ask_user","question" to "几点提醒？","options" to JSONArray(listOf("六点","七点")))
            Completion.Success("",listOf(ask),"tool_calls")
        }
        val end = TurnLoop(turns,tools,model,writes,clock).run(cid,first.id)
        assertEquals("terminal",end.status)
        val second = send("六点",cid)
        assertNotEquals(first.id,second.id)
        val history = turns.messages(cid).first()
        assertTrue(history.any { it.role=="tool" && it.payload.orEmpty().contains("question_presented") })
        assertEquals("六点",history.last().content)
        assertEquals("message",history.last().kind)
        assertEquals(3,JSONObject(second.params!!).getInt("draftProtocol"))
    }

    @Test fun newMessageIsDurableBeforeLateCompletion() = scenario {
        val first = send("明天去拿拍子")
        val cid = first.conversationId
        val second = send("下午三点后",cid)
        assertTrue(runCatching { turns.checkpoint(first,"terminal",listOf(assistant("迟到回复"))) }.isFailure)
        assertEquals(second,turns.latest(cid).first())
        assertEquals(listOf("明天去拿拍子","下午三点后"),turns.messages(cid).first().filter { it.role=="user" }.map { it.content })
        assertTrue(turns.messages(cid).first().none { it.content=="迟到回复" })
    }
}
