package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.ConversationIntake
import cn.jkp.qingji.agent.DraftReference
import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MergedTargetTest : ConversationLoopFixture() {
    private suspend fun group()=posted(input("明天去取件，顺便买菜"),task("取件"),task("买菜"))

    private suspend fun chooseFirst(group: SessionTurn) {
        val card=card(group)
        val rows=rows(group)
        fun choice(i:Int)=JSONObject().put("id","pick$i").put("label",listOf("取件","买菜")[i])
            .put("value","pick$i").put("targets",JSONArray().put(JSONObject().put("interactionId",card.id)
                .put("revision",card.revision).put("proposalId",rows[i].id)))
        val ask=respond(input("给那个加备注",group.conversationId),calls(call("ask_user",
            "question" to "给哪项加备注？","options" to JSONArray().put(choice(0)).put(choice(1)))))
        interactions.questions.answer(card(ask),"pick0","fixture","https://example.invalid",config())
    }

    private suspend fun reference(group: SessionTurn, index: Int) {
        val ref=DraftReference(card(group),field="note",itemId=rows(group)[index].id)
        ConversationIntake(turns).start("改这个备注",group.conversationId,"fixture","https://example.invalid",config(),ref)
    }

    private suspend fun attempt(group: SessionTurn, index: Int, correct: Boolean, add: Boolean = false) {
        val before=card(group)
        val previous=rows(group)
        val t=input("带上凭证",group.conversationId)
        val action=if (add) task("新增不相关事项") else patch(group,JSONObject().put("note","带上凭证"),index)
        var n=0
        val model=Model { _,history,_ ->
            if (++n==1) {
                assertTrue(metadata(history).getJSONArray("currentInputs").length()>=2)
                calls(action)
            } else {
                assertEquals(2,n)
                assertTrue(lastResult(history).has("error"))
                say("需要再核实。")
            }
        }
        TurnLoop(turns,tools,model,writes,clock).run(t.conversationId,t.id)
        db.sessions.store.trimCache()
        assertEquals(if (correct) 1 else 2,n)
        assertTrue(rows(t).isEmpty())
        assertTrue(taskList().isEmpty())
        if (correct) {
            assertEquals(before.revision+1,card(group).revision)
            assertEquals("带上凭证",fields(group,index).getString("note"))
            assertEquals(previous[1-index],rows(group)[1-index])
        } else {
            assertEquals(before,card(group))
            assertEquals(previous,rows(group))
        }
    }

    @Test fun secondMessageCannotRedirectAnOptionOrCreateAnUnrelatedItem() = scenario {
        for (add in listOf(false,true)) {
            val g=group()
            chooseFirst(g)
            attempt(g,1,false,add)
        }
    }

    @Test fun originalSelectionCanStillReceiveTheFollowingMessage() = scenario {
        val g=group()
        chooseFirst(g)
        attempt(g,0,true)
    }

    @Test fun secondMessageCannotLoseTheFirstFieldReference() = scenario {
        for (i in 0..1) {
            val g=group()
            reference(g,0)
            attempt(g,i,i==0)
        }
    }

    @Test fun clearUsesTheActualCorrectionAndRetainsTheSecondMessage() = scenario {
        val g=posted(input("下周买菜"),task("买菜","dueDate" to "2026-12-31","dueTime" to "15:30"))
        val correction=input("去掉错误的截止时间",g.conversationId)
        val t=input("备注买番茄",g.conversationId)
        val e=origins(source(correction),"dueDate","dueTime")
        e.put("note",origins(source(t),"note").get("note"))
        val action=patch(g,JSONObject().put("note","买番茄"),0,
            "clear" to JSONArray(listOf("dueDate","dueTime")),"fieldOrigins" to e)
        respond(t,calls(action))
        db.sessions.store.trimCache()
        assertEquals("买番茄",fields(g).getString("note"))
        assertTrue(fields(g).optString("dueDate").isBlank() && fields(g).optString("dueTime").isBlank())
        val sources=JSONObject(rows(g).single().payload).getJSONObject("fieldOrigins")
        assertEquals(source(correction),sources.getJSONObject("dueTime").getLong("messageId"))
        assertEquals(source(t),sources.getJSONObject("note").getLong("messageId"))
        assertTrue(taskList().isEmpty())
    }

    @Test fun conflictingReferencesDoNotAuthorizeEitherTarget() = scenario {
        val g=group()
        reference(g,0)
        reference(g,1)
        attempt(g,1,false)
    }
}
