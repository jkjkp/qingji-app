package cn.jkp.qingji.data.conversation.session

import org.json.JSONObject
import cn.jkp.qingji.data.conversation.bindModel
import org.junit.Assert.*
import org.junit.Test

class ProposalRecoveryTest : ProposalFixture() {
    private suspend fun retry(turn: SessionTurn) =
        turns.bindModel(turn,turn.model,turn.endpoint,JSONObject(requireNotNull(turn.params)))

    @Test fun offlineFieldReferenceCanReviseExactCardWithoutSaving() = scenario {
        val card = proposed("拿拍子")
        val request = input("把备注改为带收据",card.conversationId,reference(card,"note"))
        val deferred = turns.defer(request,"离线")
        val next = retry(deferred)
        val args = edit(card,"note" to "带收据").put("fieldOrigins",origin(source(next),"note"))
        assertEquals("terminal",revise(next,args).status)
        assertEquals("带收据",fields(card).getString("note"))
        assertEquals(card.revision+1,current(card).revision)
        assertTrue(saved().isEmpty())
    }

    @Test fun plainOfflineTextCanAddressUnchangedCandidateVisibleAtInput() = scenario {
        val card = proposed("拿拍子")
        val request = input("拿拍子那项改为后天",card.conversationId)
        val deferred = turns.defer(request,"离线")
        db.sessions.store.trimCache()
        val next = retry(deferred)
        revise(next,edit(card,"startDate" to "2026-12-29").put("fieldOrigins",origin(source(next),"startDate")))
        assertEquals("2026-12-29",fields(card).getString("startDate"))
        assertTrue(saved().isEmpty())
    }

    @Test fun newerManualRevisionCannotBeClaimedByDeferredRequest() = scenario {
        val card = proposed("拿拍子")
        val deferred = turns.defer(input("改标题为拿球拍",card.conversationId),"离线")
        writer.revise(card,rows(card).single(),mapOf("title" to "手动改名"))
        val edited = current(card)
        val next = retry(deferred)
        val patch = edit(edited,"title" to "拿球拍").put("fieldOrigins",origin(source(next),"title"))
        rejected { revise(next,patch) }
        rejected { revise(next,identity(edited),"cancel_proposal") }
        assertEquals(edited,current(card))
        assertEquals("手动改名",fields(card).getString("title"))
        assertTrue(saved().isEmpty())
    }

    @Test fun deferredPatchCannotUseLaterInputAsEvidence() = scenario {
        val card = proposed("拿拍子")
        val deferred = turns.defer(input("加备注",card.conversationId),"离线")
        val later = input("带收据",card.conversationId)
        val evidence = origin(source(later),"note")
        turns.checkpoint(later,"terminal")
        val next = retry(deferred)
        rejected { revise(next,edit(card,"note" to "带收据").put("fieldOrigins",evidence)) }
        assertEquals(card,current(card))
    }

    @Test fun deferredUpdateCannotTargetANewCard() = scenario {
        val old = proposed("拍子")
        val deferred = turns.defer(input("把那个改成后天",old.conversationId),"离线")
        val another = proposed("球",old.conversationId)
        val next = retry(deferred)
        rejected { revise(next,edit(another,"startDate" to "2026-12-29")) }
        assertEquals(old,current(old))
        assertEquals(another,current(another))
    }

    @Test fun deferredInputCannotReopenCancelledCard() = scenario {
        val card = proposed("耳机")
        val deferred = turns.defer(input("改个标题",card.conversationId),"离线")
        writer.resolve(card.conversationId,card.batchId!!,emptySet())
        finish(card)
        val next = retry(deferred)
        rejected { revise(next,edit(card,"title" to "有线耳机")) }
        assertEquals("cancelled",rows(card).single().status)
        assertTrue(saved().isEmpty())
    }

    @Test fun unknownOwnerProtocolCannotPrepareOrAuthorize() = scenario {
        val turn = input("加一项")
        val future = turn.copy(params=JSONObject(turn.params!!).put("draftProtocol",4).toString())
        db.sessions.store.write(turn.conversationId) { record(future) }
        val item = task(future,"拍子")
        rejected { writer.automaticCandidate(future,listOf(item),batch(item)) }
        rejected { writer.place(future,listOf(item),batch(item)) }
        assertTrue(writer.ofTurn(turn.conversationId,turn.id).isEmpty())
    }

    @Test fun unknownPayloadProtocolStopsEditingAndConfirmation() = scenario {
        val card = proposed("耳机")
        val item = rows(card).single()
        val future = item.copy(payload=JSONObject(item.payload).put("draftProtocol",4).toString())
        db.sessions.store.write(card.conversationId) { record(future) }
        rejected { writer.revise(card,future,mapOf("title" to "旧版不能改")) }
        rejected { writer.resolve(card.conversationId,card.batchId!!,setOf(future.id)) }
        assertEquals(card,current(card))
        assertTrue(saved().isEmpty())
    }
}
