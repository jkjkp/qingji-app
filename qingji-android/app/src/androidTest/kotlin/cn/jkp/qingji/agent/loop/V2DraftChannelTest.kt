package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.ConversationIntake
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.session.V2DraftFixture
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class V2DraftChannelTest : V2DraftFixture() {
    private fun exercise(test:String) = scenario {
        val card = newDraft("寄件")
        val cid = card.conversationId
        val text = "调整一下这件事的标题为寄包裹，并在备注补充保价"
        val turn = ConversationIntake(turns,proposals).start(text,cid,"test","https://example.invalid",params)
        assertTrue(JSONObject(turn.params!!).has("draftTarget"))
        var calls=0
        val model = Model { _,history,tools ->
            assertEquals(1,++calls)
            assertTrue(history.toString().contains("当前待确认内容"))
            assertEquals(1,tools.length())
            assertEquals("update_draft",tools.getJSONObject(0).getJSONObject("function").getString("name"))
            val patch=JSONObject().put("title","寄包裹").put("note","保价")
            if (test=="badField") patch.put("amount","100")
            val args=JSONObject().put("id",if(test=="wrong") card.id+1 else card.id)
                .put("revision",if(test=="old") 0 else card.revision).put("patch",patch)
            val tool=ToolCall("draft",if(test=="wrongTool") "propose_task" else "update_draft",args.toString())
            Completion.Success("已保存",when(test) {
                "mixed" -> listOf(tool,tool.copy(id="extra"))
                "text" -> emptyList()
                else -> listOf(tool)
            },if(test=="text") "stop" else "tool_calls")
        }
        assertEquals("terminal",TurnLoop(turns,cn.jkp.qingji.agent.tools.ToolRegistry(emptyList()),model,proposals,clock).run(cid,turn.id).status)
        assertEquals(1,calls)
        if (test=="ok") {
            assertEquals(card.revision+1,current(card).revision)
            assertEquals("寄包裹",fields(card).getString("title"))
            assertEquals("保价",fields(card).getString("note"))
            assertEquals(1,events(card).count { it.toolCallId=="draft" })
        } else {
            assertEquals(card,current(card))
            assertEquals("寄件",fields(card).getString("title"))
        }
        assertFalse(events(card).any { it.content=="已保存" })
        assertEquals(1,proposals.pendingDrafts(cid).size)
        assertTrue(saved().isEmpty())
    }

    @Test fun modelUpdatesTwoFieldsOnce() = exercise("ok")
    @Test fun cannotChangeObject() = exercise("wrong")
    @Test fun cannotReplaceOldVersion() = exercise("old")
    @Test fun noPartialUpdate() = exercise("badField")
    @Test fun cannotSubstituteCreation() = exercise("wrongTool")
    @Test fun rejectsNonAtomicBatch() = exercise("mixed")
    @Test fun unsupportedSuccessClaimIsNotShown() = exercise("text")
}
