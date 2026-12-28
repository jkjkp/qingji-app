package cn.jkp.qingji.data.conversation.session

import cn.jkp.qingji.data.conversation.presentQuestion
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class V3BatchRevisionTest : V3ProposalFixture() {
    private suspend fun two(): SessionInteraction {
        val turn = input("明天去拿拍子，再买一筒球。")
        fun item(title: String) = tool("propose_task",JSONObject().put("title",title).put("startDate","2026-12-28"))
        return pending(turn,item("拿拍子"),item("买一筒球"))
    }

    private fun move(row: SessionProposal, messageId: Long, date: String="2026-12-29") =
        JSONObject().put("proposalId",row.id).put("set",JSONObject().put("startDate",date))
            .put("fieldOrigins",origin(messageId,"startDate"))

    private fun changes(card: SessionInteraction, vararg items: JSONObject) =
        identity(card).put("changes",JSONArray(items.toList()))

    private suspend fun selection(card: SessionInteraction, both: Boolean): SessionTurn {
        val turn = input("那个改到后天。",card.conversationId)
        val items = rows(card)
        fun choice(key: String,label: String,rows: List<SessionProposal>) = JSONObject()
            .put("id",key).put("label",label).put("value",key)
            .put("targets",JSONArray(rows.map { identity(card).put("proposalId",it.id) }))
        val options = listOf(choice("racket","拿拍子",items.take(1)),choice("balls","买球",items.takeLast(1)),
            choice("both","两件都改",items))
        val ask = tool("ask_user",JSONObject().put("question","把哪件改到后天？").put("options",JSONArray(options)))
        turns.presentQuestion(turn,ask,owner(ask))
        val question = cards.byTurn(card.conversationId,turn.id).single()
        return coordinator.answerQuestion(question,if (both) "both" else "racket","test","https://example.invalid",settings.toString())
    }

    @Test fun selectingBothPublishesOnlyOneRevisionAndNeverCommits() = scenario {
        val card = two()
        val next = selection(card,true)
        val items = rows(card)
        val source = source(next)
        val args = changes(card,move(items.last(),source),move(items.first(),source))
        val end = revise(next,args)
        assertEquals("terminal",end.status)
        db.sessions.store.trimCache()
        val revised = current(card)
        assertEquals(card.revision+1,revised.revision)
        assertEquals(card.messageId,revised.messageId)
        val summaries = JSONObject(revised.definition).getJSONArray("items")
        rows(card).forEachIndexed { i, row ->
            val payload = JSONObject(row.payload)
            assertEquals("2026-12-29",payload.getJSONObject("after").getString("startDate"))
            assertTrue(summaries.getJSONObject(i).getString("summary").contains("2026-12-29"))
            assertEquals(revised.revision,payload.getJSONObject("fieldOrigins").getJSONObject("startDate").getInt("revision"))
            assertEquals("placed",row.status)
        }
        val raw = events(card).single { it.turnId==next.id && it.role=="tool" }
        val result = JSONObject(JSONObject(raw.payload!!).getString("content"))
        assertEquals(2,result.getJSONArray("items").length())
        assertFalse(result.getBoolean("saved"))
        assertTrue(saved().isEmpty())
    }

    @Test fun selectingOneForbidsSubstitutionAndExpansionOrNewProposal() = scenario {
        val card = two()
        val next = selection(card,false)
        val originals = rows(card)
        val id = source(next)
        val first = move(originals.first(),id)
        val second = move(originals.last(),id)
        rejected { revise(next,changes(card,second)) }
        rejected { revise(next,changes(card,first,second)) }
        rejected { revise(next,identity(card),"cancel_proposal") }
        val invalid = task(next,"不应再新建")
        rejected { writer.place(next,listOf(invalid),batch(invalid)) }
        assertEquals(originals,rows(card))
        revise(next,changes(card,first))
        assertEquals(originals.last(),rows(card).last())
        assertTrue(saved().isEmpty())
    }

    @Test fun selectingBothCannotBeSilentlyNarrowed() = scenario {
        val card = two()
        val turn = selection(card,true)
        val items = rows(card)
        rejected { revise(turn,changes(card,move(items.first(),source(turn)))) }
        assertEquals(card,current(card))
        assertEquals(items,rows(card))
    }

    @Test fun originalOptionRevisionStillAppliesAfterAConcurrentManualEdit() = scenario {
        val card = two()
        val choice = selection(card,true)
        writer.revise(card,rows(card).first(),mapOf("note" to "手动添加"))
        val latest = current(card)
        val items = rows(card)
        rejected { revise(choice,changes(latest,move(items.first(),source(choice)),move(items.last(),source(choice)))) }
        assertEquals(latest,current(card))
        assertEquals(items,rows(card))
    }

    @Test fun invalidSecondDateLeavesFirstItemAndOriginalVersionUntouched() = scenario {
        val card = two()
        val turn = input("两件都改",card.conversationId)
        val items = rows(card)
        val before = events(card)
        rejected { revise(turn,changes(card,move(items.first(),source(turn)),move(items.last(),source(turn),"2026-02-30"))) }
        db.sessions.store.trimCache()
        assertEquals(items,rows(card))
        assertEquals(card,current(card))
        assertEquals(before,events(card))
    }

    @Test fun duplicateIdsMixedFormsAndItemsFromOtherCardsAreRejected() = scenario {
        val card = two()
        val another = proposed("另一项",card.conversationId)
        val turn = input("改两项",card.conversationId)
        val first = move(rows(card).first(),source(turn))
        val other = move(rows(another).first(),source(turn))
        rejected { revise(turn,changes(card,first,first)) }
        rejected { revise(turn,changes(card,first,other)) }
        rejected { revise(turn,changes(card,first).put("proposalId",rows(card).first().id)) }
        rejected { revise(turn,changes(card,first.put("revision",card.revision))) }
        assertEquals(card,current(card))
        assertEquals(another,current(another))
    }

    @Test fun explicitSingleItemReferenceRejectsOtherItemsInTheSameBatch() = scenario {
        val card = two()
        val items = rows(card)
        val turn = input("改这项",card.conversationId,reference(card).put("item",items.first().id))
        rejected { revise(turn,changes(card,move(items.first(),source(turn)),move(items.last(),source(turn)))) }
        assertEquals(items,rows(card))
    }
}
