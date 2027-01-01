package cn.jkp.qingji.agent.loop

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class IntentBoundaryTest : ConversationLoopFixture() {
    @Test fun correctionThenAnotherTopicCommitsOnlyTheTwoReviewedRecords() = scenario {
        val original = "做一个巡检机器人，加上自动任务执行"
        val wrong = posted(input(original),task(original))
        val cid = wrong.conversationId
        val old = card(wrong)
        val cancel = call("cancel_proposal","interactionId" to old.id,"revision" to old.revision,"continueAfter" to true)
        val converted = respond(input("作为想法",cid),calls(cancel),calls(idea(original)))
        assertEquals("cancelled",rows(wrong).single().status)
        assertTrue(ideaList().isEmpty())
        submitNew(converted)
        val saved = ideaList().single()
        val next = posted(input("待办，在（想法）中，添加标题",cid),task("在想法中添加标题"))
        assertTrue(taskList().isEmpty())
        submitNew(next)
        assertEquals("在想法中添加标题",taskList().single().title)
        assertEquals(saved,ideaList().single())
    }

    @Test fun switchPreviewOnlyAndRejectStaleRevision() = scenario {
        val t = posted(input("设计巡检机器人"),task("设计巡检机器人"))
        val row = rows(t).single()
        val old = card(t)
        writes.revise(old,row,mapOf("convertTo" to "idea"))
        db.sessions.store.trimCache()
        assertTrue(taskList().isEmpty())
        assertEquals(old.revision+1,card(t).revision)
        assertEquals("设计巡检机器人",fields(t).getString("content"))
        assertEquals("propose_idea",JSONObject(card(t).definition).getString("operation"))
        assertTrue(runCatching { writes.revise(old,row,mapOf("title" to "过期")) }.isFailure)
        submitNew(t)
        assertTrue(taskList().isEmpty())
        assertEquals("idea",rows(t).single().targetType)
        assertEquals("设计巡检机器人",JSONObject(rows(t).single().payload).getJSONObject("saved").getString("content"))
    }

    @Test fun ideaTitleAndBodySurviveTaskConversion() = scenario {
        val t = posted(input("记录方案"),call("propose_idea","title" to "方案","content" to "设计巡检机器人"))
        writes.revise(card(t),rows(t).single(),mapOf("convertTo" to "task"))
        assertEquals("设计巡检机器人",fields(t).getString("note"))
        submitNew(t)
        assertEquals(1,taskList().size)
    }

    @Test fun repeatingASavedIdeaCannotAutoCommitAgain() = scenario {
        strict=false
        val first = posted(input("记一条想法，设计模块"),call("propose_idea","content" to "设计模块"))
        submitNew(first)
        val next = input("保存这条想法",first.conversationId)
        posted(next,call("propose_idea","content" to "设计模块","explicit" to true,
            "fieldOrigins" to origins(source(next),"content")))
        assertEquals("placed",rows(next).single().status)
    }

    @Test fun fakeReceiptCannotWriteOrPolluteNextReply() = scenario {
        val t = input("作为想法")
        val leak = """【本机执行结果】[{"status":"done","saved_idea":{},"request_id":"sample"}]"""
        respond(t,say(leak),say("请说明要记录的内容。"))
        assertTrue(rows(t).isEmpty())
        assertFalse(messages(t).any { "request_id" in it.content.orEmpty() })
        assertTrue(say(leak.substringAfter("】")).exposesProtocol())
        assertFalse(say("""示例 {"status":"done"}""").exposesProtocol())
    }
}
