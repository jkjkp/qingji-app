package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.ConversationIntake
import cn.jkp.qingji.agent.DraftReference
import cn.jkp.qingji.data.conversation.QuestionTarget
import cn.jkp.qingji.data.conversation.bindModel
import cn.jkp.qingji.data.conversation.optionTargets
import cn.jkp.qingji.data.conversation.presentQuestion
import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 模型自行列出目标时也要核对原始输入范围。问卡只能帮助区分目标，不保存记录。 */
class DirectTargetScopeTest : ConversationLoopFixture() {
    private suspend fun pair() = posted(input("取拍子和买球"),task("取拍子"),task("买球"))
    private suspend fun target(pair: SessionTurn,index: Int=0): QuestionTarget =
        card(pair).let { QuestionTarget(it.id,it.revision,rows(pair)[index].id) }

    private suspend fun reference(pair: SessionTurn, item: Long? = null, field: String? = null) =
        ConversationIntake(turns).start("帮我改一下",pair.conversationId,pair.model,pair.endpoint,config(),
            DraftReference(card(pair),field,item))

    private fun ask(first: QuestionTarget, second: QuestionTarget? = null) = calls(call("ask_user",
        "question" to "要修改哪项？","options" to JSONArray().put(option("a","第一项",first))
            .put(option("b",if (second==null) "另说" else "另一项",second))))

    private fun option(key: String,label: String,ref: QuestionTarget?) = JSONObject()
        .put("id",key).put("label",label).put("value",key).apply {
            if (ref!=null) put("targets",JSONArray().put(ref.json()))
        }

    private suspend fun reject(turn: SessionTurn,first: QuestionTarget,second: QuestionTarget?=null) {
        val reply = ask(first,second)
        val before = messages(turn)
        val failure = runCatching { turns.presentQuestion(turn,reply.calls.single().input(),reply.message()) }
        assertTrue(failure.exceptionOrNull() is IllegalArgumentException)
        db.sessions.store.trimCache()
        assertEquals(turn,turns.turn(turn.conversationId,turn.id))
        assertEquals(before,messages(turn))
        assertTrue(interactions.byTurn(turn.conversationId,turn.id).isEmpty())
        assertTrue(taskList().isEmpty())
    }

    private suspend fun click(asked: SessionTurn,key: String) =
        interactions.questions.answer(card(asked),key,"fixture",asked.endpoint,config())

    @Test fun unscopedRequestCanOfferSeparateCardsAndRecheckTheChosenOne() = scenario {
        val a = pair()
        val b = posted(input("寄快递",a.conversationId),task("寄快递"))
        val t = input("改一下那个时间",a.conversationId)
        val offered = target(b)
        val q = respond(t,ask(target(a),offered))
        db.sessions.store.trimCache()
        val selected = click(q,"b")
        assertEquals(listOf(offered),messages(selected).single().optionTargets())
        assertTrue(taskList().isEmpty())
    }

    @Test fun explicitCardCannotRedirectOneOfTheOptionsToANeighbour() = scenario {
        val a = pair()
        val b = posted(input("寄快递",a.conversationId),task("寄快递"))
        reject(reference(a),target(a),target(b))
    }

    @Test fun explicitItemCanBeRetainedButNeverBroadenedByATypedFollowUp() = scenario {
        val a = pair()
        val item = target(a)
        reference(a,item.proposalId)
        val extra = input("改成后天",a.conversationId)
        reject(extra,item,target(a,1))
        val q = respond(extra,ask(item))
        assertEquals(listOf(item),messages(click(q,"a")).single().optionTargets())
    }

    @Test fun fieldReferenceCanAskForDetailsButCannotBecomeAWholeItemTarget() = scenario {
        val a = pair()
        val item = target(a)
        val edit = reference(a,item.proposalId,"note")
        reject(edit,item)
        val q = respond(edit,calls(call("ask_user","question" to "备注要怎么改？")))
        assertNotNull(card(q))
        assertTrue(taskList().isEmpty())
    }

    @Test fun clickCannotBeReinterpretedAsAnOptionForAnotherItem() = scenario {
        val a = pair()
        val t = input("改一下那个时间",a.conversationId)
        val first = target(a)
        val other = target(a,1)
        val selected = click(respond(t,ask(first,other)),"a")
        reject(selected,other)
        assertEquals(listOf(first),messages(selected).single().optionTargets())
    }

    @Test fun newlyReadRevisionDoesNotReplaceTheVersionAtTheOriginalInput() = scenario {
        val a = pair()
        val t = input("那件事改一下",a.conversationId)
        val initial = target(a)
        writes.revise(card(a),rows(a).first(),mapOf("title" to "取新拍子"))
        val revised = target(a)
        assertEquals(initial.revision+1,revised.revision)
        reject(t,revised)
    }

    @Test fun plainButtonCanAskAboutOriginalCandidatesAfterOfflineRecovery() = scenario {
        val a = pair()
        val t = input("想调整安排",a.conversationId)
        val q = respond(t,calls(call("ask_user","question" to "想改时间还是备注？",
            "options" to JSONArray(listOf("时间","备注")))))
        val chosen = click(q,"option_1")
        assertNull(messages(chosen).single().optionTargets())
        assertFalse(JSONObject(chosen.params!!).has("draftTarget"))
        val paused = turns.defer(chosen,"网络不可用")
        val newer = posted(input("取书",a.conversationId),task("取书"))
        db.sessions.store.trimCache()
        val resumed = turns.bindModel(paused,paused.model,paused.endpoint,JSONObject(paused.params!!))
        reject(resumed,target(newer))
        val next = respond(resumed,ask(target(a),target(a,1)))
        db.sessions.store.trimCache()
        val answer = click(next,"b")
        assertEquals(listOf(target(a,1)),messages(answer).single().optionTargets())
        assertTrue(taskList().isEmpty())
    }

    @Test fun aLaterRevisionCannotReplaceThePlainButtonsCandidatesOnRecovery() = scenario {
        val a = pair()
        val t = input("有个地方想改",a.conversationId)
        val q = respond(t,calls(call("ask_user","question" to "想改什么？",
            "options" to JSONArray(listOf("时间","备注")))))
        val paused = turns.defer(click(q,"option_2"),"网络不可用")
        writes.revise(card(a),rows(a).first(),mapOf("title" to "到店取拍子"))
        db.sessions.store.trimCache()
        val resumed = turns.bindModel(paused,paused.model,paused.endpoint,JSONObject(paused.params!!))
        reject(resumed,target(a))
        assertEquals("到店取拍子",fields(a).getString("title"))
    }

    @Test fun staleOtherCardCannotBlockTheStillCurrentSelection() = scenario {
        val a = pair()
        val b = posted(input("寄快递",a.conversationId),task("寄快递"))
        val other = target(b)
        val asked = respond(input("那个改到明天",a.conversationId),ask(target(a),other))
        writes.revise(card(a),rows(a).first(),mapOf("title" to "取新拍子"))
        db.sessions.store.trimCache()
        assertTrue(runCatching { click(asked,"a") }.exceptionOrNull() is IllegalArgumentException)
        val picked = click(asked,"b")
        assertEquals(listOf(other),messages(picked).single().optionTargets())
        assertTrue(taskList().isEmpty())
    }

    private suspend fun plainReply(turn: SessionTurn): SessionTurn {
        val q = respond(turn,calls(call("ask_user","question" to "用哪个备注？",
            "options" to JSONArray(listOf("下班后","上班前")))))
        val paused = turns.defer(click(q,"option_1"),"网络不可用")
        db.sessions.store.trimCache()
        return turns.bindModel(paused,paused.model,paused.endpoint,JSONObject(paused.params!!))
    }

    private suspend fun rejectPatch(turn: SessionTurn,group: SessionTurn,field: String) {
        val before = card(group)
        val edit = patch(group,JSONObject().put(field,"下班后"))
        val failure = runCatching {
            writes.changeProposal(turn,edit.input(),JSONObject(edit.arguments),calls(edit).message())
        }
        assertTrue(failure.exceptionOrNull() is IllegalArgumentException)
        assertEquals(before,card(group))
        assertTrue(taskList().isEmpty())
    }

    @Test fun plainOptionDoesNotGrantOfflineEditsToTheCandidateSnapshot() = scenario {
        val a = pair()
        val resumed = plainReply(input("帮我改备注",a.conversationId))
        rejectPatch(resumed,a,"note")
    }

    @Test fun questionAboutOneFieldCannotTurnAPlainOptionIntoAnotherFieldOrCard() = scenario {
        val a = pair()
        val b = posted(input("寄快递",a.conversationId),task("寄快递"))
        val resumed = plainReply(reference(a,target(a).proposalId,"note"))
        rejectPatch(resumed,a,"title")
        rejectPatch(resumed,b,"note")
        reject(resumed,target(b))
    }

    @Test fun plainOptionFollowingASelectionCannotOfferAnotherProject() = scenario {
        val a = pair()
        val question = respond(input("帮我改一个备注",a.conversationId),ask(target(a),target(a,1)))
        val resumed = plainReply(click(question,"a"))
        reject(resumed,target(a,1))
    }
}
