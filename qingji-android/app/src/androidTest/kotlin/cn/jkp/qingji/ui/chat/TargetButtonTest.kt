package cn.jkp.qingji.ui.chat

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import cn.jkp.qingji.agent.loop.ConversationLoopFixture
import cn.jkp.qingji.data.conversation.QuestionTarget
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.ui.theme.QingjiTheme
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** 用真实的多目标展开、Compose 按钮、回答事务和下一轮工具修订核实每个标签的归属。 */
class TargetButtonTest : ConversationLoopFixture() {
    @get:Rule val compose = createComposeRule()

    private suspend fun pick(label: String, selected: Set<String>) {
        val original = "2026-12-27"
        val moved = "2026-12-28"
        val p = posted(input("明天去拿拍子，再买一筒球。"),
            task("拿拍子", "dueDate" to original), task("买球", "dueDate" to original))
        val owner = card(p)
        val before = rows(p)
        val byName = before.associateBy { JSONObject(it.payload).getJSONObject("after").getString("title") }
        val targets = selected.map { QuestionTarget(owner.id, owner.revision, byName.getValue(it).id) }.toSet()
        val q = respond(input("那个改到后天。", p.conversationId), calls(call("ask_user",
            "question" to "要把哪件事改到后天？", "chooseFromInteractionId" to owner.id)))
        val question = card(q)
        val entry = mapMessages(messages(q), listOf(question), emptyMap()).single { it.id == question.messageId }
        val clicks = mutableListOf<Pair<SessionInteraction, String>>()
        val actions = ChatActions({ error("不得伪造手输") }, { _, _ -> error("选择不是确认") }, {},
            { row, id -> clicks.add(row to id) }, null, {}, { _, _ -> })
        compose.setContent { QingjiTheme(darkTheme = false) { ChatMessageItem(entry, false, false, actions) } }
        val underQuestion = hasAnyAncestor(hasTestTag("chat-assistant-" + question.messageId))
        for (name in listOf("拿拍子", "买球", "两件都改")) {
            compose.onNode(underQuestion and hasText(name)).assertIsEnabled().assertHasClickAction()
        }
        compose.onNode(underQuestion and hasText(label)).performClick()
        val (clicked, option) = compose.runOnIdle { clicks.single() }
        assertEquals(question, clicked)
        val answer = interactions.questions.answer(clicked, option, "fixture", "https://example.invalid", config())
        val reply = messages(answer).single()
        assertEquals(label, reply.content)
        assertEquals(question.messageId, reply.replyToMessageId)
        val chosen = QuestionTarget.read(JSONObject(requireNotNull(reply.payload)))
        assertEquals(targets, chosen.toSet())
        assertEquals(targets.size, chosen.size)
        assertEquals(before, rows(p))
        assertTrue(taskList().isEmpty())
        val changes = JSONArray(chosen.map {
            JSONObject().put("proposalId", it.proposalId).put("set", JSONObject().put("dueDate", moved))
                .put("fieldOrigins", origins(reply.id, "dueDate"))
        })
        respond(answer, calls(call("update_proposal", "interactionId" to owner.id,
            "revision" to owner.revision, "changes" to changes)))
        db.sessions.store.trimCache()
        assertEquals("answered", card(q).decisionStatus)
        assertEquals(owner.messageId, card(p).messageId)
        assertEquals(owner.revision + 1, card(p).revision)
        for (row in rows(p)) {
            val values = JSONObject(row.payload).getJSONObject("after")
            val name = values.getString("title")
            assertEquals(byName.getValue(name).id, row.id)
            assertEquals(if (name in selected) moved else original, values.getString("dueDate"))
            assertEquals("placed", row.status)
        }
        assertTrue(taskList().isEmpty())
    }

    @Test fun firstButtonMovesOnlyRacket() = scenario { pick("拿拍子", setOf("拿拍子")) }
    @Test fun secondButtonMovesOnlyShuttlecocks() = scenario { pick("买球", setOf("买球")) }
    @Test fun allButtonMovesBothOnce() = scenario { pick("两件都改", setOf("拿拍子", "买球")) }
}
