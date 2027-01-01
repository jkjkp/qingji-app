package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.ConversationIntake
import cn.jkp.qingji.agent.DraftReference
import cn.jkp.qingji.data.conversation.QuestionDefinition
import cn.jkp.qingji.data.conversation.QuestionTarget
import cn.jkp.qingji.data.conversation.bindModel
import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 接收原话时的 16 张候选快照，不应挤掉用户明确选中的更早整卡。 */
class OlderTargetOptionsTest : ConversationLoopFixture() {
    private suspend fun pair() = posted(input("取拍子，买一筒球"),task("取拍子"),task("买球"))
    private suspend fun crowd(first: SessionTurn) {
        repeat(16) {
            val title = "处理包裹 ${it+1}"
            posted(input(title,first.conversationId),task(title))
        }
        db.sessions.store.trimCache()
    }

    private suspend fun reference(first: SessionTurn, item: Long? = null) =
        ConversationIntake(turns).start("改到后天",first.conversationId,first.model,first.endpoint,config(),
            DraftReference(card(first),itemId=item))

    private fun ask(id: Long) =
        calls(call("ask_user","question" to "要把哪件事改到后天？","chooseFromInteractionId" to id))

    private suspend fun packet(turn: SessionTurn) = requireNotNull(TurnContext(turns,turn).request(JSONArray()))

    @Test fun explicitOldestCardSelectsExactlyItsOwnItemsAfterSeventeenCards() = scenario {
        val first = pair()
        val owner = card(first)
        val before = rows(first)
        crowd(first)
        val turn = reference(first)
        val raw = ask(owner.id)
        assertTrue(metadata(packet(turn)).getBoolean("referenceCurrent"))
        assertNotEquals(raw,raw.bindTargetOptions(turns,turn,packet(turn)))
        respond(turn,raw)
        db.sessions.store.trimCache()
        val choices = QuestionDefinition.read(card(turn).definition).options
        val targets = before.map { QuestionTarget(owner.id,owner.revision,it.id) }
        assertEquals(listOf(targets.take(1),targets.drop(1),targets),choices.map { it.targets })
        assertEquals(owner,card(first))
        assertEquals(before,rows(first))
        assertTrue(taskList().isEmpty())
    }

    @Test fun oldExplicitReferenceSurvivesAnAdditionalTypedMessageAndOfflineRetry() = scenario {
        val first = pair()
        crowd(first)
        val owner = card(first)
        reference(first)
        val sent = input("就改其中一个",first.conversationId)
        val queued = turns.defer(sent,"网络不可用")
        db.sessions.store.trimCache()
        val resumed = turns.bindModel(queued,queued.model,queued.endpoint,JSONObject(queued.params!!))
        val raw = ask(owner.id)
        val request = packet(resumed)
        assertEquals(2,metadata(request).getJSONArray("currentInputs").length())
        assertNotEquals(raw,raw.bindTargetOptions(turns,resumed,request))
        assertEquals(owner,card(first))
        assertTrue(taskList().isEmpty())
    }

    @Test fun olderReferenceStillRejectsManualChangesAndCannotActivateByDefault() = scenario {
        val first = pair()
        crowd(first)
        val owner = card(first)
        val raw = ask(owner.id)
        val next = input("问个别的问题",first.conversationId)
        val implicit = packet(next)
        assertFalse(metadata(implicit).has("activeReference"))
        assertEquals(raw,raw.bindTargetOptions(turns,next,implicit))
        respond(next,say("请说。"))
        val active = reference(first)
        val old = packet(active)
        writes.revise(owner,rows(first).first(),mapOf("title" to "到店取拍子"))
        val updated = packet(active)
        assertFalse(metadata(updated).getBoolean("referenceCurrent"))
        assertEquals(raw,raw.bindTargetOptions(turns,active,old))
        assertEquals(raw,raw.bindTargetOptions(turns,active,updated))
        assertTrue(interactions.byTurn(active.conversationId,active.id).isEmpty())
        assertTrue(taskList().isEmpty())
    }

    @Test fun laterFullCardReferenceCannotExpandAnEarlierItemReference() = scenario {
        val first = pair()
        reference(first,rows(first).first().id)
        val next = reference(first)
        val raw = ask(card(first).id)
        assertEquals(raw,raw.bindTargetOptions(turns,next,packet(next)))
        assertTrue(interactions.byTurn(next.conversationId,next.id).isEmpty())
        assertTrue(taskList().isEmpty())
    }
}
