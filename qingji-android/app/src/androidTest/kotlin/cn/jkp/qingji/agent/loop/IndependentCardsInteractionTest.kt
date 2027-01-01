package cn.jkp.qingji.agent.loop

import org.json.JSONObject
import org.json.JSONArray
import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.junit.Assert.*
import org.junit.Test

class IndependentCardsInteractionTest : ConversationLoopFixture() {
    @Test fun repeatedUpdateDoesNotInvalidateTheReview() = scenario {
        val old = posted(input("买牛奶"),task("买牛奶"))
        val before = card(old)
        val original = rows(old)
        repeat(10) {
            now += 1000
            val request = input("还是买牛奶",old.conversationId)
            respond(request,calls(patch(old,JSONObject().put("title","买牛奶"))))
            assertEquals(before,card(old))
            assertEquals(original,rows(old))
        }
    }

    @Test fun showKeepsBothOriginalsAndBindsOnlyTheRequestedCard() = scenario {
        val old = posted(input("买牛奶"),task("买牛奶"))
        val other = posted(input("取快递",old.conversationId),task("取快递"))
        val before = card(old)
        val t = input("重新发牛奶那张",old.conversationId)
        respond(t,calls(call("show_proposal","interactionId" to before.id,"revision" to before.revision)))
        val receipt = messages(t).last()
        assertEquals(before.id,receipt.interactionId)
        assertEquals(before.messageId,receipt.replyToMessageId)
        assertEquals(before,card(old))
        assertEquals("pending",card(other).decisionStatus)
        assertTrue(rows(t).isEmpty() && taskList().isEmpty())
    }

    private suspend fun reviewed(old: SessionTurn, selected: List<Long>? = null): String {
        val card = card(old)
        val snap = JSONObject().put("id",card.id).put("revision",card.revision).put("owner",card.messageId)
            .put("batch",card.batchId).put("selected",JSONArray(selected ?: rows(old).map { it.id }))
        return JSONObject(config()).put("reviewedCards",JSONArray().put(snap)).toString()
    }

    private suspend fun confirm(old: SessionTurn, config: String, agree: Boolean = true) {
        val t = input(if (agree) "确认保存牛奶那笔" else "确认重发",old.conversationId,config)
        val ids = JSONArray(rows(old).map { it.id })
        val card = card(old)
        val main = Model { _,_,_ -> calls(call("confirm_proposal","interactionId" to card.id,
            "revision" to card.revision,"proposalIds" to ids)) }
        val verify = Model { _,_,_ -> say(if (agree) """{"result":"supported","proposalIds":$ids}"""
            else """{"result":"clarify"}""") }
        TurnLoop(turns,tools,main,writes,clock,answerReview=verify).run(t.conversationId,t.id)
    }

    @Test fun typedApprovalRequiresExactScopeAndFreshReview() = scenario {
        val old = posted(input("买牛奶"),task("买牛奶"))
        val other = posted(input("洗衣",old.conversationId),task("洗衣"))
        val initial = reviewed(old)
        confirm(old,initial,false)
        assertTrue(taskList().isEmpty())
        val change = input("牛奶改为两盒",old.conversationId)
        respond(change,calls(patch(old,JSONObject().put("note","两盒"))))
        confirm(old,initial)
        assertEquals("pending",card(old).decisionStatus)
        confirm(old,reviewed(old))
        db.sessions.store.trimCache()
        assertEquals(1,taskList().size)
        assertEquals("done",rows(old).single().status)
        assertEquals("pending",card(other).decisionStatus)
        confirm(old,initial)
        assertEquals(1,taskList().size)
    }

    @Test fun typedApprovalCannotExpandSelection() = scenario {
        val old = posted(input("买牛奶和咖啡"),task("牛奶"),task("咖啡"))
        confirm(old,reviewed(old,listOf(rows(old).first().id)))
        assertTrue(taskList().isEmpty())
        assertEquals("pending",card(old).decisionStatus)
    }

    @Test fun independentQuestionAndAddsRemainActionableInEitherOrder() = scenario {
        val t = input("午餐25元，想法爬山，下午提醒我开会")
        respond(t,calls(entry("25"),idea("爬山"),call("ask_user","question" to "下午几点提醒开会？")))
        val all = interactions.byTurn(t.conversationId,t.id)
        assertEquals(2,all.size)
        val question = all.single { it.type=="choice" }
        interactions.questions.skip(question)
        assertTrue(entries().isEmpty())
        writes.resolve(t.conversationId,requireNotNull(all.single { it.type=="proposal" }.batchId),rows(t).map { it.id }.toSet())
        assertEquals(1,entries().size)
        assertEquals(1,ideaList().size)
    }

    @Test fun unrelatedOpenCardsDoNotBlockFreshSingleAddition() = scenario {
        val old = posted(input("买牛奶"),task("买牛奶"))
        val q = input("下午提醒我",old.conversationId)
        respond(q,calls(call("ask_user","question" to "几点？")))
        strict=false
        val t = input("记录想法爬山",old.conversationId)
        val tool = idea("爬山","explicit" to true,"fieldOrigins" to origins(source(t),"content"))
        respond(t,calls(tool),say("""{"agree":true}"""))
        assertEquals(1,ideaList().size)
        assertEquals("pending",card(old).decisionStatus)
        assertEquals("pending",card(q).decisionStatus)
    }

    @Test fun subscriptionPrecisionAndMultiAmountNoteNeverCommitByShowing() = scenario {
        val old = posted(input("订阅58元"),entry("58","title" to "GPT订阅升级Pro"))
        val t = input("记录下，58.642",old.conversationId)
        val options = JSONArray(listOf("把 GPT 订阅改成 58.642 元","另外记一笔"))
        respond(t,calls(call("ask_user","question" to "用于哪笔？","options" to options)))
        val question = card(t)
        val labels = JSONObject(question.definition).getJSONArray("options").toString()
        assertTrue(labels,"58.64 元" in labels && "58.642" !in labels && "其他金额" in labels)
        val change = input("订阅改成58.65元，备注我哥a了400，一共消费458.65元",old.conversationId)
        val note = "我哥a了400，一共消费458.65元"
        respond(change,calls(patch(old,JSONObject().put("note",note).put("amount","58.65"))))
        assertEquals("58.65",fields(old).getString("amount"))
        assertEquals(note,fields(old).getString("note"))
        assertEquals("pending",card(t).decisionStatus)
        assertTrue(entries().isEmpty())
        val show = input("重新发",old.conversationId)
        respond(show,calls(call("show_proposal","interactionId" to card(old).id,"revision" to card(old).revision)))
        assertTrue(entries().isEmpty())
        submitNew(old)
        assertEquals(5865L,entries().single().amountFen)
    }

    @Test fun directOverprecisionAndInventedCandidateRequireUserChoice() = scenario {
        for (suggestion in listOf("58.642","58.43","58.64")) {
            val t = input("订阅支出58.642元")
            respond(t,calls(entry(suggestion)))
            val question = card(t)
            assertTrue(question.definition,"58.64 元" in question.definition && "58.43" !in question.definition)
            assertTrue(rows(t).isEmpty())
        }
    }

    @Test fun independentRepairWorksAlongsideOpenProposal() = scenario {
        val old = posted(input("拿快递"),task("拿快递"))
        val t = input("记录想法爬山",old.conversationId)
        var n = 0
        val model = Model { _,_,_ -> if (n++==0) say("爬山") else calls(idea("爬山")) }
        var reviews = 0
        val verifier = Model { _,_,_ -> if (reviews++==0) say("""{"result":"missing","tool":"propose_idea"}""")
            else say("""{"result":"supported"}""") }
        TurnLoop(turns,tools,model,writes,clock,answerReview=verifier).run(t.conversationId,t.id)
        assertEquals("pending",card(old).decisionStatus)
        assertEquals("pending",card(t).decisionStatus)
        assertTrue(ideaList().isEmpty())
    }

    @Test fun confirmedBatchDoesNotConsumeSiblingQuestion() = scenario {
        val t = input("午餐25元，下午提醒我开会")
        respond(t,calls(entry("25"),call("ask_user","question" to "下午几点提醒开会？")))
        val all = interactions.byTurn(t.conversationId,t.id)
        val question = all.single { it.type=="choice" }
        writes.resolve(t.conversationId,requireNotNull(all.single { it.type=="proposal" }.batchId),rows(t).map { it.id }.toSet())
        db.sessions.store.trimCache()
        assertEquals("pending",interactions.find(t.conversationId,question.id)?.decisionStatus)
        interactions.questions.skip(question)
        assertEquals(1,entries().size)
    }

    @Test fun compactReviewedCardStillSupportsTypedDecision() = scenario {
        val old = posted(input("买牛奶"),task("买牛奶"))
        confirm(old,JSONObject(reviewed(old)).put("max",8192).toString())
        assertEquals(1,taskList().size)
    }

    @Test fun impossibleRoundingAndUnsupportedQuestionAreNotPresented() = scenario {
        val small = input("订阅支出0.001元")
        respond(small,calls(entry("0.01")))
        assertTrue(rows(small).isEmpty())
        assertEquals(0,JSONObject(card(small).definition).getJSONArray("options").length())
        val t = input("订阅支出58.642元")
        respond(t,calls(call("ask_user","question" to "58.43 元还是 58.64 元？")))
        assertFalse("58.43" in card(t).definition)
        assertTrue("58.64" in card(t).definition)
    }

    @Test fun typedConfirmationUsesOnlyTheReviewedCheckedItems() = scenario {
        val old = posted(input("牛奶和咖啡"),task("买牛奶"),task("买咖啡"))
        val id = rows(old).first().id
        val card = card(old)
        val t = input("只保存已勾选的牛奶",old.conversationId,reviewed(old,listOf(id)))
        val main = Model { _,request,_ ->
            val items = metadata(request).getJSONArray("recentSubjects")
            assertEquals(2,items.length())
            for (i in 0 until items.length()) {
                val row = items.getJSONObject(i)
                assertEquals(row.getLong("proposalId")==id,row.getBoolean("reviewSelected"))
            }
            calls(call("confirm_proposal","interactionId" to card.id,"revision" to card.revision,
                "proposalIds" to JSONArray(listOf(id))))
        }
        val verify = Model { _,_,_ -> say("""{"result":"supported","proposalIds":[$id]}""") }
        TurnLoop(turns,tools,main,writes,clock,answerReview=verify).run(t.conversationId,t.id)
        assertEquals(1,taskList().size)
        assertEquals("done",rows(old).single { it.id==id }.status)
        assertNotEquals("done",rows(old).single { it.id!=id }.status)
    }

    @Test fun independentMessageCannotSilentlyDropOnlyPendingCard() = scenario {
        val old = posted(input("买牛奶"),task("买牛奶"))
        val before = card(old)
        val t = input("记个想法，去看日出",old.conversationId)
        var attempt = 0
        val main = Model { _,_,available ->
            if (attempt++==0) calls(call("cancel_proposal","interactionId" to before.id,"revision" to before.revision))
            else {
                assertFalse("cancel_proposal" in available.functionNames())
                calls(idea("去看日出"))
            }
        }
        val check = Model { _,_,_ ->
            say(if (attempt==1) """{"result":"unrelated"}""" else """{"result":"supported"}""")
        }
        TurnLoop(turns,tools,main,writes,clock,answerReview=check).run(t.conversationId,t.id)
        assertEquals(2,attempt)
        assertEquals(before,card(old))
        assertEquals("pending",card(t).decisionStatus)
    }
}
