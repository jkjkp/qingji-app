package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.ConversationDiagnostics
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RunDiagnosticsTest : ConversationLoopFixture() {
    private val log = ConversationDiagnostics()
    private val secret = "私人内容不能进入诊断"

    private suspend fun trace(turn: SessionTurn, vararg steps: Completion): String {
        val cid = turn.conversationId
        log.select(cid)
        var n=0
        val model = Model { row,_,defs -> steps[n++].also { log.model(row,defs,it) } }
        TurnLoop(turns,tools,model,writes,clock,trace=log::trace).run(cid,turn.id)
        assertEquals(steps.size,n)
        val text = log.snapshot(cid).joinToString("\n")
        assertFalse(text.contains(secret))
        assertTrue(log.snapshot(cid).all { it.startsWith("运行 ${turn.id} · ") })
        assertTrue(log.snapshot("other").isEmpty())
        log.select(null)
        assertTrue(log.snapshot(cid).isEmpty())
        return text
    }

    @Test fun newQuestionIsBoundToItsActualMessageNotTheUnrelatedPendingCard() = scenario {
        val old=posted(input(secret),task(secret))
        val turn=input("还一件事",old.conversationId)
        val text=trace(turn,calls(call("ask_user","question" to "哪一天$secret？")))
        val q=card(turn)
        assertTrue(text,text.contains("输入 m${source(turn)}"))
        assertTrue(text,text.contains("问卡 q${q.id} · 所属消息 m${q.messageId} · 版本 1 · 待回答"))
        assertFalse(text.contains("操作卡"))
        assertFalse(text.contains("等待确认"))
    }

    @Test fun feedbackIdentifiesEditedVersionAndSourceEvenWithTwoOpenCards() = scenario {
        val old=posted(input("买牛奶"),task("买牛奶"))
        val other=posted(input("拿快递",old.conversationId),task("拿快递"))
        val turn=input(secret,old.conversationId)
        val src=source(turn)
        val text=trace(turn,calls(patch(old,JSONObject().put("note",secret),0,"fieldOrigins" to origins(src,"note"))))
        val edited=card(old)
        assertEquals(2,edited.revision)
        assertTrue(text,text.contains("操作卡 c${edited.id} · 所属消息 m${edited.messageId} · 版本 2 · 等待确认"))
        assertTrue(text,text.contains("提案 p${rows(old).single().id}"))
        assertTrue(text,text.contains("备注·原话 m$src"))
        assertFalse(text.contains("操作卡 c${card(other).id} "))
    }

    @Test fun rejectedClearLogsOnlyLocalReasonAndDoesNotClaimAnEdit() = scenario {
        val old=posted(input("拿拍子"),task("拿拍子","note" to secret))
        val turn=input("去掉备注",old.conversationId)
        val invalid=patch(old,JSONObject(),0,"clear" to JSONArray(listOf("note")),
            "clearSourceMessageId" to source(old))
        val text=trace(turn,calls(invalid),say(secret))
        assertTrue(text,text.contains("拒绝 1 项 · 参数无效"))
        assertFalse(text.contains("操作卡"))
        assertEquals(1,card(old).revision)
    }

    @Test fun laterAnswerContainsNoPhantomPendingOperation() = scenario {
        val old=posted(input(secret),task(secret))
        val turn=input("换个话题",old.conversationId)
        val text=trace(turn,say(secret))
        val reply=messages(turn).single { it.role=="assistant" }
        assertTrue(text,text.contains("助手消息 m${reply.id}"))
        assertFalse(text.contains("操作卡"))
        assertFalse(text.contains("等待确认"))
    }

    @Test fun confirmationAndUndoUseTheSameOwnerAndOnlySettledCounts() = scenario {
        val old=posted(input("两件事"),task(secret),task("跑步"))
        val cid=old.conversationId
        val card=card(old)
        val ids=rows(old).map { it.id }
        log.select(cid)
        writes.revise(card,rows(old).first(),mapOf("title" to "手动改过$secret"))
        log.localAction(turns,cid,old.id)
        assertTrue(log.snapshot(cid).first().contains("标题·手改"))
        val batch=requireNotNull(card.batchId)
        val committed=writes.resolve(cid,batch,setOf(ids.first()))
        val text=trace(committed)
        assertTrue(text,text.contains("操作卡 c${card.id} · 所属消息 m${card.messageId} · 版本 2 · 部分成功"))
        assertTrue(text,text.contains("已执行 1 / 2"))
        assertFalse(text.contains("等待确认"))
        log.select(cid)
        writes.undo(cid,batch)
        log.localAction(turns,cid,old.id)
        val undo=log.snapshot(cid).single()
        assertTrue(undo,undo.contains("撤销") && undo.contains("已执行 0 / 2"))
        assertFalse(undo.contains(secret))
        assertTrue(taskList().isEmpty())
    }

    @Test fun disabledTraceAndLateOutcomeAreSilentAndSkipCanBeInspected() = scenario {
        val question=respond(input(secret),calls(call("ask_user","question" to "哪天去？")))
        val cid=question.conversationId
        log.localAction(turns,cid,question.id)
        assertTrue(log.snapshot(cid).isEmpty())
        log.select(cid)
        turns.describeRun(question.copy(status="running"),log::trace)
        assertTrue(log.snapshot(cid).isEmpty())
        interactions.questions.skip(card(question))
        log.localAction(turns,cid,question.id)
        assertTrue(log.snapshot(cid).single().contains("已跳过"))
        assertFalse(log.snapshot(cid).single().contains(secret))
    }

    @Test fun historyMissDoesNotBecomeAnIoFailureOrEmptyBusinessResult() = scenario {
        val turn=input("再查一次")
        val text=trace(turn,calls(call(GET_HISTORY,"messageId" to 987654)),say(secret))
        val result=JSONObject(JSONObject(messages(turn).single { it.role=="tool" }.payload!!).getString("content"))
        assertEquals("history_unavailable",result.getString("code"))
        assertFalse(result.has("count") || result.has("items"))
        assertTrue(text,text.contains("历史不可用") && !text.contains("读取失败"))
    }

    @Test fun historicalPageReportsItsActualSize() = scenario {
        val old=respond(input(secret),say("好的"))
        val turn=input("回想上次的事",old.conversationId)
        val text=trace(turn,calls(call(SEARCH_HISTORY,"query" to secret)),say("好的"))
        assertTrue(text,text.contains("本页 1 项"))
        assertFalse(text.contains("数量 -1"))
    }

    @Test fun reloadedLongConversationCanIdentifyRepliesWithoutReadingTheirText() = scenario {
        val turn=input("长会话")
        val prior=List(12) { JSONObject().put("role","assistant").put("content","甲".repeat(10000)) }
        val end=turns.checkpoint(turn,"terminal",prior+JSONObject().put("role","assistant").put("content",secret))
        val cid=end.conversationId
        val last=messages(end).last().id
        db.sessions.store.trimCache()
        assertNull(turns.inspectSession(cid) { it.messages.getValue(last).content })
        log.select(cid)
        log.localAction(turns,cid,end.id)
        val text=log.snapshot(cid).single()
        assertTrue(text,text.contains("助手消息") && text.contains("m$last"))
        assertFalse(text.contains(secret) || text.contains("甲甲"))
    }
}
