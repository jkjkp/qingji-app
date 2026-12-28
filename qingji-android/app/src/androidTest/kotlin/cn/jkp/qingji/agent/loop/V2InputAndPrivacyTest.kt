package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.ConversationDiagnostics
import cn.jkp.qingji.agent.ConversationIntake
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.writeTools
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.session.V2DraftFixture
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test

class V2InputAndPrivacyTest : V2DraftFixture() {
    private suspend fun send(cid: String, text: String) =
        ConversationIntake(turns,proposals).start(text,cid,"test","https://example.invalid",params)

    @Test fun titleReplacesOnlyProvisionalGreeting() = scenario {
        for (manual in listOf(false,true)) {
            val t = start("你好")
            turns.checkpoint(t,"terminal")
            val cid = t.conversationId
            if (manual) turns.renameSession(cid,"你好")
            send(cid,"明天去书店取书，下午三点到货，三点后再去")
            assertEquals(if (manual) "你好" else "明天去书店取书", turns.title(cid).first())
        }
    }

    @Test fun textUpdatesTwoFieldsOnceAndInvalidInputChangesNeither() = scenario {
        val original = newDraft("带杯子")
        val cid = original.conversationId
        send(cid,"标题改为取书，备注改成前台，找店员")
        assertEquals(original.revision+1,current(original).revision)
        assertEquals("取书",fields(original).getString("title"))
        assertEquals("前台，找店员",fields(original).getString("note"))
        val version=current(original)
        send(cid,"标题改为买书，备注改成二楼，备注改为三楼")
        assertEquals(version,current(original))
        assertEquals("取书",fields(original).getString("title"))
        assertTrue(saved().isEmpty())
    }

    @Test fun diagnosticBufferIsLocalBoundedAndDropsAllExternalText() = scenario {
        val private = "本人隐私-token-123"
        val card = newDraft(private)
        val cid=card.conversationId
        val d=ConversationDiagnostics()
        val draft=proposals.pendingDrafts(cid).single()
        d.input(cid,private,null)
        assertTrue(d.snapshot(cid).isEmpty())
        d.select(cid)
        repeat(22) { d.input(cid,private,null) }
        val definitions=ToolRegistry(writeTools()).definitions()
        d.model(draft.turn,definitions,Completion.Success(private,listOf(ToolCall(private,private,private)),"tool_calls"))
        d.model(draft.turn,definitions,Completion.Failure(private,private))
        d.outcome(draft.turn,draft,private)
        assertEquals(12,d.snapshot(cid).size)
        val trace=d.snapshot(cid).joinToString()
        assertFalse(private in trace)
        assertTrue("未声明工具" in trace && "propose_task" in trace && "原卡版本" in trace)
        assertTrue(d.snapshot("other").isEmpty())
        d.select(null)
        assertTrue(d.snapshot(cid).isEmpty())
        d.select(cid)
        assertTrue(d.snapshot(cid).isEmpty())
    }
}
