package cn.jkp.qingji.agent.loop

import android.database.sqlite.SQLiteException
import cn.jkp.qingji.agent.tools.Tool
import cn.jkp.qingji.agent.tools.ToolRegistry
import java.io.IOException
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ToolReadFailureTest : ConversationLoopFixture() {
    private var attempts=0
    private suspend fun query(failure:Exception?, invalid:Boolean=false):JSONObject {
        val request=input("帮我核实有没有取拍子的待办")
        val registry=ToolRegistry(listOf(object : Tool {
            override val label="query_tasks"
            override val schema=JSONObject().put("type","object").put("properties",JSONObject())
            override val description="按条件读取"
            override fun validate(args:JSONObject) { require(!invalid) }
            override suspend fun execute(args:JSONObject):JSONObject {
                attempts++
                if (failure!=null) throw failure
                return JSONObject().put("coverage","complete").put("items",JSONArray()).put("count",0)
            }
        }))
        val call=call("query_tasks")
        var step=0
        var result: JSONObject?=null
        val model=Model { _,history,_ ->
            if (step++==0) calls(call) else {
                assertEquals(call.id,history.getJSONObject(history.length()-1).getString("tool_call_id"))
                result=lastResult(history)
                say("还需要再核对一下吗？")
            }
        }
        val end=TurnLoop(turns,registry,model,writes,clock).run(request.conversationId,request.id)
        assertEquals("terminal",end.status)
        assertEquals(2,step)
        assertTrue(rows(request).isEmpty() && taskList().isEmpty())
        return requireNotNull(result)
    }

    @Test fun failedReadIsNeitherEmptyNorInvalidAndDoesNotExposeTheException() = scenario {
        for (fault in listOf(IOException("sensitive path"),SQLiteException("sensitive sql"))) {
            val value=query(fault)
            assertEquals("read_failed",value.getString("code"))
            assertFalse(value.getBoolean("saved"))
            assertFalse(value.has("count") || value.has("items") || value.toString().contains("sensitive"))
        }
        assertEquals(2,attempts)
    }

    @Test fun parameterRejectionNeverStartsReadAndCompleteEmptyRemainsDistinct() = scenario {
        assertEquals("invalid_request",query(null,true).getString("code"))
        assertEquals(0,attempts)
        val empty=query(null)
        assertEquals(1,attempts)
        assertEquals(0,empty.getInt("count"))
        assertEquals("complete",empty.getString("coverage"))
        assertFalse(empty.has("error"))
    }

    @Test fun cancellationStillInterruptsTheTool() = scenario {
        val failure=runCatching { query(CancellationException("stop")) }.exceptionOrNull()
        assertTrue(failure is CancellationException)
        assertEquals(1,attempts)
    }
}
